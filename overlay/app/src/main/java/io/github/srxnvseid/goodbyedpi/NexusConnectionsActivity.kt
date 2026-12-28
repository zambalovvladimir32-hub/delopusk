package io.github.srxnvseid.goodbyedpi

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class NexusConnectionsActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor { task -> Thread(task, "nexus-profiles") }
    private val probePool = Executors.newFixedThreadPool(6) { task -> Thread(task, "nexus-node-probe") }
    private lateinit var listContainer: LinearLayout
    private lateinit var summary: TextView
    private lateinit var subscriptionSummary: TextView
    private lateinit var searchInput: EditText
    private var favoritesOnly = false
    private var activeProtocolFilter = "ALL"
    private var pendingProfileId: String? = null

    private val primary = Color.rgb(241, 247, 239)
    private val secondary = Color.rgb(177, 193, 180)
    private val accent = Color.rgb(183, 245, 107)
    private val surface = Color.rgb(13, 30, 20)
    private val background = Color.rgb(7, 19, 13)

    private val vpnConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = pendingProfileId
        pendingProfileId = null
        if (result.resultCode == RESULT_OK && id != null) {
            startNexusTunnel(id)
        } else {
            toast("Разрешение Android на VPN не выдано.")
        }
    }

    private val openTextFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        io.execute {
            val text = runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: throw IllegalArgumentException("Не удалось прочитать файл.")
            }.getOrElse { error ->
                runOnUiThread { toast(error.message ?: "Ошибка чтения файла.") }
                return@execute
            }
            runCatching { NexusProfilesStore.addSource(this, text) }
                .onSuccess { count -> runOnUiThread { toast("Добавлено серверов: $count"); renderProfiles() } }
                .onFailure { error -> runOnUiThread { toast(error.message ?: "Не удалось импортировать файл.") } }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = background
        window.navigationBarColor = background
        window.decorView.systemUiVisibility = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(18))
            setBackgroundColor(this@NexusConnectionsActivity.background)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 34f
            setTextColor(primary)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(48))
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "Серверы"
            textSize = 23f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val add = TextView(this).apply {
            text = "+"
            textSize = 30f
            setTextColor(accent)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { showAddDialog() }
        }
        header.addView(back)
        header.addView(title)
        header.addView(add)
        root.addView(header)

        summary = TextView(this).apply {
            textSize = 13f
            setTextColor(secondary)
            setPadding(dp(2), dp(5), dp(2), dp(14))
        }
        root.addView(summary)

        val subscriptionCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(surface, dp(16))
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }
        val subscriptionText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val subscriptionTitle = TextView(this).apply {
            text = "ПОДПИСКА KJ6 NEXUS"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
        }
        subscriptionSummary = TextView(this).apply {
            text = "Подписка ещё не добавлена"
            textSize = 12f
            setTextColor(secondary)
            setPadding(0, dp(4), 0, 0)
        }
        subscriptionText.addView(subscriptionTitle)
        subscriptionText.addView(subscriptionSummary)
        subscriptionCard.addView(subscriptionText)
        subscriptionCard.addView(actionButton("Управлять") { showSubscriptionManager() },
            LinearLayout.LayoutParams(dp(112), dp(42)))
        root.addView(subscriptionCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(12) })

        searchInput = EditText(this).apply {
            hint = "Поиск сервера или протокола"
            setTextColor(primary)
            setHintTextColor(secondary)
            textSize = 14f
            setSingleLine(true)
            background = rounded(surface, dp(14))
            setPadding(dp(14), 0, dp(14), 0)
        }
        root.addView(searchInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        actions.addView(actionButton("Все") { favoritesOnly = false; renderProfiles() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        actions.addView(actionButton("Избранное") { favoritesOnly = true; renderProfiles() }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(8) })
        actions.addView(actionButton("Обновить") { refreshSubscriptions() }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(8) })
        root.addView(actions)

        val protocolScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
        }
        val protocolStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf(
            "Все" to "ALL",
            "VLESS" to "vless",
            "VMess" to "vmess",
            "Trojan" to "trojan",
            "Shadowsocks" to "shadowsocks",
            "Hysteria2" to "hysteria2",
            "TUIC" to "tuic"
        ).forEach { (label, key) ->
            protocolStrip.addView(
                protocolChip(label, key),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36))
                    .apply { rightMargin = dp(6) }
            )
        }
        protocolScroll.addView(protocolStrip)
        root.addView(protocolScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))

        val shortcuts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        shortcuts.addView(actionButton("Автовыбор") { autoSelectServer() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        shortcuts.addView(actionButton("Из файла") {
            openTextFile.launch(arrayOf("text/*", "application/octet-stream"))
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(8) })
        shortcuts.addView(actionButton("Из буфера") { importClipboard() }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(8) })
        root.addView(shortcuts)

        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(20))
        }
        scroll.addView(listContainer)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        addBottomNavigation(root)

        searchInput.addTextChangedListener(SimpleTextWatcher { renderProfiles() })
        setContentView(root)
        renderProfiles()
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = radius.toFloat()
            setColor(color)
            setStroke(dp(1), Color.rgb(28, 56, 39))
        }

    private fun protocolChip(label: String, key: String): TextView =
        TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(13), 0, dp(13), 0)
            setTextColor(if (activeProtocolFilter == key) Color.rgb(16, 32, 15) else primary)
            background = rounded(
                if (activeProtocolFilter == key) accent else surface,
                dp(18)
            )
            setOnClickListener {
                activeProtocolFilter = key
                renderProfiles()
            }
        }

    private fun addBottomNavigation(root: LinearLayout) {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(surface, dp(18))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        fun item(label: String, active: Boolean, action: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(if (active) Color.rgb(183, 245, 107) else secondary)
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                setOnClickListener { action() }
            }
        nav.addView(item("⌂\nГлавная", false) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        })
        nav.addView(item("▤\nСерверы", true) { })
        nav.addView(item("⚙\nНастройки", false) {
            startActivity(Intent(this, SettingsActivity::class.java))
            finish()
        })
        root.addView(nav, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)).apply {
            topMargin = dp(8)
        })
    }

    private fun actionButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setTextColor(primary)
            background = rounded(surface, dp(12))
            setOnClickListener { action() }
        }

    private fun renderProfiles() {
        if (!::listContainer.isInitialized) return
        val query = if (::searchInput.isInitialized) searchInput.text.toString().trim().lowercase() else ""
        val profiles = NexusProfilesStore.list(this)
            .filter { !favoritesOnly || it.favorite }
            .filter { activeProtocolFilter == "ALL" || it.protocol.equals(activeProtocolFilter, ignoreCase = true) }
            .filter {
                query.isBlank() ||
                    it.name.lowercase().contains(query) ||
                    it.protocol.lowercase().contains(query) ||
                    it.server.lowercase().contains(query)
            }
        val allProfiles = NexusProfilesStore.list(this)
        val total = allProfiles.size
        val subscriptionUrls = NexusProfilesStore.subscriptionUrls(this)
        val subscriptionProfiles = allProfiles.count { it.subscriptionUrl.isNotBlank() }
        subscriptionSummary.text = if (subscriptionUrls.isEmpty()) {
            "Подписка не подключена · добавь ссылку после оформления"
        } else {
            "${subscriptionUrls.size} подписок · $subscriptionProfiles серверов"
        }
        summary.text = if (NexusVpnService.isRunning) {
            "Подключено · ${NexusVpnService.activeProfileName} · ${total} серверов"
        } else {
            "Сохранено серверов: $total"
        }
        listContainer.removeAllViews()
        if (profiles.isEmpty()) {
            val empty = TextView(this).apply {
                text = if (total == 0) {
                    "Список пока пуст. Добавь ссылку подписки, серверный ключ или текстовый файл."
                } else {
                    "По этому фильтру серверы не найдены."
                }
                textSize = 14f
                setTextColor(secondary)
                setPadding(dp(12), dp(24), dp(12), dp(24))
            }
            listContainer.addView(empty)
            return
        }
        val providerGroups = profiles.groupBy { it.subscriptionUrl }
        providerGroups.forEach { (source, providerProfiles) ->
            val providerName = if (source.isBlank()) {
                "Отдельные серверы"
            } else {
                source.substringAfter("://").substringBefore("/").ifBlank { "Подписка" }
            }
            val providerHeader = TextView(this).apply {
                text = providerName + " · " + providerProfiles.size
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accent)
                setPadding(dp(4), dp(8), dp(4), dp(8))
            }
            listContainer.addView(providerHeader)
            providerProfiles.forEach { profile ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(surface, dp(16))
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(10) }
            }
            val heading = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val labelColumn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val name = TextView(this).apply {
                text = profile.name
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(primary)
            }
            val detail = TextView(this).apply {
                text = "${profile.protocol.uppercase()} · ${profile.server}:${profile.port}"
                textSize = 12f
                setTextColor(secondary)
                setPadding(0, dp(4), 0, 0)
            }
            val state = TextView(this).apply {
                text = if (NexusVpnService.isRunning && NexusVpnService.activeProfileName == profile.name) "ПОДКЛЮЧЕНО"
                else if (profile.latencyMs >= 0) "TCP ${profile.latencyMs} мс"
                else "Сервер"
                textSize = 11f
                setTextColor(accent)
            }
            labelColumn.addView(name)
            labelColumn.addView(detail)
            heading.addView(labelColumn)
            heading.addView(state)
            card.addView(heading)

            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, 0)
            }
            buttons.addView(actionButton(if (NexusVpnService.isRunning && NexusVpnService.activeProfileName == profile.name) "Отключить" else "Подключить") {
                if (NexusVpnService.isRunning && NexusVpnService.activeProfileName == profile.name) {
                    NexusVpnService.stop(this@NexusConnectionsActivity)
                    renderProfiles()
                } else {
                    requestConnection(profile.id)
                }
            }, LinearLayout.LayoutParams(0, dp(42), 1f))
            buttons.addView(actionButton(if (profile.favorite) "★" else "☆") {
                NexusProfilesStore.toggleFavorite(this, profile.id)
                renderProfiles()
            }, LinearLayout.LayoutParams(dp(50), dp(42)).apply { leftMargin = dp(6) })
            buttons.addView(actionButton("Проверить") { checkPort(profile) }, LinearLayout.LayoutParams(dp(90), dp(42)).apply { leftMargin = dp(6) })
            buttons.addView(actionButton("Удалить") {
                AlertDialog.Builder(this)
                    .setMessage("Удалить сервер «${profile.name}»?")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить") { _, _ ->
                        NexusProfilesStore.remove(this, profile.id)
                        renderProfiles()
                    }
                    .show()
            }, LinearLayout.LayoutParams(dp(82), dp(42)).apply { leftMargin = dp(6) })
            card.addView(buttons)
            listContainer.addView(card)
            }
        }
    }


    private fun showSubscriptionManager() {
        val urls = NexusProfilesStore.subscriptionUrls(this)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        val description = TextView(this).apply {
            text = "Вставь HTTPS-адрес подписки KJ6 NEXUS, который будет выдан после оформления тарифа. Ссылка содержит секретный токен — не публикуй её."
            textSize = 13f
            setTextColor(secondary)
        }
        panel.addView(description)
        val input = EditText(this).apply {
            hint = "https://домен/v1/subscribe/токен"
            setTextColor(primary)
            setHintTextColor(secondary)
            textSize = 13f
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            background = rounded(surface, dp(12))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        panel.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
            topMargin = dp(12)
        })
        val currentTitle = TextView(this).apply {
            text = "Подключённые подписки: ${urls.size}"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            setPadding(0, dp(14), 0, dp(6))
        }
        panel.addView(currentTitle)
        if (urls.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "Пока нет подписок. Отдельные серверы можно добавлять через кнопку «+»."
                textSize = 12f
                setTextColor(secondary)
            })
        } else {
            urls.forEach { url ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                val host = android.net.Uri.parse(url).host ?: "Подписка KJ6 NEXUS"
                val nodeCount = NexusProfilesStore.list(this).count { it.subscriptionUrl == url }
                row.addView(TextView(this).apply {
                    text = "$host · $nodeCount узлов"
                    textSize = 12f
                    setTextColor(secondary)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(actionButton("Удалить") {
                    AlertDialog.Builder(this@NexusConnectionsActivity)
                        .setMessage("Удалить подписку $host и все её серверы с этого устройства?")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Удалить") { _, _ ->
                            NexusProfilesStore.removeSubscription(this@NexusConnectionsActivity, url)
                            panel.removeView(row)
                            currentTitle.text = "Подключённые подписки: ${NexusProfilesStore.subscriptionUrls(this@NexusConnectionsActivity).size}"
                            toast("Подписка удалена с устройства.")
                            renderProfiles()
                        }
                        .show()
                }, LinearLayout.LayoutParams(dp(88), dp(38)))
                panel.addView(row)
            }
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Моя подписка KJ6 NEXUS")
            .setView(panel)
            .setNegativeButton("Закрыть", null)
            .setNeutralButton("Обновить", null)
            .setPositiveButton("Подключить", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val url = input.text.toString().trim()
                if (!url.startsWith("https://", true) || android.net.Uri.parse(url).host.isNullOrBlank()) {
                    toast("Нужна действующая HTTPS-ссылка подписки.")
                    return@setOnClickListener
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                io.execute {
                    val result = runCatching {
                        if (urls.contains(url)) NexusProfilesStore.replaceSubscription(this, url)
                        else NexusProfilesStore.addSource(this, url)
                    }
                    runOnUiThread {
                        dialog.dismiss()
                        result.onSuccess { count ->
                            toast("Подписка подключена · узлов получено: $count")
                            renderProfiles()
                        }.onFailure { error ->
                            toast(error.message ?: "Не удалось подключить подписку.")
                        }
                    }
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                refreshSubscriptions()
            }
        }
        dialog.show()
    }

    private fun showAddDialog() {
        val input = EditText(this).apply {
            hint = "https://… или vless://…"
            setTextColor(primary)
            setHintTextColor(secondary)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle("Добавить сервер или подписку")
            .setMessage("Вставь HTTPS-ссылку подписки либо ссылку VLESS, VMess, Trojan, Shadowsocks, Hysteria2 или TUIC.")
            .setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Импортировать") { _, _ -> importSource(input.text.toString()) }
            .show()
    }

    private fun importClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (text.isBlank()) {
            toast("Буфер обмена пуст.")
        } else {
            importSource(text)
        }
    }

    private fun importSource(source: String) {
        io.execute {
            runCatching { NexusProfilesStore.addSource(this, source) }
                .onSuccess { count ->
                    runOnUiThread {
                        toast("Импортировано серверов: $count")
                        favoritesOnly = false
                        searchInput.setText("")
                        renderProfiles()
                    }
                }
                .onFailure { error ->
                    runOnUiThread { toast(error.message ?: "Не удалось импортировать.") }
                }
        }
    }

    private fun refreshSubscriptions() {
        val urls = NexusProfilesStore.subscriptionUrls(this)
        if (urls.isEmpty()) {
            toast("Нет подписок для обновления. Добавь HTTPS-ссылку.")
            return
        }
        io.execute {
            var updated = 0
            val failures = mutableListOf<String>()
            urls.forEach { url ->
                runCatching { NexusProfilesStore.replaceSubscription(this, url) }
                    .onSuccess { updated += it }
                    .onFailure { failures.add(it.message ?: url) }
            }
            runOnUiThread {
                val message = if (failures.isEmpty()) "Обновлено серверов: $updated"
                else "Обновлено: $updated · ошибок подписки: ${failures.size}"
                toast(message)
                renderProfiles()
            }
        }
    }


    private fun autoSelectServer() {
        val candidates = NexusProfilesStore.list(this)
            .filter { it.protocol.lowercase() in setOf("vless", "vmess", "trojan", "shadowsocks") }
            .take(24)
        if (candidates.isEmpty()) {
            toast("Для автоподбора пока нет TCP-серверов. Hysteria2 и TUIC требуют отдельной UDP-проверки.")
            return
        }
        toast("Проверяю TCP-отклик серверов…")
        io.execute {
            val probes = candidates.map { profile ->
                CompletableFuture.supplyAsync({
                    val started = System.nanoTime()
                    runCatching {
                        Socket().use { socket ->
                            socket.connect(InetSocketAddress(profile.server, profile.port), 2500)
                        }
                        profile to ((System.nanoTime() - started) / 1_000_000).toInt()
                    }.getOrNull()
                }, probePool)
            }
            val measured = probes.mapNotNull { future ->
                runCatching { future.get(4, TimeUnit.SECONDS) }.getOrNull()
            }
            NexusProfilesStore.updateLatencies(this, measured.associate { it.first.id to it.second })
            val best = measured.minByOrNull { it.second }
            if (best != null) {
                NexusProfilesStore.select(this, best.first.id)
            }
            runOnUiThread {
                if (best == null) {
                    toast("Не удалось проверить TCP-серверы. Проверь подключение к интернету.")
                } else {
                    toast("Выбран ${best.first.name} · TCP ${best.second} мс. Это предварительный отклик порта, не замер скорости VPN.")
                }
                renderProfiles()
            }
        }
    }

    private fun checkPort(profile: NexusProfile) {
        if (profile.protocol.lowercase() in setOf("hysteria2", "tuic")) {
            toast("UDP-протокол: TCP-проверка порта неприменима.")
            return
        }
        toast("Проверяю TCP-порт…")
        io.execute {
            val started = System.nanoTime()
            val result = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(profile.server, profile.port), 3000)
                }
                ((System.nanoTime() - started) / 1_000_000).toInt()
            }
            result.onSuccess { NexusProfilesStore.updateLatency(this, profile.id, it) }
            runOnUiThread {
                result.onSuccess { toast("TCP-порт доступен · $it мс") }
                    .onFailure { toast("TCP-порт не ответил: ${it.message ?: "timeout"}") }
                renderProfiles()
            }
        }
    }

    private fun requestConnection(profileId: String) {
        val consent = VpnService.prepare(this)
        if (consent != null) {
            pendingProfileId = profileId
            vpnConsent.launch(consent)
        } else {
            startNexusTunnel(profileId)
        }
    }

    private fun startNexusTunnel(profileId: String) {
        runCatching { NexusProfilesStore.select(this, profileId) }
            .onFailure { toast(it.message ?: "Не удалось выбрать сервер."); return }
        val intent = Intent(this, NexusVpnService::class.java)
            .setAction(NexusVpnService.ACTION_START)
            .putExtra(NexusVpnService.EXTRA_PROFILE_ID, profileId)
        ContextCompat.startForegroundService(this, intent)
        toast("Подключаю KJ6 NEXUS…")
        window.decorView.postDelayed({ renderProfiles() }, 1200L)
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onResume() {
        super.onResume()
        if (::listContainer.isInitialized) renderProfiles()
    }

    override fun onDestroy() {
        io.shutdown()
        probePool.shutdownNow()
        super.onDestroy()
    }
}

private class SimpleTextWatcher(private val onChanged: () -> Unit) : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
    override fun afterTextChanged(s: Editable?) = onChanged()
}
