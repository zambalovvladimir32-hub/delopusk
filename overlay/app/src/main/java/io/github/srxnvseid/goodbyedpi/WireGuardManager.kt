package io.github.srxnvseid.goodbyedpi

import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.Executors

enum class WireGuardState {
    OFF, CONNECTING, ON, DISCONNECTING
}

/**
 * Owns the WireGuard backend for this app process.
 * Configurations contain private keys and are stored outside Android backup.
 */
object WireGuardManager {
    private const val CONFIG_FILE = "kj6-wireguard.conf"
    private const val PREFS = "wireguard"
    private const val KEY_CONFIG_NAME = "config_name"
    private const val MAX_CONFIG_BYTES = 64 * 1024
    private const val TUNNEL_NAME = "kj6vpn"

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "kj6-wireguard")
    }
    private val listeners = java.util.concurrent.CopyOnWriteArraySet<(WireGuardState) -> Unit>()

    @Volatile
    var state: WireGuardState = WireGuardState.OFF
        private set

    @Volatile
    var connectedAtMs: Long = 0L
        private set

    @Volatile
    private var backend: GoBackend? = null

    @Volatile
    private var tunnel: Tunnel? = null

    fun addStateListener(listener: (WireGuardState) -> Unit) {
        listeners.add(listener)
        listener(state)
    }

    fun removeStateListener(listener: (WireGuardState) -> Unit) {
        listeners.remove(listener)
    }

    private fun setState(next: WireGuardState) {
        state = next
        listeners.forEach { listener ->
            try {
                listener(next)
            } catch (_: Exception) {
                // A screen may disappear while the background tunnel changes.
            }
        }
    }

    fun hasConfig(context: Context): Boolean =
        configFile(context).isFile && configFile(context).length() in 1L..MAX_CONFIG_BYTES.toLong()

    fun configName(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CONFIG_NAME, null)

    @Synchronized
    fun importConfig(context: Context, bytes: ByteArray, displayName: String) {
        check(state == WireGuardState.OFF) { "Сначала отключи WireGuard VPN." }
        require(bytes.isNotEmpty() && bytes.size <= MAX_CONFIG_BYTES) {
            "Файл пустой или больше 64 КБ."
        }
        validateConfig(bytes)

        val atomic = AtomicFile(configFile(context))
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomic.startWrite()
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            if (stream != null) atomic.failWrite(stream)
            throw error
        }

        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CONFIG_NAME, displayName.take(120))
            .apply()
    }

    internal fun validateConfig(bytes: ByteArray): Config {
        require(bytes.isNotEmpty() && bytes.size <= MAX_CONFIG_BYTES) {
            "Недопустимый размер конфигурации."
        }
        val config = Config.parse(ByteArrayInputStream(bytes))
        require(config.getPeers().size == 1) {
            "Нужна конфигурация с одним сервером WireGuard."
        }
        val peer = config.getPeers().first()
        require(peer.getEndpoint().isPresent) {
            "В конфигурации не указан Endpoint сервера."
        }
        require(peer.getAllowedIps().any { it.getMask() == 0 }) {
            "Это не full-tunnel конфигурация: в AllowedIPs нужен маршрут 0.0.0.0/0."
        }
        require(config.getInterface().getAddresses().isNotEmpty()) {
            "В конфигурации не указан адрес клиента."
        }
        return config
    }

    private fun configFile(context: Context): File =
        File(context.noBackupFilesDir, CONFIG_FILE)

    private fun loadConfig(context: Context): Config {
        val file = configFile(context)
        check(file.isFile && file.length() in 1L..MAX_CONFIG_BYTES.toLong()) {
            "Сначала импортируй конфигурацию WireGuard (.conf)."
        }

        val prefs = context.getSharedPreferences("nexus_routing", Context.MODE_PRIVATE)
        val mode = prefs.getString("mode", "INCLUDE") ?: "INCLUDE"
        val selected = prefs.getStringSet("included_packages", emptySet()).orEmpty()
            .filterTo(mutableSetOf()) { app ->
                runCatching { context.packageManager.getApplicationInfo(app, 0) }.isSuccess
            }
        val included = (selected + context.packageName).sorted().joinToString(", ")
        val excluded = selected.minus(context.packageName).sorted().joinToString(", ")
        val applicationRule = when (mode) {
            "INCLUDE" -> "IncludedApplications = $included"
            "EXCLUDE" -> excluded.takeIf { it.isNotEmpty() }?.let { "ExcludedApplications = $it" }
            else -> null
        }

        val source = file.readBytes().toString(Charsets.UTF_8)
        val clean = source.lineSequence().filterNot { line ->
            val key = line.substringBefore("#").substringBefore("=").trim()
            key.equals("IncludedApplications", ignoreCase = true) ||
                key.equals("ExcludedApplications", ignoreCase = true)
        }.joinToString("\n")

        if (applicationRule == null) {
            return validateConfig(clean.toByteArray(Charsets.UTF_8))
        }

        val interfaceHeader = Regex("(?m)^[ \\t]*\\\\[Interface][ \\t]*$").find(clean)
            ?: throw IllegalArgumentException("В конфигурации отсутствует секция [Interface].")
        val insertAt = interfaceHeader.range.last + 1
        val routed = clean.substring(0, insertAt) + "\n" + applicationRule + clean.substring(insertAt)
        return validateConfig(routed.toByteArray(Charsets.UTF_8))
    }
    /**
     * Start remote WireGuard. Stop the old local DPI VPN first because Android
     * only permits one active VPN interface at a time.
     */
    fun connect(context: Context, completion: (Boolean, String) -> Unit) {
        if (!hasConfig(context)) {
            completion(false, "Сначала импортируй файл WireGuard .conf.")
            return
        }
        if (state != WireGuardState.OFF) {
            completion(false, "WireGuard уже подключается или работает.")
            return
        }

        val app = context.applicationContext
        setState(WireGuardState.CONNECTING)

        // Called from the foreground Activity, so Android permits the service command.
        if (DpiVpnService.currentState != VpnState.OFF) {
            try {
                app.startService(
                    Intent(app, DpiVpnService::class.java).setAction(DpiVpnService.ACTION_STOP)
                )
            } catch (_: Exception) {
                setState(WireGuardState.OFF)
                completion(false, "Не удалось остановить локальный режим DPI.")
                return
            }
        }

        executor.execute {
            try {
                val deadline = System.currentTimeMillis() + 10_000L
                while (DpiVpnService.currentState != VpnState.OFF &&
                    System.currentTimeMillis() < deadline
                ) {
                    Thread.sleep(100L)
                }
                check(DpiVpnService.currentState == VpnState.OFF) {
                    "Локальный режим DPI ещё не остановился. Попробуй снова."
                }

                val parsed = loadConfig(app)
                val activeBackend = backend ?: GoBackend(app)
                val activeTunnel = tunnel ?: object : Tunnel {
                    override fun getName(): String = TUNNEL_NAME

                    override fun onStateChange(newState: Tunnel.State) {
                        if (newState == Tunnel.State.UP) {
                            connectedAtMs = System.currentTimeMillis()
                            setState(WireGuardState.ON)
                        } else {
                            connectedAtMs = 0L
                            setState(WireGuardState.OFF)
                        }
                    }
                }

                backend = activeBackend
                tunnel = activeTunnel
                activeBackend.setState(activeTunnel, Tunnel.State.UP, parsed)
                if (state != WireGuardState.ON) {
                    connectedAtMs = System.currentTimeMillis()
                    setState(WireGuardState.ON)
                }
                completion(true, "WireGuard VPN подключён.")
            } catch (error: Exception) {
                try {
                    val activeBackend = backend
                    val activeTunnel = tunnel
                    if (activeBackend != null && activeTunnel != null) {
                        activeBackend.setState(activeTunnel, Tunnel.State.DOWN, null)
                    }
                } catch (_: Exception) {
                }
                connectedAtMs = 0L
                setState(WireGuardState.OFF)
                completion(false, error.message?.take(180) ?: "Проверь конфигурацию и доступность сервера.")
            }
        }
    }

    fun disconnect(completion: (Boolean, String) -> Unit = { _, _ -> }) {
        if (state == WireGuardState.OFF) {
            completion(true, "VPN уже отключён.")
            return
        }
        if (state == WireGuardState.DISCONNECTING) return
        setState(WireGuardState.DISCONNECTING)
        executor.execute {
            try {
                val activeBackend = backend
                val activeTunnel = tunnel
                if (activeBackend != null && activeTunnel != null) {
                    activeBackend.setState(activeTunnel, Tunnel.State.DOWN, null)
                }
                connectedAtMs = 0L
                setState(WireGuardState.OFF)
                completion(true, "WireGuard VPN отключён.")
            } catch (error: Exception) {
                connectedAtMs = 0L
                setState(WireGuardState.OFF)
                completion(false, error.message?.take(180) ?: "Не удалось остановить VPN.")
            }
        }
    }
}
