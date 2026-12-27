#!/usr/bin/env python3
"""Integrate sing-box libbox and KJ6 NEXUS subscription UI into the pinned Android source."""
from __future__ import annotations

import argparse
import xml.etree.ElementTree as ET
from pathlib import Path


def replace_once(path: Path, old: str, new: str) -> None:
    content = path.read_text(encoding="utf-8")
    count = content.count(old)
    if count != 1:
        raise SystemExit(f"{path}: expected one occurrence, got {count}: {old[:120]!r}")
    path.write_text(content.replace(old, new, 1), encoding="utf-8")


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


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, required=True)
    source = parser.parse_args().source.resolve()
    app = source / "app"

    settings = source / "settings.gradle.kts"
    replace_once(
        settings,
        """    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name""",
        """    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

rootProject.name""",
    )

    gradle = app / "build.gradle.kts"
    replace_once(
        gradle,
        '    implementation("com.wireguard.android:tunnel:1.0.20260102")',
        '    implementation("com.wireguard.android:tunnel:1.0.20260102")\n'
        '    implementation("com.github.singbox-libbox:libbox-android:1.14.11")',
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
            android:exported="false" />""",
    )
    replace_once(
        manifest,
        \'\'\'        <service
            android:name=".DpiVpnService"\'\'\',
        \'\'\'        <service
            android:name=".NexusVpnService"
            android:exported="true"
            android:foregroundServiceType="systemExempted"
            android:permission="android.permission.BIND_VPN_SERVICE">
            <intent-filter>
                <action android:name="android.net.VpnService" />
            </intent-filter>
        </service>

        <service
            android:name=".DpiVpnService"\'\'\',
    )
 subscription UI into the pinned Android source."""
from __future__ import annotations

import argparse
import xml.etree.ElementTree as ET
from pathlib import Path


def replace_once(path: Path, old: str, new: str) -> None:
    content = path.read_text(encoding="utf-8")
    count = content.count(old)
    if count != 1:
        raise SystemExit(f"{path}: expected one occurrence, got {count}: {old[:120]!r}")
    path.write_text(content.replace(old, new, 1), encoding="utf-8")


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


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, required=True)
    source = parser.parse_args().source.resolve()
    app = source / "app"

    settings = source / "settings.gradle.kts"
    replace_once(
        settings,
        """    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name""",
        """    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

rootProject.name""",
    )

    gradle = app / "build.gradle.kts"
    replace_once(
        gradle,
        '    implementation("com.wireguard.android:tunnel:1.0.20260102")',
        '    implementation("com.wireguard.android:tunnel:1.0.20260102")\n'
        '    implementation("com.github.singbox-libbox:libbox-android:1.14.11")',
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
            android:exported="false" />""",
    )
    replace_once(
        manifest,
        """        <service
            android:name=".DpiVpnService"""",
        """        <service
            android:name=".NexusVpnService"
            android:exported="true"
            android:foregroundServiceType="systemExempted"
            android:permission="android.permission.BIND_VPN_SERVICE">
            <intent-filter>
                <action android:name="android.net.VpnService" />
            </intent-filter>
        </service>

        <service
            android:name=".DpiVpnService" """,
    )

    layout = app / "src/main/res/layout/activity_main.xml"
    replace_once(
        layout,
        """                android:text="@string/app_routing_open" />""",
        """                android:text="@string/app_routing_open" />

            <com.google.android.material.button.MaterialButton
                android:id="@+id/connectionsButton"
                style="@style/Button.Primary"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:layout_marginTop="6dp"
                android:text="@string/nexus_servers_open" />""",
    )

    activity = app / "src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt"
    replace_once(
        activity,
        """        findViewById<View>(R.id.appRoutingButton).setOnClickListener {
            startActivity(Intent(this, AppRoutingActivity::class.java))
        }""",
        """        findViewById<View>(R.id.appRoutingButton).setOnClickListener {
            startActivity(Intent(this, AppRoutingActivity::class.java))
        }
        findViewById<View>(R.id.connectionsButton).setOnClickListener {
            startActivity(Intent(this, NexusConnectionsActivity::class.java))
        }""",
    )
    replace_once(
        activity,
        """    private fun currentUiState(): VpnState = when (WireGuardManager.state) {
        WireGuardState.ON -> VpnState.ON
        WireGuardState.CONNECTING, WireGuardState.DISCONNECTING -> VpnState.STARTING
        WireGuardState.OFF -> displayState(DpiVpnService.currentState, pendingStart)
    }""",
        """    private fun currentUiState(): VpnState = when {
        NexusVpnService.isRunning -> VpnState.ON
        NexusVpnService.isStarting -> VpnState.STARTING
        WireGuardManager.state == WireGuardState.ON -> VpnState.ON
        WireGuardManager.state == WireGuardState.CONNECTING ||
            WireGuardManager.state == WireGuardState.DISCONNECTING -> VpnState.STARTING
        else -> displayState(DpiVpnService.currentState, pendingStart)
    }""",
    )
    replace_once(
        activity,
        """    private fun onToggleClick() {
        when (WireGuardManager.state) {""",
        """    private fun onToggleClick() {
        if (NexusVpnService.isRunning || NexusVpnService.isStarting) {
            clearPending(renderNow = false)
            NexusVpnService.stop(this)
            render()
            return
        }
        when (WireGuardManager.state) {""",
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
    replace_once(
        activity,
        """            VpnState.ON -> if (WireGuardManager.state == WireGuardState.ON) {
                getString(R.string.wireguard_connected_detail)
            } else if (offline) getString(R.string.subtitle_offline) else {""",
        """            VpnState.ON -> if (NexusVpnService.isRunning) {
                getString(R.string.nexus_connected_detail)
            } else if (WireGuardManager.state == WireGuardState.ON) {
                getString(R.string.wireguard_connected_detail)
            } else if (offline) getString(R.string.subtitle_offline) else {""",
    )

    default_strings = {
        "nexus_servers_open": "Servers and subscriptions",
        "nexus_connected": "VPN connected",
        "nexus_connected_detail": "sing-box · selected applications only",
        "nexus_connect": "Connect",
        "nexus_disconnect": "Disconnect",
        "nexus_add_subscription": "Add subscription or server",
        "nexus_refresh": "Refresh subscriptions",
        "nexus_no_servers": "No servers added yet",
    }
    russian_strings = {
        "nexus_servers_open": "Серверы и подписки",
        "nexus_connected": "VPN подключён",
        "nexus_connected_detail": "sing-box · выбранные приложения",
        "nexus_connect": "Подключить",
        "nexus_disconnect": "Отключить",
        "nexus_add_subscription": "Добавить подписку или сервер",
        "nexus_refresh": "Обновить подписки",
        "nexus_no_servers": "Серверы ещё не добавлены",
    }
    res = app / "src/main/res"
    merge_strings(res / "values/strings.xml", default_strings)
    merge_strings(res / "values-ru/strings.xml", russian_strings)

    print("KJ6 NEXUS sing-box 1.14.11 integration applied.")
    print("Per-app route policy: app plus explicitly selected packages only.")
    print("The existing application ID and signing setup remain unchanged.")


if __name__ == "__main__":
    main()
