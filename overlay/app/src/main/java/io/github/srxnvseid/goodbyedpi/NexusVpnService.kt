package io.github.srxnvseid.goodbyedpi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.Network
import android.net.NetworkCapabilities
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.DNSModeDisabled
import io.nekohasekai.libbox.InterfaceTypeCellular
import io.nekohasekai.libbox.InterfaceTypeEthernet
import io.nekohasekai.libbox.InterfaceTypeOther
import io.nekohasekai.libbox.InterfaceTypeWIFI
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification as LibboxNotification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.RoutePrefix
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import io.nekohasekai.libbox.newCommandServer
import io.nekohasekai.libbox.setup
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InterfaceAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class NexusVpnService : VpnService(), PlatformInterface, CommandServerHandler {
    companion object {
        const val ACTION_START = "io.github.srxnvseid.goodbyedpi.NEXUS_START"
        const val ACTION_STOP = "io.github.srxnvseid.goodbyedpi.NEXUS_STOP"
        const val EXTRA_PROFILE_ID = "profile_id"
        private const val CHANNEL_ID = "nexus-vpn"
        private const val NOTIFICATION_ID = 9204
        private const val TAG = "KJ6Nexus"

        @Volatile var isRunning: Boolean = false
            private set
        @Volatile var isStarting: Boolean = false
            private set
        @Volatile var activeProfileName: String = ""
            private set

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, NexusVpnService::class.java).setAction(ACTION_STOP))
            }
        }
    }

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "nexus-libbox")
    }
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var commandServer: CommandServer? = null
    private var tunnelDescriptor: ParcelFileDescriptor? = null
    private var interfaceCallback: ConnectivityManager.NetworkCallback? = null
    private var interfaceListener: InterfaceUpdateListener? = null
    private var currentConfig: String? = null
    private var includedPackages: List<String> = emptyList()
    private var proxyAvailable = false
    private var proxyEnabled = false

    override fun onBind(intent: Intent): IBinder? {
        return super.onBind(intent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> executor.execute { stopRuntime(stopService = true) }
            ACTION_START -> {
                val profileId = intent.getStringExtra(EXTRA_PROFILE_ID).orEmpty()
                if (profileId.isNotBlank() && !isStarting && !isRunning) {
                    createNotificationChannel()
                    startForeground(NOTIFICATION_ID, notification("Подключение к серверу"))
                    isStarting = true
                    executor.execute { startRuntime(profileId) }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        executor.execute { stopRuntime(stopService = false) }
        executor.shutdown()
        super.onDestroy()
    }

    override fun onRevoke() {
        executor.execute { stopRuntime(stopService = true) }
    }

    private fun startRuntime(profileId: String) {
        try {
            stopOtherVpnServices()
            val profile = NexusProfilesStore.get(this, profileId)
                ?: throw IllegalArgumentException("Профиль сервера не найден.")
            activeProfileName = profile.name
            val prefs = getSharedPreferences("nexus_routing", Context.MODE_PRIVATE)
            includedPackages = prefs.getStringSet("included_packages", emptySet())
                .orEmpty()
                .filter { packageName ->
                    runCatching { packageManager.getApplicationInfo(packageName, 0) }.isSuccess
                }
                .toMutableSet()
                .apply { add(packageName) }
                .toList()

            ensureLibboxSetup()
            val server = checkNotNull(newCommandServer(this, this)) { "Не удалось создать sing-box runtime." }
            server.start()
            commandServer = server
            val config = makeConfig(profile)
            currentConfig = config
            server.startOrReloadService(
                config,
                OverrideOptions(false, stringIterator(includedPackages), stringIterator(emptyList()))
            )
            isRunning = true
            isStarting = false
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, notification("Подключено · ${profile.name}"))
            Log.i(TAG, "sing-box started: ${profile.protocol} ${profile.server}:${profile.port}; routed apps=${includedPackages.size}")
        } catch (error: Throwable) {
            Log.e(TAG, "sing-box start failed", error)
            isStarting = false
            isRunning = false
            activeProfileName = ""
            closeCommandServer()
            tunnelDescriptor?.close()
            tunnelDescriptor = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopOtherVpnServices() {
        if (DpiVpnService.currentState != VpnState.OFF) {
            startService(Intent(this, DpiVpnService::class.java).setAction(DpiVpnService.ACTION_STOP))
            val deadline = System.currentTimeMillis() + 8_000L
            while (DpiVpnService.currentState != VpnState.OFF && System.currentTimeMillis() < deadline) {
                Thread.sleep(100L)
            }
            check(DpiVpnService.currentState == VpnState.OFF) {
                "Локальный DPI ещё работает. Отключи его и попробуй снова."
            }
        }
        if (WireGuardManager.state != WireGuardState.OFF) {
            val latch = CountDownLatch(1)
            WireGuardManager.disconnect { _, _ -> latch.countDown() }
            check(latch.await(8, TimeUnit.SECONDS) && WireGuardManager.state == WireGuardState.OFF) {
                "WireGuard ещё не отключился. Попробуй снова."
            }
        }
    }

    private fun ensureLibboxSetup() {
        val base = filesDir
        val working = File(noBackupFilesDir, "singbox-work").apply { mkdirs() }
        val temp = cacheDir
        setup(
            SetupOptions(
                basePath = base.absolutePath,
                workingPath = working.absolutePath,
                tempPath = temp.absolutePath,
                fixAndroidStack = true,
                commandServerListenPort = 0,
                commandServerSecret = "",
                logMaxLines = 1000,
                debug = false,
                crashReportSource = "KJ6NEXUS",
                appVersion = BuildConfig.VERSION_CODE.toString(),
                appMarketingVersion = BuildConfig.VERSION_NAME,
                oomKillerEnabled = false,
                oomKillerDisabled = true,
                oomMemoryLimit = 0L,
                powerReportEnabled = false,
                platformMetadata = JSONObject()
                    .put("os", "Android")
                    .put("sdk", Build.VERSION.SDK_INT)
                    .put("manufacturer", Build.MANUFACTURER)
                    .put("model", Build.MODEL)
                    .toString()
            )
        )
    }

    private fun makeConfig(profile: NexusProfile): String {
        val proxy = JSONObject(profile.outbound.toString()).put("tag", "proxy")
        val inbounds = JSONArray().put(
            JSONObject()
                .put("type", "tun")
                .put("tag", "tun-in")
                .put("interface_name", "tun0")
                .put("address", JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
                .put("mtu", 1400)
                .put("auto_route", true)
                .put("strict_route", true)
                .put("stack", "mixed")
        )
        val outbounds = JSONArray()
            .put(proxy)
            .put(JSONObject().put("type", "direct").put("tag", "direct"))
            .put(JSONObject().put("type", "block").put("tag", "block"))
        val dns = JSONObject()
            .put(
                "servers",
                JSONArray().put(
                    JSONObject()
                        .put("tag", "remote-dns")
                        .put("address", "https://1.1.1.1/dns-query")
                        .put("detour", "proxy")
                )
            )
            .put("final", "remote-dns")
            .put("strategy", "prefer_ipv4")
        val route = JSONObject()
            .put("auto_detect_interface", true)
            .put("final", "proxy")
            .put(
                "rules",
                JSONArray().put(
                    JSONObject()
                        .put("protocol", JSONArray().put("dns"))
                        .put("action", "hijack-dns")
                )
            )
        return JSONObject()
            .put("log", JSONObject().put("level", "warn"))
            .put("dns", dns)
            .put("inbounds", inbounds)
            .put("outbounds", outbounds)
            .put("route", route)
            .toString()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "KJ6 NEXUS VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notification(message: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mark)
            .setContentTitle("KJ6 NEXUS")
            .setContentText(message)
            .setContentIntent(open)
            .setOngoing(isRunning || isStarting)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun stopRuntime(stopService: Boolean) {
        isStarting = false
        isRunning = false
        activeProfileName = ""
        closeCommandServer()
        tunnelDescriptor?.close()
        tunnelDescriptor = null
        if (stopService) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun closeCommandServer() {
        val server = commandServer
        commandServer = null
        if (server != null) {
            runCatching { server.closeService() }
            runCatching { server.goClose() }
        }
    }

    override fun serviceStop() {
        executor.execute { stopRuntime(stopService = true) }
    }

    override fun serviceReload() {
        val config = currentConfig ?: return
        val server = commandServer ?: return
        server.startOrReloadService(config, OverrideOptions(false, includedPackages, emptyList()))
    }

    override fun getSystemProxyStatus(): SystemProxyStatus =
        SystemProxyStatus(available = proxyAvailable, enabled = proxyEnabled)

    override fun setSystemProxyEnabled(enabled: Boolean) {
        proxyEnabled = enabled
        serviceReload()
    }

    override fun triggerNativeCrash() {
        Log.w(TAG, "Native crash trigger requested; ignored in release build.")
    }

    override fun writeDebugMessage(message: String) {
        Log.d(TAG, message)
    }

    override fun connectSSHAgent(): Int = -1

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        check(protect(fd)) { "VpnService.protect() failed for sing-box socket." }
    }

    override fun openTun(options: TunOptions): Int {
        check(prepare(this) == null) { "Android VPN permission is missing." }
        val builder = Builder()
            .setSession("KJ6 NEXUS")
            .setMtu(options.mtu)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        val inet4Address = options.inet4Address.toItems()
        val inet6Address = options.inet6Address.toItems()
        inet4Address.forEach { builder.addAddress(it.address, it.prefix) }
        inet6Address.forEach { builder.addAddress(it.address, it.prefix) }

        if (options.autoRoute) {
            if (options.dnsMode != DNSModeDisabled) {
                options.dnsServerAddress.toItems().forEach { builder.addDnsServer(it) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val route4 = options.inet4RouteAddress.toItems()
                if (route4.isNotEmpty()) route4.forEach { builder.addRoute(IpPrefix(InetAddress.getByName(it.address), it.prefix)) }
                else if (inet4Address.isNotEmpty()) builder.addRoute("0.0.0.0", 0)

                val route6 = options.inet6RouteAddress.toItems()
                if (route6.isNotEmpty()) route6.forEach { builder.addRoute(IpPrefix(InetAddress.getByName(it.address), it.prefix)) }
                else if (inet6Address.isNotEmpty()) builder.addRoute("::", 0)

                options.inet4RouteExcludeAddress.toItems().forEach { builder.excludeRoute(IpPrefix(InetAddress.getByName(it.address), it.prefix)) }
                options.inet6RouteExcludeAddress.toItems().forEach { builder.excludeRoute(IpPrefix(InetAddress.getByName(it.address), it.prefix)) }
            } else {
                options.inet4RouteRange.toItems().forEach { builder.addRoute(it.address, it.prefix) }
                options.inet6RouteRange.toItems().forEach { builder.addRoute(it.address, it.prefix) }
            }

            options.includePackage.toItems().forEach { packageName ->
                runCatching { builder.addAllowedApplication(packageName) }
            }
            options.excludePackage.toItems().forEach { packageName ->
                runCatching { builder.addDisallowedApplication(packageName) }
            }
        }

        if (options.httpProxyEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            proxyAvailable = true
            if (proxyEnabled) {
                builder.setHttpProxy(
                    ProxyInfo.buildDirectProxy(
                        options.httpProxyServer,
                        options.httpProxyServerPort,
                        options.httpProxyBypassDomain.toItems()
                    )
                )
            }
        } else {
            proxyAvailable = false
            proxyEnabled = false
        }

        val descriptor = builder.establish() ?: error("Android could not establish the VPN interface.")
        tunnelDescriptor?.close()
        tunnelDescriptor = descriptor
        return descriptor.fd
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int
    ): ConnectionOwner {
        val uid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            connectivity.getConnectionOwnerUid(
                ipProtocol,
                InetSocketAddress(sourceAddress, sourcePort),
                InetSocketAddress(destinationAddress, destinationPort)
            )
        } else {
            Process.INVALID_UID
        }
        return ConnectionOwner(
            userId = if (uid == Process.INVALID_UID) 0 else uid,
            userName = if (uid == Process.INVALID_UID) "" else packageManager.getNameForUid(uid).orEmpty(),
            processPath = ""
        )
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        interfaceListener = listener
        val active = connectivity.activeNetwork
        if (active != null) updateDefaultInterface(listener, active)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                updateDefaultInterface(listener, network)
            }

            override fun onLost(network: Network) {
                val next = connectivity.activeNetwork
                if (next != null) updateDefaultInterface(listener, next)
                else listener?.updateDefaultInterface("", -1, false, false)
            }
        }
        interfaceCallback = callback
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        interfaceCallback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        interfaceCallback = null
        if (interfaceListener === listener) interfaceListener = null
    }

    private fun updateDefaultInterface(listener: InterfaceUpdateListener?, network: Network) {
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
        val name = connectivity.getLinkProperties(network)?.interfaceName.orEmpty()
        val index = runCatching { NetworkInterface.getByName(name)?.index ?: -1 }.getOrDefault(-1)
        listener?.updateDefaultInterface(name, index, false, false)
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val items = mutableListOf<LibboxNetworkInterface>()
        val networkInterfaces = runCatching { NetworkInterface.getNetworkInterfaces().toList() }.getOrDefault(emptyList())
        for (network in connectivity.allNetworks) {
            val caps = connectivity.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val properties = connectivity.getLinkProperties(network) ?: continue
            val name = properties.interfaceName ?: continue
            val physical = networkInterfaces.firstOrNull { it.name == name } ?: continue
            val type = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> InterfaceTypeWIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> InterfaceTypeCellular
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> InterfaceTypeEthernet
                else -> InterfaceTypeOther
            }
            val addresses = physical.interfaceAddresses.map { it.toPrefix() }
            val dnsServers = properties.dnsServers.mapNotNull { it.hostAddress }
            val gateways = properties.routes.filter { it.destination.prefixLength == 0 }
                .mapNotNull { it.gateway?.hostAddress }.filter { it != "0.0.0.0" && it != "::" }
            items.add(
                LibboxNetworkInterface(
                    index = physical.index,
                    mtu = runCatching { physical.mtu }.getOrDefault(0),
                    name = name,
                    addresses = stringIterator(addresses),
                    flags = OsConstants.IFF_UP or OsConstants.IFF_RUNNING,
                    type = type,
                    dnsServer = stringIterator(dnsServers),
                    gateway = stringIterator(gateways),
                    metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                )
            )
        }
        return object : NetworkInterfaceIterator {
            private var index = 0
            override fun hasNext(): Boolean = index < items.size
            override fun next(): LibboxNetworkInterface? = items.getOrNull(index++)
        }
    }

    private fun InterfaceAddress.toPrefix(): String =
        "${address.hostAddress}/$networkPrefixLength"

    private fun RoutePrefixIterator.toItems(): List<RoutePrefix> = buildList {
        while (hasNext()) {
            val item = next()
            if (item != null) add(item)
        }
    }

    private fun StringIterator.toItems(): List<String> = buildList {
        while (hasNext()) add(next())
    }

    private fun stringIterator(values: List<String>): StringIterator =
        object : StringIterator {
            private var index = 0
            override fun len(): Int = values.size
            override fun hasNext(): Boolean = index < values.size
            override fun next(): String = values[index++]
        }

    override fun underNetworkExtension(): Boolean = false
    override fun underAppStore(): Boolean = false
    override fun includeAllNetworks(): Boolean = false
    override fun readWIFIState(): WIFIState = WIFIState("", "")
    override fun clearDNSCache() = Unit
    override fun localDNSTransport(): LocalDNSTransport? = null
    override fun sendNotification(notification: LibboxNotification) = Unit
    override fun cancelNotification(identifier: String, typeID: Int) = Unit
    override fun startNeighborMonitor(listener: NeighborUpdateListener?) = Unit
    override fun closeNeighborMonitor(listener: NeighborUpdateListener?) = Unit
    override fun registerMyInterface(name: String) = Unit
    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell() = Unit
    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: StringIterator,
        term: String,
        rows: Int,
        cols: Int
    ): ShellSession = error("Shell access is not available in KJ6 NEXUS.")
    override fun lookupUser(username: String): PlatformUser = error("Platform users are not available.")
    override fun lookupSFTPServer(): String = error("SFTP is not available.")
    override fun readSystemSSHHostKey(): String = error("SSH host keys are not available.")
    override fun tailscaleHostname(): String = "KJ6 NEXUS"
    override fun usePlatformBridge(): Boolean = false
    override fun createBridge(options: BridgeOptions): BridgeSession = error("Platform bridge is not available.")
}
