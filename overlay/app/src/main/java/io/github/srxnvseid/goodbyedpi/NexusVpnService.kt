package io.github.srxnvseid.goodbyedpi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.NameNotFoundException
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
import io.nekohasekai.libbox.AutoRedirectHandlerRef
import io.nekohasekai.libbox.AutoRedirectSession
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
import io.nekohasekai.libbox.InterfaceUpdateListenerRef
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListenerRef
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.Notification as LibboxNotification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.RoutePrefix
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import io.nekohasekai.libbox.newCommandServer
import io.nekohasekai.libbox.setup
import io.nekohasekai.libbox.SetupOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InterfaceAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface as JavaNetworkInterface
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
        @Volatile var connectedAtMs: Long = 0L
            private set
        @Volatile private var setupCompleted = false

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, NexusVpnService::class.java).setAction(ACTION_STOP))
            }
        }
    }

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "nexus-singbox")
    }
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var commandServer: CommandServer? = null
    private var tunnelDescriptor: ParcelFileDescriptor? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var interfaceListener: InterfaceUpdateListenerRef? = null
    private var currentConfig: String? = null
    private var proxyAvailable = false
    private var proxyEnabled = false

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> executor.execute { stopRuntime(true) }
            ACTION_START -> {
                val profileId = intent.getStringExtra(EXTRA_PROFILE_ID).orEmpty()
                if (profileId.isNotBlank() && !isStarting && !isRunning) {
                    createNotificationChannel()
                    isStarting = true
                    startForeground(NOTIFICATION_ID, notification("Подключение к серверу"))
                    executor.execute { startRuntime(profileId) }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { stopRuntime(false) }
        executor.shutdown()
        super.onDestroy()
    }

    override fun onRevoke() {
        executor.execute { stopRuntime(true) }
    }

    private fun startRuntime(profileId: String) {
        var server: CommandServer? = null
        try {
            stopOtherVpnServices()
            val profile = NexusProfilesStore.get(this, profileId)
                ?: throw IllegalArgumentException("Профиль сервера не найден.")
            activeProfileName = profile.name
            ensureLibboxSetup()
            server = checkNotNull(newCommandServer(this, this)) {
                "Не удалось создать sing-box runtime."
            }
            server.start()
            commandServer = server
            val config = makeConfig(profile)
            currentConfig = config
            server.startOrReloadService(config, overrideOptions())
            isRunning = true
            isStarting = false
            connectedAtMs = System.currentTimeMillis()
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, notification("Подключено · ${profile.name}"))
            Log.i(TAG, "Connected: ${profile.protocol} ${profile.server}:${profile.port}")
        } catch (error: Throwable) {
            Log.e(TAG, "sing-box start failed", error)
            runCatching { server?.closeService() }
            runCatching { server?.goClose() }
            if (commandServer === server) commandServer = null
            isRunning = false
            isStarting = false
            activeProfileName = ""
            connectedAtMs = 0L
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
        if (setupCompleted) return
        val working = File(noBackupFilesDir, "singbox-work").apply { mkdirs() }
        setup(
            SetupOptions(
                basePath = filesDir.path,
                workingPath = working.path,
                tempPath = cacheDir.path,
                fixAndroidStack = true,
                commandServerListenPort = 0,
                commandServerSecret = "",
                logMaxLines = 1000,
                debug = false,
                crashReportSource = "KJ6NEXUS",
                appVersion = "5",
                appMarketingVersion = "0.5.0",
                oomKillerEnabled = false,
                oomKillerDisabled = true,
                oomMemoryLimit = 0L,
                powerReportEnabled = false,
                platformMetadata = JSONObject()
                    .put("os", "Android " + Build.VERSION.RELEASE)
                    .put("sdk", Build.VERSION.SDK_INT)
                    .put("manufacturer", Build.MANUFACTURER)
                    .put("model", Build.MODEL)
                    .toString()
            )
        )
        setupCompleted = true
    }

    private fun overrideOptions(): OverrideOptions {
        val prefs = getSharedPreferences("nexus_routing", Context.MODE_PRIVATE)
        val mode = prefs.getString("mode", "INCLUDE") ?: "INCLUDE"
        val selected = prefs.getStringSet("included_packages", emptySet()).orEmpty()
            .filter { app ->
                runCatching { packageManager.getApplicationInfo(app, 0) }.isSuccess
            }.toSet()
        val includePackages: List<String>
        val excludePackages: List<String>
        when (mode) {
            "INCLUDE" -> {
                includePackages = (selected + packageName).toList()
                excludePackages = emptyList()
            }
            "EXCLUDE" -> {
                includePackages = emptyList()
                excludePackages = (selected - packageName).toList()
            }
            else -> {
                includePackages = emptyList()
                excludePackages = emptyList()
            }
        }
        return OverrideOptions(false, includePackages, excludePackages)
    }

    private fun makeConfig(profile: NexusProfile): String {
        val proxy = JSONObject(profile.outbound.toString()).put("tag", "proxy")
        val inbound = JSONObject()
            .put("type", "tun")
            .put("tag", "tun-in")
            .put("interface_name", "tun0")
            .put("address", JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
            .put("mtu", 1400)
            .put("auto_route", true)
            .put("strict_route", true)
            .put("stack", "mixed")
        val outbounds = JSONArray()
            .put(proxy)
            .put(JSONObject().put("type", "direct").put("tag", "direct"))
            .put(JSONObject().put("type", "block").put("tag", "block"))
        val dns = JSONObject()
            .put(
                "servers",
                JSONArray().put(
                    JSONObject()
                        .put("type", "https")
                        .put("tag", "remote-dns")
                        .put("server", "1.1.1.1")
                        .put("server_port", 443)
                        .put("path", "/dns-query")
                        .put("tls", JSONObject().put("enabled", true).put("server_name", "cloudflare-dns.com"))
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
            .put("inbounds", JSONArray().put(inbound))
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
        connectedAtMs = 0L
        commandServer?.let { server ->
            runCatching { server.closeService() }
            runCatching { server.goClose() }
        }
        commandServer = null
        tunnelDescriptor?.close()
        tunnelDescriptor = null
        closeDefaultInterfaceMonitor(interfaceListener)
        if (stopService) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun serviceStop() {
        executor.execute { stopRuntime(true) }
    }

    override fun serviceReload() {
        val config = currentConfig ?: return
        val server = commandServer ?: return
        runCatching { server.startOrReloadService(config, overrideOptions()) }
            .onFailure { Log.e(TAG, "Reload sing-box failed", it) }
    }

    override fun getSystemProxyStatus(): SystemProxyStatus =
        SystemProxyStatus(available = proxyAvailable, enabled = proxyEnabled)

    override fun setSystemProxyEnabled(enabled: Boolean) {
        proxyEnabled = enabled
        serviceReload()
    }

    override fun triggerNativeCrash() {
        Log.w(TAG, "Native crash trigger is disabled in release builds.")
    }

    override fun writeDebugMessage(message: String) {
        Log.d(TAG, message)
    }

    override fun connectSSHAgent(): Int = -1

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        check(protect(fd)) { "VpnService.protect() failed for sing-box socket." }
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
            Process.myUid()
        }
        val resolvedUid = if (uid == Process.INVALID_UID) Process.myUid() else uid
        val packages = packageManager.getPackagesForUid(resolvedUid)?.toList().orEmpty()
        return ConnectionOwner(
            userId = resolvedUid,
            userName = packages.firstOrNull() ?: packageManager.getNameForUid(resolvedUid).orEmpty(),
            processPath = "",
            processPaths = emptyList(),
            androidPackageNames = packages
        )
    }

    override fun openTun(options: TunOptions): Int {
        check(prepare(this) == null) { "Android VPN permission is missing." }
        val builder = Builder()
            .setSession("KJ6 NEXUS")
            .setMtu(options.mtu)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        val inet4Address = options.inet4Address
        val inet6Address = options.inet6Address
        for (address in inet4Address) builder.addAddress(address.address, address.prefix)
        for (address in inet6Address) builder.addAddress(address.address, address.prefix)

        if (options.autoRoute) {
            if (options.dnsMode != DNSModeDisabled) {
                for (dnsServer in options.dnsServerAddress) builder.addDnsServer(dnsServer)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val route4 = options.inet4RouteAddress
                if (route4.isNotEmpty()) {
                    for (address in route4) builder.addRoute(address.toIpPrefix())
                } else if (inet4Address.isNotEmpty()) {
                    builder.addRoute("0.0.0.0", 0)
                }
                val route6 = options.inet6RouteAddress
                if (route6.isNotEmpty()) {
                    for (address in route6) builder.addRoute(address.toIpPrefix())
                } else if (inet6Address.isNotEmpty()) {
                    builder.addRoute("::", 0)
                }
                for (address in options.inet4RouteExcludeAddress) builder.excludeRoute(address.toIpPrefix())
                for (address in options.inet6RouteExcludeAddress) builder.excludeRoute(address.toIpPrefix())
            } else {
                for (address in options.inet4RouteRange) builder.addRoute(address.address, address.prefix)
                for (address in options.inet6RouteRange) builder.addRoute(address.address, address.prefix)
            }
            for (app in options.includePackage) {
                try {
                    builder.addAllowedApplication(app)
                } catch (error: NameNotFoundException) {
                    Log.w(TAG, "Included app not installed: $app", error)
                }
            }
            for (app in options.excludePackage) {
                try {
                    builder.addDisallowedApplication(app)
                } catch (error: NameNotFoundException) {
                    Log.w(TAG, "Excluded app not installed: $app", error)
                }
            }
        }

        if (options.httpProxyEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            proxyAvailable = true
            if (proxyEnabled) {
                builder.setHttpProxy(
                    ProxyInfo.buildDirectProxy(
                        options.httpProxyServer,
                        options.httpProxyServerPort,
                        options.httpProxyBypassDomain
                    )
                )
            }
        } else {
            proxyAvailable = false
            proxyEnabled = false
        }

        val descriptor = builder.establish()
            ?: error("Android could not establish the VPN interface.")
        tunnelDescriptor?.close()
        tunnelDescriptor = descriptor
        return descriptor.fd
    }

    private fun RoutePrefix.toIpPrefix(): IpPrefix =
        IpPrefix(InetAddress.getByName(address), prefix)

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        interfaceListener = listener
        updateDefaultInterface(listener, connectivity.activeNetwork)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                updateDefaultInterface(listener, network)
            }

            override fun onLost(network: Network) {
                updateDefaultInterface(listener, connectivity.activeNetwork)
            }
        }
        networkCallback = callback
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        networkCallback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        networkCallback = null
        if (interfaceListener === listener) interfaceListener = null
        listener?.close()
    }

    private fun updateDefaultInterface(
        listener: InterfaceUpdateListenerRef?,
        network: Network?
    ) {
        if (network == null) {
            listener?.updateDefaultInterface("", -1, false, false)
            return
        }
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
        val name = connectivity.getLinkProperties(network)?.interfaceName.orEmpty()
        val index = runCatching { JavaNetworkInterface.getByName(name)?.index ?: -1 }.getOrDefault(-1)
        listener?.updateDefaultInterface(name, index, false, false)
    }

    override fun getInterfaces(): List<LibboxNetworkInterface> {
        val interfaces = mutableListOf<LibboxNetworkInterface>()
        val physicalInterfaces = runCatching {
            JavaNetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        }.getOrDefault(emptyList())
        for (network in connectivity.allNetworks) {
            val caps = connectivity.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val properties = connectivity.getLinkProperties(network) ?: continue
            val name = properties.interfaceName ?: continue
            val physical = physicalInterfaces.firstOrNull { it.name == name } ?: continue
            val dnsServers = properties.dnsServers.mapNotNull { it.hostAddress }
            val dnsDomains = properties.domains
                ?.split(Regex("""[,\s]+"""))
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            val gateways = properties.routes
                .filter { it.destination.prefixLength == 0 }
                .mapNotNull { it.gateway }
                .filterNot { it.isAnyLocalAddress }
                .mapNotNull { it.hostAddress }
            val type = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> InterfaceTypeWIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> InterfaceTypeCellular
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> InterfaceTypeEthernet
                else -> InterfaceTypeOther
            }
            val flags = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                OsConstants.IFF_UP or OsConstants.IFF_RUNNING
            } else {
                0
            }
            val addresses = physical.interfaceAddresses.map { it.toPrefix() }
            interfaces.add(
                LibboxNetworkInterface(
                    index = physical.index,
                    mtu = runCatching { physical.mtu }.getOrDefault(0),
                    name = name,
                    addresses = addresses,
                    flags = flags,
                    type = type,
                    dnsServer = dnsServers,
                    dnsSearchDomain = dnsDomains,
                    gateway = gateways,
                    metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                )
            )
        }
        return interfaces
    }

    private fun InterfaceAddress.toPrefix(): String =
        if (address is Inet6Address) {
            "${Inet6Address.getByAddress(address.address).hostAddress}/$networkPrefixLength"
        } else {
            "${address.hostAddress}/$networkPrefixLength"
        }

    override fun underNetworkExtension(): Boolean = false
    override fun underAppStore(): Boolean = false
    override fun includeAllNetworks(): Boolean = false
    override fun readWIFIState(): WIFIState = WIFIState("", "")
    override fun clearDNSCache() = Unit
    override fun localDNSTransport(): LocalDNSTransport? = null
    override fun sendNotification(notification: LibboxNotification) = Unit
    override fun cancelNotification(identifier: String, typeID: Int) = Unit
    override fun startNeighborMonitor(listener: NeighborUpdateListenerRef?) = Unit
    override fun closeNeighborMonitor(listener: NeighborUpdateListenerRef?) {
        listener?.close()
    }
    override fun registerMyInterface(name: String) = Unit
    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell() {
        error("Shell integration is not enabled in KJ6 NEXUS.")
    }
    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: List<String>,
        term: String,
        rows: Int,
        cols: Int
    ): ShellSession = error("Shell integration is not enabled.")
    override fun readSystemSSHHostKey(): String = error("SSH integration is not enabled.")
    override fun lookupSFTPServer(): String = error("SFTP integration is not enabled.")
    override fun lookupUser(username: String): PlatformUser =
        PlatformUser(username, Process.myUid(), Process.myUid(), filesDir.path, "", emptyList())
    override fun tailscaleHostname(): String = "KJ6 NEXUS"
    override fun usePlatformBridge(): Boolean = false
    override fun createBridge(options: BridgeOptions): BridgeSession =
        error("Bridge integration is not enabled.")
    override fun usePlatformAutoRedirect(): Boolean = false
    override fun createAutoRedirect(
        options: ByteArray,
        handler: AutoRedirectHandlerRef?
    ): AutoRedirectSession = error("Root auto-redirect is not enabled.")
}
