#!/usr/bin/env python3
"""Integrate sing-box 1.15, NEXUS dashboard, subscriptions and settings."""
from __future__ import annotations

import argparse
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID = "{http://schemas.android.com/apk/res/android}"
APP = "{http://schemas.android.com/apk/res-auto}"
ET.register_namespace("android", "http://schemas.android.com/apk/res/android")
ET.register_namespace("app", "http://schemas.android.com/apk/res-auto")


def replace_once(path: Path, old: str, new: str) -> None:
    current = path.read_text(encoding="utf-8")
    count = current.count(old)
    if count != 1:
        raise SystemExit(f"{path}: expected one anchor, found {count}: {old[:100]!r}")
    path.write_text(current.replace(old, new, 1), encoding="utf-8")


def merge_strings(path: Path, values: dict[str, str]) -> None:
    tree = ET.parse(path)
    root = tree.getroot()
    for name, value in values.items():
        node = root.find(f"string[@name='{name}']")
        if node is None:
            node = ET.SubElement(root, "string", {"name": name})
        node.text = value
    ET.indent(tree, space="    ")
    tree.write(path, encoding="utf-8", xml_declaration=True)


def replace_kotlin_function(path: Path, name: str, replacement: str) -> None:
    source = path.read_text(encoding="utf-8")
    marker = f"    private fun {name}("
    start = source.find(marker)
    if start < 0:
        raise SystemExit(f"{path}: Kotlin function {name} not found")
    end = source.find("\n    }", start)
    if end < 0:
        raise SystemExit(f"{path}: closing brace for Kotlin function {name} not found")
    end += len("\n    }")
    updated = source[:start] + replacement.rstrip() + source[end:]
    path.write_text(updated, encoding="utf-8")


def find_by_id(root: ET.Element, view_id: str) -> ET.Element:
    target = f"@+id/{view_id}"
    for node in root.iter():
        if node.get(ANDROID + "id") == target:
            return node
    raise SystemExit(f"Could not find Android view id {target}")


def make_text_view(view_id: str, text: str, size: str, color: str, bold: bool = False) -> ET.Element:
    node = ET.Element("TextView", {
        ANDROID + "id": f"@+id/{view_id}",
        ANDROID + "layout_width": "match_parent",
        ANDROID + "layout_height": "wrap_content",
        ANDROID + "text": text,
        ANDROID + "textColor": color,
        ANDROID + "textSize": size,
        ANDROID + "gravity": "center",
    })
    if bold:
        node.set(ANDROID + "fontFamily", "sans-serif-medium")
    return node


def make_bottom_nav() -> ET.Element:
    nav = ET.Element("LinearLayout", {
        ANDROID + "id": "@+id/nexusBottomNavigation",
        ANDROID + "layout_width": "match_parent",
        ANDROID + "layout_height": "64dp",
        ANDROID + "layout_marginTop": "6dp",
        ANDROID + "background": "@drawable/bg_card",
        ANDROID + "gravity": "center",
        ANDROID + "orientation": "horizontal",
        ANDROID + "padding": "4dp",
    })
    items = [
        ("nexusNavHome", "⌂\nГлавная", "@color/accent"),
        ("nexusNavServers", "▤\nСерверы", "@color/text_secondary"),
        ("nexusNavSettings", "⚙\nНастройки", "@color/text_secondary"),
    ]
    for view_id, label, color in items:
        ET.SubElement(nav, "TextView", {
            ANDROID + "id": f"@+id/{view_id}",
            ANDROID + "layout_width": "0dp",
            ANDROID + "layout_height": "match_parent",
            ANDROID + "layout_weight": "1",
            ANDROID + "gravity": "center",
            ANDROID + "text": label,
            ANDROID + "textColor": color,
            ANDROID + "textSize": "12sp",
            ANDROID + "fontFamily": "sans-serif-medium",
            ANDROID + "clickable": "true",
            ANDROID + "focusable": "true",
            ANDROID + "background": "?attr/selectableItemBackground",
        })
    return nav


def redesign_main_layout(path: Path) -> None:
    tree = ET.parse(path)
    root = tree.getroot()

    for legacy_id in ("wireguardButton", "appRoutingButton", "connectionsButton"):
        for node in root.iter():
            if node.get(ANDROID + "id") == f"@+id/{legacy_id}":
                node.set(ANDROID + "visibility", "gone")

    language_bar = find_by_id(root, "languageBar")
    language_bar.set(ANDROID + "visibility", "gone")

    scroll = next((node for node in root.iter() if node.tag == "ScrollView"), None)
    if scroll is None or len(scroll) == 0:
        raise SystemExit("Main screen ScrollView is missing")
    content = scroll[0]

    if not any(node.get(ANDROID + "id") == "@+id/nexusStatsText" for node in root.iter()):
        stats = make_text_view(
            "nexusStatsText",
            "↓ —     ↑ —     • VPN не подключён",
            "12sp",
            "@color/text_secondary",
            True,
        )
        stats.set(ANDROID + "layout_marginTop", "8dp")
        stats.set(ANDROID + "layout_marginBottom", "6dp")
        content.insert(0, stats)

    subtitle = find_by_id(root, "statusSubtitle")
    parent = next(node for node in root.iter() if subtitle in list(node))
    if not any(node.get(ANDROID + "id") == "@+id/nexusSelectedServer" for node in root.iter()):
        card = ET.Element("LinearLayout", {
            ANDROID + "id": "@+id/nexusSelectedServer",
            ANDROID + "layout_width": "match_parent",
            ANDROID + "layout_height": "wrap_content",
            ANDROID + "layout_marginTop": "18dp",
            ANDROID + "background": "@drawable/bg_card_accent",
            ANDROID + "orientation": "vertical",
            ANDROID + "padding": "14dp",
            ANDROID + "clickable": "true",
            ANDROID + "focusable": "true",
        })
        card.append(make_text_view(
            "nexusSelectedServerCaption", "ВЫБРАННЫЙ СЕРВЕР", "10sp", "@color/text_muted", True
        ))
        card.append(make_text_view(
            "nexusSelectedServerName", "Выбрать сервер", "16sp", "@color/text_primary", True
        ))
        detail = make_text_view(
            "nexusSelectedServerDetail", "Добавь ссылку подписки или узел", "12sp", "@color/text_secondary"
        )
        detail.set(ANDROID + "layout_marginTop", "4dp")
        card.append(detail)
        parent.insert(list(parent).index(subtitle) + 1, card)

    selected = find_by_id(root, "nexusSelectedServer")
    selected_parent = next(node for node in root.iter() if selected in list(node))
    if not any(node.get(ANDROID + "id") == "@+id/nexusProviderCard" for node in root.iter()):
        provider = ET.Element("LinearLayout", {
            ANDROID + "id": "@+id/nexusProviderCard",
            ANDROID + "layout_width": "match_parent",
            ANDROID + "layout_height": "wrap_content",
            ANDROID + "layout_marginTop": "10dp",
            ANDROID + "background": "@drawable/bg_card",
            ANDROID + "orientation": "vertical",
            ANDROID + "padding": "14dp",
            ANDROID + "clickable": "true",
            ANDROID + "focusable": "true",
        })
        provider.append(make_text_view(
            "nexusProviderCaption", "ТЕКУЩИЙ ПРОВАЙДЕР", "10sp", "@color/text_muted", True
        ))
        provider.append(make_text_view(
            "nexusProviderName", "Подписка не добавлена", "15sp", "@color/text_primary", True
        ))
        provider_detail = make_text_view(
            "nexusProviderDetail", "Добавь URL подписки или отдельный сервер", "12sp", "@color/text_secondary"
        )
        provider_detail.set(ANDROID + "layout_marginTop", "4dp")
        provider.append(provider_detail)
        selected_parent.insert(list(selected_parent).index(selected) + 1, provider)
    footer = find_by_id(root, "footerText")
    footer_parent = next(node for node in root.iter() if footer in list(node))
    if not any(node.get(ANDROID + "id") == "@+id/nexusBottomNavigation" for node in root.iter()):
        footer_parent.insert(list(footer_parent).index(footer) + 1, make_bottom_nav())

    ET.indent(tree, space="    ")
    tree.write(path, encoding="utf-8", xml_declaration=True)


def add_settings_preferences(path: Path) -> None:
    tree = ET.parse(path)
    root = tree.getroot()
    if any(node.get(ANDROID + "key") == "nexus_servers" for node in root.iter()):
        return
    category = ET.Element("PreferenceCategory", {
        ANDROID + "title": "@string/nexus_settings_category",
        APP + "iconSpaceReserved": "false",
    })
    for key, title, summary in [
        ("nexus_servers", "@string/nexus_servers_open", "@string/nexus_servers_summary"),
        ("nexus_app_routing", "@string/nexus_app_routing_title", "@string/nexus_app_routing_summary"),
        ("nexus_wireguard", "@string/nexus_wireguard_title", "@string/nexus_wireguard_summary"),
    ]:
        category.append(ET.Element("Preference", {
            ANDROID + "key": key,
            ANDROID + "title": title,
            ANDROID + "summary": summary,
            APP + "iconSpaceReserved": "false",
            APP + "singleLineTitle": "false",
        }))
    root.insert(0, category)
    ET.indent(tree, space="    ")
    tree.write(path, encoding="utf-8", xml_declaration=True)


def add_settings_bottom_nav(path: Path) -> None:
    tree = ET.parse(path)
    root = tree.getroot()
    nav = next((node for node in root.iter() if node.get(ANDROID + "id") == "@+id/nexusBottomNavigation"), None)
    if nav is None:
        nav = make_bottom_nav()
        root.append(nav)
    for index, child in enumerate(list(nav)):
        child.set(ANDROID + "textColor", "@color/accent" if index == 2 else "@color/text_secondary")
    ET.indent(tree, space="    ")
    tree.write(path, encoding="utf-8", xml_declaration=True)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, required=True)
    source = parser.parse_args().source.resolve()
    app = source / "app"

    aar = app / "libs/libbox.aar"
    if not aar.is_file() or aar.stat().st_size < 1024 * 1024:
        raise SystemExit(f"sing-box AAR is missing or unexpectedly small: {aar}")

    replace_once(
        app / "build.gradle.kts",
        '    implementation("com.wireguard.android:tunnel:1.0.20260102")',
        '    implementation("com.wireguard.android:tunnel:1.0.20260102")\n'
        '    implementation(files("libs/libbox.aar"))',
    )

    replace_once(
        app / "build.gradle.kts",
        '            include("arm64-v8a", "armeabi-v7a", "x86_64")\\n            isUniversalApk = true',
        '            include("arm64-v8a")\\n            isUniversalApk = false',
    )

    manifest = app / "src/main/AndroidManifest.xml"
    replace_once(
        manifest,
        """        <activity
            android:name=".AppRoutingActivity"
            android:exported="false" />""",
        """        <activity
            android:name=".AppRoutingActivity"
            android:exported="false" />

        <activity
            android:name=".NexusConnectionsActivity"
            android:exported="false" />

        <service
            android:name=".NexusVpnService"
            android:exported="false"
            android:foregroundServiceType="systemExempted"
            android:permission="android.permission.BIND_VPN_SERVICE">
            <intent-filter>
                <action android:name="android.net.VpnService" />
            </intent-filter>
        </service>""",
    )

    redesign_main_layout(app / "src/main/res/layout/activity_main.xml")
    add_settings_preferences(app / "src/main/res/xml/settings.xml")
    add_settings_bottom_nav(app / "src/main/res/layout/activity_settings.xml")

    settings_activity = app / "src/main/java/io/github/srxnvseid/goodbyedpi/SettingsActivity.kt"
    replace_once(
        settings_activity,
        """            setPreferencesFromResource(R.xml.settings, rootKey)
            val ctx = requireContext()""",
        """            setPreferencesFromResource(R.xml.settings, rootKey)
            val ctx = requireContext()

            findPreference<Preference>("nexus_servers")?.setOnPreferenceClickListener {
                startActivity(Intent(ctx, NexusConnectionsActivity::class.java))
                true
            }
            findPreference<Preference>("nexus_app_routing")?.setOnPreferenceClickListener {
                startActivity(Intent(ctx, AppRoutingActivity::class.java))
                true
            }
            findPreference<Preference>("nexus_wireguard")?.setOnPreferenceClickListener {
                startActivity(Intent(ctx, WireGuardActivity::class.java))
                true
            }""",
    )
    activity = app / "src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt"
    replace_once(
        activity,
        """    private lateinit var footerText: TextView""",
        """    private lateinit var footerText: TextView
    private lateinit var nexusStatsText: TextView
    private var lastNexusRxBytes = -1L
    private var lastNexusTxBytes = -1L
    private var lastNexusStatsAtMs = 0L""",
    )
    replace_once(
        activity,
        """        statusSubtitle = findViewById(R.id.statusSubtitle)""",
        """        statusSubtitle = findViewById(R.id.statusSubtitle)
        nexusStatsText = findViewById(R.id.nexusStatsText)""",
    )
    replace_once(
        activity,
        """        findViewById<View>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }""",
        """        findViewById<View>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.nexusSelectedServer).setOnClickListener {
            startActivity(Intent(this, NexusConnectionsActivity::class.java))
        }\n        findViewById<View>(R.id.nexusProviderCard).setOnClickListener {
            startActivity(Intent(this, NexusConnectionsActivity::class.java))
        }
        findViewById<View>(R.id.nexusNavHome).setOnClickListener { }
        findViewById<View>(R.id.nexusNavServers).setOnClickListener {
            startActivity(Intent(this, NexusConnectionsActivity::class.java))
        }
        findViewById<View>(R.id.nexusNavSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }""",
    )
    replace_once(
        activity,
        """    private fun onToggleClick() {""",
        """    private val nexusVpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startSelectedNexus()
        }
    }

    private fun onToggleClick() {""",
    )
    replace_once(
        activity,
        """    private fun updatePrivateDnsBanner() {""",
        """    private fun startSelectedNexus() {
        val profileId = NexusProfilesStore.selectedId(this)
        if (profileId.isNullOrBlank() || NexusProfilesStore.get(this, profileId) == null) {
            startActivity(Intent(this, NexusConnectionsActivity::class.java))
            return
        }
        val intent = Intent(this, NexusVpnService::class.java)
            .setAction(NexusVpnService.ACTION_START)
            .putExtra(NexusVpnService.EXTRA_PROFILE_ID, profileId)
        ContextCompat.startForegroundService(this, intent)
        render()
    }

    private fun updateNexusSelectedServer() {
        val selectedId = NexusProfilesStore.selectedId(this)
        val profile = selectedId?.let { NexusProfilesStore.get(this, it) }
        val name = findViewById<TextView>(R.id.nexusSelectedServerName)
        val detail = findViewById<TextView>(R.id.nexusSelectedServerDetail)
        val providerName = findViewById<TextView>(R.id.nexusProviderName)
        val providerDetail = findViewById<TextView>(R.id.nexusProviderDetail)
        if (profile == null) {
            name.text = getString(R.string.nexus_select_server)
            detail.text = getString(R.string.nexus_add_server_hint)
            providerName.text = "Подписка не добавлена"
            val total = NexusProfilesStore.list(this).size
            providerDetail.text = if (total == 0) {
                "Добавь HTTPS-подписку или импортируй ссылку сервера"
            } else {
                "Сохранено отдельных серверов: $total"
            }
        } else {
            name.text = profile.name
            detail.text = profile.protocol.uppercase() + " · " + profile.server + ":" + profile.port
            val allProfiles = NexusProfilesStore.list(this)
            val providerProfiles = allProfiles.filter { it.subscriptionUrl == profile.subscriptionUrl }
            providerName.text = if (profile.subscriptionUrl.isBlank()) {
                "Отдельные серверы"
            } else {
                android.net.Uri.parse(profile.subscriptionUrl).host ?: "Подписка"
            }
            providerDetail.text = if (profile.subscriptionUrl.isBlank()) {
                "Профиль добавлен вручную · всего серверов: ${allProfiles.size}"
            } else {
                "В подписке узлов: ${providerProfiles.size} · управление и обновление во вкладке «Серверы»"
            }
        }
    }

    private fun updateNexusStats() {
        if (!NexusVpnService.isRunning) {
            nexusStatsText.text = getString(R.string.nexus_stats_off)
            lastNexusRxBytes = -1L
            lastNexusTxBytes = -1L
            lastNexusStatsAtMs = 0L
            return
        }
        val now = System.currentTimeMillis()
        val routingPrefs = getSharedPreferences("nexus_routing", MODE_PRIVATE)
        val routingMode = routingPrefs.getString("mode", "INCLUDE") ?: "INCLUDE"
        val selectedPackages = routingPrefs.getStringSet("included_packages", emptySet()).orEmpty() + packageName
        val routedUids = if (routingMode == "INCLUDE") {
            selectedPackages.mapNotNull { app ->
                runCatching { packageManager.getApplicationInfo(app, 0).uid }.getOrNull()
            }.distinct()
        } else emptyList()
        val rx = if (routingMode == "INCLUDE") {
            routedUids.sumOf { android.net.TrafficStats.getUidRxBytes(it).coerceAtLeast(0L) }
        } else android.net.TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val tx = if (routingMode == "INCLUDE") {
            routedUids.sumOf { android.net.TrafficStats.getUidTxBytes(it).coerceAtLeast(0L) }
        } else android.net.TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
        val elapsed = if (lastNexusStatsAtMs > 0L) (now - lastNexusStatsAtMs).coerceAtLeast(1L) else 1000L
        val downRate = if (lastNexusRxBytes >= 0L) ((rx - lastNexusRxBytes).coerceAtLeast(0L) * 1000L / elapsed) else 0L
        val upRate = if (lastNexusTxBytes >= 0L) ((tx - lastNexusTxBytes).coerceAtLeast(0L) * 1000L / elapsed) else 0L
        lastNexusRxBytes = rx
        lastNexusTxBytes = tx
        lastNexusStatsAtMs = now
        val uptime = if (NexusVpnService.connectedAtMs > 0L) {
            formatUptime(now - NexusVpnService.connectedAtMs)
        } else {
            "—"
        }
        nexusStatsText.text = "↓ " + formatNexusRate(downRate) + "    ↑ " + formatNexusRate(upRate) + "    · " + uptime
    }

    private fun formatNexusRate(bytesPerSecond: Long): String = when {
        bytesPerSecond >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB/s", bytesPerSecond / 1048576.0)
        bytesPerSecond >= 1024L -> String.format(java.util.Locale.US, "%.0f KB/s", bytesPerSecond / 1024.0)
        else -> bytesPerSecond.toString() + " B/s"
    }

    private fun updatePrivateDnsBanner() {""",
    )
    replace_once(
        activity,
        """        super.onResume()
        onServiceState(DpiVpnService.currentState)""",
        """        super.onResume()
        updateNexusSelectedServer()
        onServiceState(DpiVpnService.currentState)""",
    )
    replace_once(
        activity,
        """            render()
            updateSubtitle()
            handler.postDelayed(this, 1000L)""",
        """            render()
            updateSubtitle()
            updateNexusStats()
            handler.postDelayed(this, 1000L)""",
    )

    replace_kotlin_function(
        activity,
        "currentUiState",
        """    private fun currentUiState(): VpnState = when {
        NexusVpnService.isRunning -> VpnState.ON
        NexusVpnService.isStarting -> VpnState.STARTING
        WireGuardManager.state == WireGuardState.ON -> VpnState.ON
        WireGuardManager.state == WireGuardState.CONNECTING ||
            WireGuardManager.state == WireGuardState.DISCONNECTING -> VpnState.STARTING
        else -> displayState(DpiVpnService.currentState, pendingStart)
    }""",
    )
    replace_kotlin_function(
        activity,
        "onToggleClick",
        """    private fun onToggleClick() {
        if (NexusVpnService.isRunning || NexusVpnService.isStarting) {
            NexusVpnService.stop(this)
            render()
            return
        }
        when (WireGuardManager.state) {
            WireGuardState.ON, WireGuardState.CONNECTING -> {
                WireGuardManager.disconnect { _, _ -> runOnUiThread { render() } }
                render()
                return
            }
            WireGuardState.DISCONNECTING -> return
            WireGuardState.OFF -> Unit
        }
        if (DpiVpnService.currentState != VpnState.OFF) {
            startService(Intent(this, DpiVpnService::class.java).setAction(DpiVpnService.ACTION_STOP))
            render()
            return
        }
        val selectedId = NexusProfilesStore.selectedId(this)
        if (selectedId.isNullOrBlank() || NexusProfilesStore.get(this, selectedId) == null) {
            startActivity(Intent(this, NexusConnectionsActivity::class.java))
            return
        }
        val consent = VpnService.prepare(this)
        if (consent != null) {
            nexusVpnConsentLauncher.launch(consent)
        } else {
            startSelectedNexus()
        }
    }""",
    )
    replace_once(
        activity,
        """                statusText.text = if (WireGuardManager.state == WireGuardState.ON) {
                    getString(R.string.wireguard_connected)
                } else {
                    getString(R.string.status_on)
                }""",
        """                statusText.text = when {
                    NexusVpnService.isRunning -> getString(R.string.nexus_connected)
                    WireGuardManager.state == WireGuardState.ON -> getString(R.string.wireguard_connected)
                    else -> getString(R.string.status_on)
                }""",
    )
    replace_kotlin_function(
        activity,
        "updateSubtitle",
        """    private fun updateSubtitle() {
        val state = currentUiState()
        val offline = state == VpnState.ON &&
            DpiVpnService.isOffline &&
            !NexusVpnService.isRunning &&
            WireGuardManager.state != WireGuardState.ON
        statusSubtitle.setTextColor(
            ContextCompat.getColor(this, if (offline) R.color.warning_text else R.color.text_secondary)
        )
        statusSubtitle.text = when (state) {
            VpnState.ON -> when {
                NexusVpnService.isRunning -> getString(R.string.nexus_connected_detail)
                WireGuardManager.state == WireGuardState.ON -> getString(R.string.wireguard_connected_detail)
                offline -> getString(R.string.subtitle_offline)
                else -> {
                    val since = DpiVpnService.startedAtMs
                    val elapsed = if (since > 0) System.currentTimeMillis() - since else 0L
                    val fmt = if (DpiVpnService.fakeState.isCompatibilityMode) {
                        R.string.subtitle_on_compat_format
                    } else {
                        R.string.subtitle_on_format
                    }
                    getString(fmt, formatUptime(elapsed))
                }
            }
            VpnState.STARTING -> getString(R.string.subtitle_starting)
            VpnState.OFF -> getString(R.string.subtitle_off)
        }
    }""",
    )

    settings_activity = app / "src/main/java/io/github/srxnvseid/goodbyedpi/SettingsActivity.kt"
    replace_once(
        settings_activity,
        """        toolbar.setNavigationOnClickListener { finish() }""",
        """        toolbar.setNavigationOnClickListener { finish() }
        findViewById<android.view.View>(R.id.nexusNavHome).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
        findViewById<android.view.View>(R.id.nexusNavServers).setOnClickListener {
            startActivity(Intent(this, NexusConnectionsActivity::class.java))
            finish()
        }
        findViewById<android.view.View>(R.id.nexusNavSettings).setOnClickListener { }""",
    )
    replace_once(
        settings_activity,
        """            val ctx = requireContext()""",
        """            val ctx = requireContext()
            findPreference<Preference>("nexus_servers")?.setOnPreferenceClickListener {
                startActivity(Intent(ctx, NexusConnectionsActivity::class.java))
                true
            }
            findPreference<Preference>("nexus_app_routing")?.setOnPreferenceClickListener {
                startActivity(Intent(ctx, AppRoutingActivity::class.java))
                true
            }
            findPreference<Preference>("nexus_wireguard")?.setOnPreferenceClickListener {
                startActivity(Intent(ctx, WireGuardActivity::class.java))
                true
            }""",
    )

    default_strings = {
        "nexus_servers_open": "Servers and subscriptions",
        "nexus_settings_category": "VPN and subscriptions",
        "nexus_app_routing_title": "Per-app proxy",
        "nexus_app_routing_summary": "Route all traffic by default or include/bypass selected apps",
        "nexus_servers_summary": "Providers, server list, favorites and subscription refresh",
        "nexus_wireguard_title": "Import WireGuard profile",
        "nexus_wireguard_summary": "Add an existing .conf server profile",
        "nexus_select_server": "Choose a server",
        "nexus_add_server_hint": "Add a subscription or server node",
        "nexus_stats_off": "↓ —     ↑ —     • VPN disconnected",
        "nexus_connected": "VPN connected",
        "nexus_connected_detail": "sing-box · selected apps only",
        "nexus_connect": "Connect",
        "nexus_disconnect": "Disconnect",
        "nexus_add_subscription": "Add subscription or server",
        "nexus_refresh": "Refresh subscriptions",
        "nexus_no_servers": "No servers added yet",
        "nexus_nav_home": "Home",
        "nexus_nav_servers": "Servers",
        "nexus_nav_settings": "Settings",
    }
    russian_strings = {
        "nexus_servers_open": "Серверы и подписки",
        "nexus_settings_category": "VPN и подписки",
        "nexus_app_routing_title": "Прокси по приложениям",
        "nexus_app_routing_summary": "По умолчанию VPN работает только для KJ6 NEXUS; остальные приложения можно добавить или исключить",
        "nexus_servers_summary": "Провайдеры, список серверов, избранное и обновление подписок",
        "nexus_wireguard_title": "Импорт профиля WireGuard",
        "nexus_wireguard_summary": "Добавить существующую конфигурацию .conf",
        "nexus_select_server": "Выбрать сервер",
        "nexus_add_server_hint": "Добавь подписку или отдельный сервер",
        "nexus_stats_off": "↓ —     ↑ —     • VPN не подключён",
        "nexus_connected": "VPN подключён",
        "nexus_connected_detail": "sing-box · только выбранные приложения",
        "nexus_connect": "Подключить",
        "nexus_disconnect": "Отключить",
        "nexus_add_subscription": "Добавить подписку или сервер",
        "nexus_refresh": "Обновить подписки",
        "nexus_no_servers": "Серверы ещё не добавлены",
        "nexus_nav_home": "Главная",
        "nexus_nav_servers": "Серверы",
        "nexus_nav_settings": "Настройки",
    }
    resources = app / "src/main/res"
    merge_strings(resources / "values/strings.xml", default_strings)
    merge_strings(resources / "values-ru/strings.xml", russian_strings)

    print("KJ6 NEXUS sing-box dashboard, server list and settings navigation applied.")
    print("Default policy: KJ6 NEXUS and explicitly selected apps only.")
    print("Existing application ID and signing setup remain unchanged.")


if __name__ == "__main__":
    main()
