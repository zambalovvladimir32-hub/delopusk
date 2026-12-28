package io.github.srxnvseid.goodbyedpi

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class NexusProfile(
    val id: String,
    val name: String,
    val protocol: String,
    val server: String,
    val port: Int,
    val outbound: JSONObject,
    val subscriptionUrl: String = "",
    val latencyMs: Int = -1,
    val favorite: Boolean = false,
)

object NexusProfilesStore {
    private const val PREFS = "nexus_secure_profiles"
    private const val DATA = "profiles_v1"
    private const val KEY_ALIAS = "ru.kj6.nativedpi.nexus-profiles"
    private const val MAX_SUBSCRIPTION_BYTES = 2 * 1024 * 1024

    fun list(context: Context): List<NexusProfile> = runCatching {
        val blob = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DATA, null)
            ?: return emptyList()
        fromJson(decode(blob))
    }.getOrElse { emptyList() }

    fun addSource(context: Context, source: String): Int {
        val trimmed = source.trim()
        require(trimmed.isNotEmpty()) { "Вставь ссылку подписки или ключ сервера." }
        val isSubscription = trimmed.startsWith("https://", true)
        val downloaded = if (isSubscription) fetchHttps(trimmed) else trimmed
        val content = decodeSubscriptionText(downloaded)
        val parsed = content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line -> runCatching { parseShareLink(line, if (isSubscription) trimmed else "") }.getOrNull() }
            .toList()
        if (parsed.isEmpty()) {
            throw IllegalArgumentException("Не нашёл поддерживаемых узлов. Поддерживаются VLESS, VMess, Trojan, Shadowsocks, Hysteria2 и TUIC.")
        }
        val dedupe = list(context).associateBy { it.outbound.toString() }.toMutableMap()
        var added = 0
        for (profile in parsed) {
            if (dedupe.containsKey(profile.outbound.toString())) continue
            dedupe[profile.outbound.toString()] = profile
            added++
        }
        save(context, dedupe.values.toList())
        return added
    }

    fun get(context: Context, id: String): NexusProfile? =
        list(context).firstOrNull { it.id == id }

    fun selectedId(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("selected_profile", null)

    fun select(context: Context, id: String) {
        require(list(context).any { it.id == id }) { "Сервер не найден." }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("selected_profile", id).apply()
    }

    fun remove(context: Context, id: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("selected_profile", null) == id) {
            prefs.edit().remove("selected_profile").apply()
        }
        save(context, list(context).filterNot { it.id == id })
    }

    fun toggleFavorite(context: Context, id: String) {
        save(context, list(context).map { if (it.id == id) it.copy(favorite = !it.favorite) else it })
    }

    fun updateLatency(context: Context, id: String, latency: Int) {
        updateLatencies(context, mapOf(id to latency))
    }

    fun updateLatencies(context: Context, latencies: Map<String, Int>) {
        if (latencies.isEmpty()) return
        save(context, list(context).map { profile ->
            latencies[profile.id]?.let { profile.copy(latencyMs = it) } ?: profile
        })
    }

    fun removeSubscription(context: Context, url: String) {
        val existing = list(context)
        val selectedId = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("selected_profile", null)
        if (existing.any { it.id == selectedId && it.subscriptionUrl == url }) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove("selected_profile").apply()
        }
        save(context, existing.filterNot { it.subscriptionUrl == url })
    }

    fun subscriptionUrls(context: Context): List<String> =
        list(context).map { it.subscriptionUrl }.filter { it.isNotBlank() }.distinct()

    fun replaceSubscription(context: Context, url: String): Int {
        val content = decodeSubscriptionText(fetchHttps(url))
        val parsed = content.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line -> runCatching { parseShareLink(line, url) }.getOrNull() }
            .toList()
        if (parsed.isEmpty()) throw IllegalArgumentException("Подписка не содержит поддерживаемых узлов.")
        val existing = list(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val selectedId = prefs.getString("selected_profile", null)
        val selectedProfile = existing.firstOrNull { it.id == selectedId && it.subscriptionUrl == url }
        val replacement = selectedProfile?.let { old ->
            parsed.firstOrNull { it.outbound.toString() == old.outbound.toString() }
        }
        val kept = existing.filterNot { it.subscriptionUrl == url }
        save(context, kept + parsed)
        if (replacement != null) {
            select(context, replacement.id)
        } else if (selectedProfile != null) {
            prefs.edit().remove("selected_profile").apply()
        }
        return parsed.size
    }

    private fun save(context: Context, profiles: List<NexusProfile>) {
        val json = JSONArray()
        profiles.forEach { profile ->
            json.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("name", profile.name)
                    .put("protocol", profile.protocol)
                    .put("server", profile.server)
                    .put("port", profile.port)
                    .put("outbound", profile.outbound)
                    .put("subscriptionUrl", profile.subscriptionUrl)
                    .put("latencyMs", profile.latencyMs)
                    .put("favorite", profile.favorite)
            )
        }
        val encrypted = encrypt(json.toString())
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(DATA, encrypted).apply()
    }

    private fun fromJson(array: JSONArray): List<NexusProfile> = buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val outbound = item.optJSONObject("outbound") ?: continue
            add(
                NexusProfile(
                    id = item.optString("id", UUID.randomUUID().toString()),
                    name = item.optString("name", outbound.optString("type", "Server")),
                    protocol = item.optString("protocol", outbound.optString("type", "unknown")),
                    server = item.optString("server", outbound.optString("server", "")),
                    port = item.optInt("port", outbound.optInt("server_port", 0)),
                    outbound = outbound,
                    subscriptionUrl = item.optString("subscriptionUrl", ""),
                    latencyMs = item.optInt("latencyMs", -1),
                    favorite = item.optBoolean("favorite", false)
                )
            )
        }
    }

    private fun secretKey(): SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decode(value: String): JSONArray {
        val payload = Base64.decode(value, Base64.NO_WRAP)
        require(payload.size > 12) { "Хранилище профилей повреждено." }
        val iv = payload.copyOfRange(0, 12)
        val encrypted = payload.copyOfRange(12, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        return JSONArray(String(cipher.doFinal(encrypted), StandardCharsets.UTF_8))
    }

    private fun fetchHttps(link: String): String {
        require(link.startsWith("https://", true)) { "Подписку разрешено загружать только по HTTPS." }
        val connection = URL(link).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "KJ6-NEXUS/0.5")
            connection.connect()
            if (connection.responseCode in 300..399) {
                val redirect = connection.getHeaderField("Location")
                    ?: throw IllegalArgumentException("Подписка вернула пустой redirect.")
                require(redirect.startsWith("https://", true)) {
                    "Небезопасный редирект подписки: разрешён только HTTPS."
                }
                connection.disconnect()
                return fetchHttps(redirect)
            }
            require(connection.responseCode in 200..299) { "Сервер подписки ответил HTTP ${connection.responseCode}." }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_SUBSCRIPTION_BYTES) { "Подписка больше 2 МБ." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            return String(bytes, StandardCharsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    private fun decodeSubscriptionText(raw: String): String {
        val trimmed = raw.trim().removePrefix("\uFEFF")
        if (trimmed.contains("://")) return trimmed
        val compact = trimmed.replace("\\s".toRegex(), "")
        val decoded = runCatching { decodeBase64Text(compact) }.getOrNull()
        return if (decoded != null && decoded.contains("://")) decoded else trimmed
    }

    private fun parseShareLink(link: String, subscriptionUrl: String): NexusProfile? {
        if (link.startsWith("vmess://", true)) return parseVmess(link, subscriptionUrl)
        val uri = URI(link)
        return when (uri.scheme?.lowercase()) {
            "vless" -> parseVless(uri, subscriptionUrl)
            "trojan" -> parseTrojan(uri, subscriptionUrl)
            "ss", "shadowsocks" -> parseShadowsocks(uri, subscriptionUrl)
            "hysteria2", "hy2" -> parseHysteria2(uri, subscriptionUrl)
            "tuic" -> parseTuic(uri, subscriptionUrl)
            else -> null
        }
    }

    private fun parseVless(uri: URI, subscriptionUrl: String): NexusProfile {
        val userId = uri.userInfo?.substringBefore(":")
            ?: throw IllegalArgumentException("VLESS: отсутствует UUID.")
        val params = query(uri.rawQuery)
        val security = params["security"]?.lowercase().orEmpty()
        val tls = if (security == "tls" || security == "reality" || params["sni"] != null) {
            tlsOptions(params, security == "reality")
        } else null
        val outbound = JSONObject()
            .put("type", "vless").put("tag", "proxy")
            .put("server", requireHost(uri)).put("server_port", requirePort(uri))
            .put("uuid", userId)
        params["flow"]?.takeIf { it.isNotBlank() }?.let { outbound.put("flow", it) }
        if (tls != null) outbound.put("tls", tls)
        addTransport(outbound, params)
        return profile(uri, "vless", outbound, subscriptionUrl)
    }

    private fun parseTrojan(uri: URI, subscriptionUrl: String): NexusProfile {
        val password = uri.userInfo ?: throw IllegalArgumentException("Trojan: отсутствует пароль.")
        val params = query(uri.rawQuery)
        val outbound = JSONObject()
            .put("type", "trojan").put("tag", "proxy")
            .put("server", requireHost(uri)).put("server_port", requirePort(uri))
            .put("password", URLDecoder.decode(password, "UTF-8"))
            .put("tls", tlsOptions(params, false))
        addTransport(outbound, params)
        return profile(uri, "trojan", outbound, subscriptionUrl)
    }

    private fun parseShadowsocks(uri: URI, subscriptionUrl: String): NexusProfile {
        val userInfo = uri.rawUserInfo ?: throw IllegalArgumentException("Shadowsocks: отсутствуют method/password.")
        val decoded = runCatching { decodeBase64Text(userInfo) }.getOrDefault(userInfo)
        val separator = decoded.indexOf(':')
        require(separator > 0 && separator < decoded.lastIndex) { "Shadowsocks: неверный method/password." }
        val outbound = JSONObject()
            .put("type", "shadowsocks").put("tag", "proxy")
            .put("server", requireHost(uri)).put("server_port", requirePort(uri))
            .put("method", decoded.substring(0, separator))
            .put("password", decoded.substring(separator + 1))
        return profile(uri, "shadowsocks", outbound, subscriptionUrl)
    }

    private fun parseHysteria2(uri: URI, subscriptionUrl: String): NexusProfile {
        val password = uri.userInfo ?: throw IllegalArgumentException("Hysteria2: отсутствует пароль.")
        val params = query(uri.rawQuery)
        val outbound = JSONObject()
            .put("type", "hysteria2").put("tag", "proxy")
            .put("server", requireHost(uri)).put("server_port", requirePort(uri))
            .put("password", URLDecoder.decode(password, "UTF-8"))
            .put("tls", tlsOptions(params, false))
        if (params["obfs"] == "salamander") {
            outbound.put("obfs", JSONObject().put("type", "salamander").put("password", params["obfs-password"].orEmpty()))
        }
        return profile(uri, "hysteria2", outbound, subscriptionUrl)
    }

    private fun parseTuic(uri: URI, subscriptionUrl: String): NexusProfile {
        val auth = uri.userInfo.orEmpty().split(":", limit = 2)
        require(auth.size == 2) { "TUIC: нужны UUID и пароль." }
        val params = query(uri.rawQuery)
        val outbound = JSONObject()
            .put("type", "tuic").put("tag", "proxy")
            .put("server", requireHost(uri)).put("server_port", requirePort(uri))
            .put("uuid", URLDecoder.decode(auth[0], "UTF-8"))
            .put("password", URLDecoder.decode(auth[1], "UTF-8"))
            .put("congestion_control", params["congestion_control"] ?: "bbr")
            .put("tls", tlsOptions(params, false))
        return profile(uri, "tuic", outbound, subscriptionUrl)
    }

    private fun parseVmess(link: String, subscriptionUrl: String): NexusProfile {
        val payload = decodeBase64Text(link.substringAfter("://"))
        val obj = JSONObject(payload)
        val host = obj.optString("add")
        val port = obj.optString("port").toIntOrNull() ?: obj.optInt("port")
        val uuid = obj.optString("id")
        require(host.isNotBlank() && port > 0 && uuid.isNotBlank()) { "VMess: неполный адрес сервера." }
        val security = obj.optString("tls").lowercase()
        val tls = if (security.isNotBlank() && security != "none") {
            JSONObject().put("enabled", true)
                .put("server_name", obj.optString("sni").ifBlank { obj.optString("host").ifBlank { host } })
                .put("utls", JSONObject().put("enabled", true).put("fingerprint", obj.optString("fp").ifBlank { "chrome" }))
        } else null
        val outbound = JSONObject()
            .put("type", "vmess").put("tag", "proxy")
            .put("server", host).put("server_port", port)
            .put("uuid", uuid)
            .put("alter_id", obj.optString("aid").toIntOrNull() ?: 0)
            .put("security", obj.optString("scy").ifBlank { "auto" })
        if (tls != null) outbound.put("tls", tls)
        when (obj.optString("net").lowercase()) {
            "ws" -> outbound.put("transport", JSONObject().put("type", "ws")
                .put("path", obj.optString("path").ifBlank { "/" })
                .put("headers", JSONObject().put("Host", obj.optString("host"))))
            "grpc" -> outbound.put("transport", JSONObject().put("type", "grpc").put("service_name", obj.optString("path")))
        }
        val name = obj.optString("ps").ifBlank { "$host:$port" }
        return NexusProfile(UUID.randomUUID().toString(), name, "vmess", host, port, outbound, subscriptionUrl)
    }

    private fun tlsOptions(params: Map<String, String>, reality: Boolean): JSONObject {
        val serverName = params["sni"] ?: params["peer"] ?: ""
        val tls = JSONObject().put("enabled", true)
        if (serverName.isNotBlank()) tls.put("server_name", serverName)
        tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", params["fp"]?.takeIf { it.isNotBlank() } ?: "chrome"))
        if (reality) {
            val publicKey = params["pbk"] ?: params["public_key"]
                ?: throw IllegalArgumentException("Reality: отсутствует pbk (public key).")
            tls.put("reality", JSONObject().put("enabled", true).put("public_key", publicKey).put("short_id", params["sid"].orEmpty()))
        }
        return tls
    }

    private fun addTransport(outbound: JSONObject, params: Map<String, String>) {
        when (params["type"]?.lowercase()) {
            "ws" -> {
                val transport = JSONObject().put("type", "ws")
                params["path"]?.let { transport.put("path", it) }
                params["host"]?.let { transport.put("headers", JSONObject().put("Host", it)) }
                outbound.put("transport", transport)
            }
            "grpc" -> outbound.put("transport", JSONObject().put("type", "grpc")
                .put("service_name", params["serviceName"] ?: params["service_name"] ?: ""))
            "httpupgrade" -> outbound.put("transport", JSONObject().put("type", "httpupgrade")
                .put("path", params["path"] ?: "/"))
        }
    }

    private fun profile(uri: URI, protocol: String, outbound: JSONObject, subscriptionUrl: String): NexusProfile {
        val name = uri.rawFragment?.let { URLDecoder.decode(it, "UTF-8") }?.takeIf { it.isNotBlank() }
            ?: "${requireHost(uri)}:${requirePort(uri)}"
        return NexusProfile(UUID.randomUUID().toString(), name, protocol, requireHost(uri), requirePort(uri), outbound, subscriptionUrl)
    }

    private fun requireHost(uri: URI): String =
        uri.host?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("В ссылке не указан сервер.")

    private fun requirePort(uri: URI): Int =
        uri.port.takeIf { it in 1..65535 } ?: throw IllegalArgumentException("В ссылке не указан порт.")

    private fun query(rawQuery: String?): Map<String, String> =
        rawQuery.orEmpty().split("&").filter { it.isNotBlank() }.associate { item ->
            val pair = item.split("=", limit = 2)
            URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair.getOrElse(1) { "" }, "UTF-8")
        }

    private fun decodeBase64Text(value: String): String {
        val compact = value.substringBefore("#").trim()
        val normalized = compact.replace('-', '+').replace('_', '/')
        val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
        return String(Base64.decode(padded, Base64.DEFAULT), StandardCharsets.UTF_8)
    }
}
