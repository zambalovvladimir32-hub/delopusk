#!/usr/bin/env python3
"""Apply KJ6 branding without replacing upstream Android resources."""
from __future__ import annotations

import argparse
import base64
import re
import shutil
import xml.etree.ElementTree as ET
from pathlib import Path

REPLACEMENTS = [
    ("app/build.gradle.kts",
     "    implementation(libs.androidx.preference.ktx)",
     "    implementation(libs.androidx.preference.ktx)\n    implementation(\"com.wireguard.android:tunnel:1.0.20260102\")"),
    ("app/src/main/AndroidManifest.xml",
     """        <activity
            android:name=".SettingsActivity"
            android:exported="false" />""",
     """        <activity
            android:name=".SettingsActivity"
            android:exported="false" />

        <activity
            android:name=".WireGuardActivity"
            android:exported="false" />"""),
    ("app/src/main/res/layout/activity_main.xml",
     """            <!-- Quiet shortcuts -->""",
     """            <com.google.android.material.button.MaterialButton
                android:id="@+id/wireguardButton"
                style="@style/Button.Primary"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:layout_marginTop="8dp"
                android:text="@string/wireguard_open" />

            <!-- Quiet shortcuts -->"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt",
     """    private val stateListener: (VpnState) -> Unit = { state ->
        runOnUiThread { onServiceState(state) }
    }""",
     """    private val stateListener: (VpnState) -> Unit = { state ->
        runOnUiThread { onServiceState(state) }
    }

    private val wireGuardStateListener: (WireGuardState) -> Unit = {
        runOnUiThread { render() }
    }"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt",
     """        findViewById<View>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }""",
     """        findViewById<View>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.wireguardButton).setOnClickListener {
            startActivity(Intent(this, WireGuardActivity::class.java))
        }"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt",
     """        DpiVpnService.addStateChangeListener(stateListener)
        UpdatePrefs(this).registerListener(updateListener)""",
     """        DpiVpnService.addStateChangeListener(stateListener)
        WireGuardManager.addStateListener(wireGuardStateListener)
        UpdatePrefs(this).registerListener(updateListener)"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt",
     """        DpiVpnService.removeStateChangeListener(stateListener)
        UpdatePrefs(this).unregisterListener(updateListener)""",
     """        DpiVpnService.removeStateChangeListener(stateListener)
        WireGuardManager.removeStateListener(wireGuardStateListener)
        UpdatePrefs(this).unregisterListener(updateListener)"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt",
     """    private fun onToggleClick() {
        val state = displayState(DpiVpnService.currentState, pendingStart)""",
     """    private fun currentUiState(): VpnState = when (WireGuardManager.state) {
        WireGuardState.ON -> VpnState.ON
        WireGuardState.CONNECTING, WireGuardState.DISCONNECTING -> VpnState.STARTING
        WireGuardState.OFF -> displayState(DpiVpnService.currentState, pendingStart)
    }

    private fun onToggleClick() {
        when (WireGuardManager.state) {
            WireGuardState.ON -> {
                clearPending(renderNow = false)
                WireGuardManager.disconnect { _, _ -> runOnUiThread { render() } }
                return
            }
            WireGuardState.CONNECTING, WireGuardState.DISCONNECTING -> return
            WireGuardState.OFF -> Unit
        }
        val state = currentUiState()"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt",
     """    private fun render(animate: Boolean = true) {
        val state = displayState(DpiVpnService.currentState, pendingStart)""",
     """    private fun render(animate: Boolean = true) {
        val state = currentUiState()"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt",
     """                statusText.text = getString(R.string.status_on)""",
     """                statusText.text = if (WireGuardManager.state == WireGuardState.ON) {
                    getString(R.string.wireguard_connected)
                } else {
                    getString(R.string.status_on)
                }"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt",
     """        val state = displayState(DpiVpnService.currentState, pendingStart)
        val offline = state == VpnState.ON && DpiVpnService.isOffline""",
     """        val state = currentUiState()
        val offline = state == VpnState.ON &&
            WireGuardManager.state != WireGuardState.ON && DpiVpnService.isOffline"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt",
     """            VpnState.ON -> if (offline) getString(R.string.subtitle_offline) else {""",
     """            VpnState.ON -> if (WireGuardManager.state == WireGuardState.ON) {
                getString(R.string.wireguard_connected_detail)
            } else if (offline) getString(R.string.subtitle_offline) else {"""),
    ("app/src/test/java/io/github/srxnvseid/goodbyedpi/ProtectionTest.kt",
     """    @Test
    fun auto_reuses_what_it_remembers_until_it_gets_worse_or_old() {
        val known = AutoResult("alternative", 6, now - 1000)
        val tried = mutableListOf<String>()
        assertEquals(known, search(known, mapOf("alternative" to 6), tried))
        assertEquals(listOf("alternative"), tried)
        assertEquals(
            "standard",
            search(known, mapOf("alternative" to 3, "standard" to 7, "classic" to 0, "fast" to 0))?.mode
        )
        val old = AutoResult("alternative", 6, 0L)
        assertEquals("fast", search(old, mapOf("alternative" to 6, "standard" to 6, "classic" to 0, "fast" to total))?.mode)
    }""",
     """    @Test
    fun auto_rechecks_partial_memory_and_reuses_only_a_perfect_recent_profile() {
        val partial = AutoResult("alternative", 6, now - 1000)
        val tried = mutableListOf<String>()
        assertEquals(
            "standard",
            search(partial, mapOf("alternative" to 6, "fast" to 5, "standard" to 7, "classic" to 0), tried)?.mode
        )
        assertEquals(listOf("alternative", "fast", "standard", "classic"), tried)

        val perfect = AutoResult("alternative", total, now - 1000)
        tried.clear()
        assertEquals(perfect, search(perfect, mapOf("alternative" to total), tried))
        assertEquals(listOf("alternative"), tried)

        val old = AutoResult("alternative", total, 0L)
        assertEquals("fast", search(old, mapOf("alternative" to total, "standard" to total, "classic" to 0, "fast" to total))?.mode)
    }"""),
    # Keep tunnel buffers at supported defaults; task stack must cover the TCP buffer.
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/AutoMode.kt",
     """        if (remembered != null && firstScore > 0 && firstScore >= remembered.score &&
            nowMs - remembered.atMs in 0 until SEARCH_AGAIN_MS
        )""",
     """        if (remembered != null && firstScore >= total &&
            nowMs - remembered.atMs in 0 until SEARCH_AGAIN_MS
        )"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/DpiVpnService.kt",
     '    appendLine("  udp: \'udp\'")',
     '    appendLine("  udp: \'udp\'")\n    appendLine("misc:")\n    appendLine("  task-stack-size: 86016")\n    appendLine("  tcp-buffer-size: 65536")\n    appendLine("  udp-recv-buffer-size: 524288")\n    appendLine("  udp-copy-buffer-nums: 10")'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/DpiVpnService.kt",
     '            Log.i(TAG, "engineRun exited with $rc")',
     '            Log.i(TAG, "engineRun exited with $rc")\n            DiagLog.add("DPI engine exited with code $rc; running=${running.get()}, stopping=${stopping.get()}")'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/DpiVpnService.kt",
     '                Log.i(TAG, "tunnelRun exited with $rc")',
     '                Log.i(TAG, "tunnelRun exited with $rc")\n                DiagLog.add("TUN-to-SOCKS bridge exited with code $rc; running=${running.get()}, stopping=${stopping.get()}")'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/DpiVpnService.kt",
     """        tThread.start()

        offlineValue.set(network == null)""",
     """        tThread.start()
        // Do not leave Android routing traffic into a TUN bridge that exited
        // during initialization. Keep the VPN off if its worker did not survive.
        try {
            tThread.join(TUNNEL_STARTUP_GRACE_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            DiagLog.add("TUN-to-SOCKS startup check interrupted")
            return false
        }
        if (!tThread.isAlive || stopping.get()) {
            DiagLog.add("TUN-to-SOCKS bridge exited during startup")
            Log.e(TAG, "TUN-to-SOCKS bridge exited before startup completed")
            return false
        }
        DiagLog.add("TUN-to-SOCKS bridge passed startup check")

        offlineValue.set(network == null)"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/DpiVpnService.kt",
     '        private const val START_ATTEMPTS = 3',
     '        private const val START_ATTEMPTS = 3\n        private const val TUNNEL_STARTUP_GRACE_MS = 500L'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/DpiVpnService.kt",
     '        if (!eThread.isAlive) onNativeThreadExited()',
     '        if (!eThread.isAlive || !tThread.isAlive) onNativeThreadExited()'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/Diagnostics.kt",
     '            .map { "${fmt.format(Date(it.timestamp))} reason ${it.reason}, status ${it.status}" }',
     """            .map {
                val reason = if (it.reason == 10) "user-requested stop (10)" else it.reason.toString()
                fmt.format(Date(it.timestamp)) + " reason " + reason + ", status " + it.status
            }"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/AutoMode.kt",
     '"www.youtube.com", "discord.com", "www.instagram.com", "x.com", "www.facebook.com",\n        "www.tiktok.com", "www.google.com", "www.wikipedia.org"',
     '"www.youtube.com", "youtubei.googleapis.com", "i.ytimg.com", "googlevideo.com", "youtube.googleapis.com",\n        "yt3.ggpht.com", "discord.com", "www.instagram.com", "www.tiktok.com", "www.google.com"'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/AutoMode.kt",
     '"cell:" + context.getSystemService(TelephonyManager::class.java)?.networkOperator.orEmpty()',
     '"cell:v3:" + context.getSystemService(TelephonyManager::class.java)?.networkOperator.orEmpty()'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/AutoMode.kt",
     '"lan:" + shortHash("$gateway|$dns|${lp.domains}")',
     '"lan:v3:" + shortHash("$gateway|$dns|${lp.domains}")'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/DpiVpnService.kt",
     """        fun score(p: BypassProfile): Int? {
            if (stale()) return null
            val n = inParallel(hosts) { h ->
                (1..2).any { !stale() && NetworkHealth.opens(LaptopConfig.SOCKS_PORT, h, sites[h].orEmpty(), trial = p) }
            }.count { it }
            if (stale()) return null
            DiagLog.add("test ${p.mode}${if (p.fakeOn) "" else " without decoy"}: $n of ${hosts.size} sites")
            return n
        }""",
     """        fun score(p: BypassProfile): Int? {
            if (stale()) return null
            val results = inParallel(hosts) { h ->
                h to (1..2).any { !stale() && NetworkHealth.opens(LaptopConfig.SOCKS_PORT, h, sites[h].orEmpty(), trial = p) }
            }
            if (stale()) return null
            val n = results.count { it.second }
            val failed = results.filterNot { it.second }.joinToString(", ") { it.first }.ifEmpty { "none" }
            DiagLog.add("test ${p.mode}${if (p.fakeOn) "" else " without decoy"}: $n of ${hosts.size} sites; not passed: $failed")
            return n
        }"""),
    ("app/build.gradle.kts",
     'applicationId = "io.github.srxnvseid.goodbyedpi"',
     'applicationId = "ru.kj6.nativedpi"'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/update/GitHubReleasesClient.kt",
     'const val OWNER = "srxnvseid"',
     'const val OWNER = "zambalovvladimir32-hub"'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/update/GitHubReleasesClient.kt",
     'const val REPO = "goodbyedpi-android"',
     'const val REPO = "delopusk"'),
    ("app/src/test/java/io/github/srxnvseid/goodbyedpi/ReleaseSelectionTest.kt",
     '"https://github.com/srxnvseid/goodbyedpi-android/releases/download/v0.4.0/GoodbyeDPI-v0.4.0-arm64-v8a.apk"',
     '"${io.github.srxnvseid.goodbyedpi.update.GitHubReleasesClient.RELEASES_PAGE}/download/v0.4.0/GoodbyeDPI-v0.4.0-arm64-v8a.apk"'),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/DpiVpnService.kt",
     """            ServiceAction.STOP -> {
                stopping.set(true)""",
     """            ServiceAction.STOP -> {
                DiagLog.add("VPN service received explicit stop action")
                stopping.set(true)"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/DpiVpnService.kt",
     """    override fun onRevoke() {
        stopping.set(true)""",
     """    override fun onRevoke() {
        DiagLog.add("Android revoked the local VPN interface")
        stopping.set(true)"""),
    ("app/src/main/java/io/github/srxnvseid/goodbyedpi/DpiVpnService.kt",
     """    override fun onDestroy() {
        stopping.set(true)""",
     """    override fun onDestroy() {
        DiagLog.add("VPN service onDestroy")
        stopping.set(true)"""),
]

DEFAULT_STRINGS = {
    "app_name": "KJ6 Native DPI",
    "handle": "@zambalovvladimir32-hub",
    "footer_format": "KJ6 Native DPI v%1$s",
    "pref_developer": "Проект",
    "pref_linkedin": "Страница проекта",
    "link_github_label": "github.com/zambalovladimir32-hub",
    "link_linkedin_label": "KJ6 Native DPI",
    "link_repo_label": "Исходный код KJ6 Native DPI",
    "share_text": "KJ6 Native DPI — локальный обход DPI и WireGuard VPN-клиент для Android. %1$s",
    "wireguard_open": "WireGuard VPN",
    "wireguard_title": "WireGuard VPN",
    "wireguard_help": "Route all internet traffic through your own WireGuard server. Import a full-tunnel .conf file to connect.",
    "wireguard_import": "Import WireGuard configuration",
    "wireguard_connect": "Connect VPN",
    "wireguard_disconnect": "Disconnect VPN",
    "wireguard_connecting": "Connecting…",
    "wireguard_disconnecting": "Disconnecting…",
    "wireguard_connected": "VPN connected",
    "wireguard_disconnected": "VPN disconnected",
    "wireguard_connected_detail": "WireGuard VPN · remote server",
    "wireguard_no_config": "No configuration imported",
    "wireguard_config_format": "Configuration: %1$s",
    "wireguard_imported": "WireGuard configuration imported",
    "wireguard_invalid_config": "Invalid WireGuard configuration file",
    "wireguard_permission_required": "VPN permission is required to connect",
    "wireguard_note": "The configuration contains a private key. It is stored only in the app's private storage and excluded from Android backup.",
}

RUSSIAN_STRINGS = {
    "share_text": "KJ6 Native DPI — локальный обход DPI и WireGuard VPN-клиент для Android. %1$s",
    "wireguard_open": "WireGuard VPN",
    "wireguard_title": "Полноценный WireGuard VPN",
    "wireguard_help": "Весь интернет-трафик пойдёт через твой удалённый VPN-сервер. Импортируй full-tunnel файл .conf для подключения.",
    "wireguard_import": "Импортировать конфигурацию .conf",
    "wireguard_connect": "Подключить VPN",
    "wireguard_disconnect": "Отключить VPN",
    "wireguard_connecting": "Подключение…",
    "wireguard_disconnecting": "Отключение…",
    "wireguard_connected": "VPN подключён",
    "wireguard_disconnected": "VPN отключён",
    "wireguard_connected_detail": "WireGuard VPN · удалённый сервер",
    "wireguard_no_config": "Конфигурация не импортирована",
    "wireguard_config_format": "Конфигурация: %1$s",
    "wireguard_imported": "Конфигурация WireGuard импортирована",
    "wireguard_invalid_config": "Некорректный файл WireGuard",
    "wireguard_permission_required": "Для подключения нужно разрешение Android на VPN",
    "wireguard_note": "В конфигурации находится приватный ключ. Он хранится только в закрытой папке приложения и не попадает в резервную копию Android.",
    "pref_developer": "Проект",
    "pref_linkedin": "Страница проекта",
    "link_linkedin_label": "KJ6 Native DPI",
    "link_repo_label": "Исходный код KJ6 Native DPI",
}

def replace_once(path: Path, old: str, new: str) -> None:
    text = path.read_text(encoding="utf-8")
    count = text.count(old)
    if count != 1:
        raise SystemExit(f"{path}: expected one occurrence of {old!r}, found {count}")
    path.write_text(text.replace(old, new, 1), encoding="utf-8")

def tune_lwip_window(path: Path) -> None:
    """Raise lwIP TCP windows so high-RTT links are not capped by a small BDP."""
    content = path.read_text(encoding="utf-8")
    replacements = {
        "TCP_WND": "#define TCP_WND                         (16 * TCP_MSS)",
        "TCP_RCV_SCALE": "#define TCP_RCV_SCALE                   3",
        "TCP_SND_BUF": "#define TCP_SND_BUF                     (32 * TCP_MSS)",
    }
    for macro, replacement in replacements.items():
        pattern = re.compile(rf"(?m)^#define\s+{macro}\s+.*$")
        content, count = pattern.subn(replacement, content)
        if count != 1:
            raise SystemExit(f"{path}: expected one #define {macro}, found {count}")
    path.write_text(content, encoding="utf-8")


def merge_strings(path: Path, values: dict[str, str]) -> None:
    if not path.is_file():
        raise SystemExit(f"Required Android resource file is missing: {path}")
    tree = ET.parse(path)
    root = tree.getroot()
    for name, value in values.items():
        element = root.find(f"string[@name='{name}']")
        if element is None:
            element = ET.SubElement(root, "string", {"name": name})
        element.text = value
        if name in {"app_name", "handle", "footer_format"}:
            element.set("translatable", "false")
    ET.indent(tree, space="    ")
    tree.write(path, encoding="utf-8", xml_declaration=True)

def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, required=True)
    source = parser.parse_args().source.resolve()
    project = Path(__file__).resolve().parents[1]

    if not (source / "app/build.gradle.kts").is_file():
        raise SystemExit(f"Upstream checkout not found at {source}")

    for relative, old, new in REPLACEMENTS:
        replace_once(source / relative, old, new)

    tune_lwip_window(
        source / "app/src/main/cpp/hev-socks5-tunnel/third-part/lwip/src/ports/include/lwipopts.h"
    )

    # Merge only the handful of branded strings into the upstream resource files.
    # Replacing strings.xml wholesale drops hundreds of app resources and breaks builds.
    res = source / "app/src/main/res"
    merge_strings(res / "values/strings.xml", DEFAULT_STRINGS)
    merge_strings(res / "values-ru/strings.xml", RUSSIAN_STRINGS)

    overlay = project / "overlay"
    for item in overlay.rglob("*"):
        if item.is_dir():
            continue
        relative = item.relative_to(overlay).as_posix()
        if relative.endswith("/values/strings.xml") or relative.endswith("/values-ru/strings.xml"):
            continue
        destination = source / item.relative_to(overlay)
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(item, destination)

    icon_payload = project / "assets/kj6-native-dpi-icon.webp.b64"
    if not icon_payload.is_file():
        raise SystemExit(f"Launcher artwork is missing: {icon_payload}")
    try:
        icon_data = base64.b64decode(icon_payload.read_text(encoding="ascii").strip(), validate=True)
    except Exception as exc:
        raise SystemExit(f"Launcher artwork is not valid base64: {exc}")
    if len(icon_data) < 12 or icon_data[:4] != b"RIFF" or icon_data[8:12] != b"WEBP":
        raise SystemExit("Launcher artwork is not a valid WebP image")
    icon_output = res / "drawable-nodpi/ic_launcher_art.webp"
    icon_output.parent.mkdir(parents=True, exist_ok=True)
    icon_output.write_bytes(icon_data)

    print("KJ6 branding applied; package ID is ru.kj6.nativedpi.")
    print("Supplied KJ6 artwork installed as the launcher icon.")
    print("All upstream string resources were preserved.")
    print("Release feed: zambalovvladimir32-hub/delopusk")

if __name__ == "__main__":
    main()
