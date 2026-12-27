#!/usr/bin/env python3
"""Apply KJ6 NEXUS branding, app-only routing UI, and WireGuard app allow-list."""
from __future__ import annotations

import argparse
import xml.etree.ElementTree as ET
from pathlib import Path


def replace_once(path: Path, old: str, new: str) -> None:
    content = path.read_text(encoding="utf-8")
    count = content.count(old)
    if count != 1:
        raise SystemExit(f"{path}: expected one occurrence, found {count}: {old[:100]!r}")
    path.write_text(content.replace(old, new, 1), encoding="utf-8")


def merge_strings(path: Path, values: dict[str, str]) -> None:
    tree = ET.parse(path)
    root = tree.getroot()
    for name, value in values.items():
        node = root.find(f"string[@name='{name}']")
        if node is None:
            node = ET.SubElement(root, "string", {"name": name})
        node.text = value
        if name in {"app_name", "handle", "footer_format"}:
            node.set("translatable", "false")
    ET.indent(tree, space="    ")
    tree.write(path, encoding="utf-8", xml_declaration=True)


def set_colors(path: Path) -> None:
    palette = {
        "surface_base": "#07130D",
        "surface_1": "#0D1E14",
        "surface_2": "#14291B",
        "border_subtle": "#1C3827",
        "border_active": "#315B3C",
        "text_primary": "#F1F7EF",
        "text_secondary": "#B1C1B4",
        "text_muted": "#819587",
        "accent": "#B7F56B",
        "accent_surface": "#172B19",
        "accent_border": "#547E35",
        "accent_on": "#10200F",
        "warning": "#FBBF24",
        "warning_surface": "#2A2412",
        "warning_border": "#67511F",
        "warning_text": "#FDE68A",
        "danger": "#F87171",
        "danger_surface": "#2A1418",
        "ripple_light": "#26FFFFFF",
    }
    tree = ET.parse(path)
    root = tree.getroot()
    for name, value in palette.items():
        node = root.find(f"color[@name='{name}']")
        if node is None:
            node = ET.SubElement(root, "color", {"name": name})
        node.text = value
    ET.indent(tree, space="    ")
    tree.write(path, encoding="utf-8", xml_declaration=True)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, required=True)
    source = parser.parse_args().source.resolve()

    manifest = source / "app/src/main/AndroidManifest.xml"
    replace_once(
        manifest,
        """        <activity
            android:name=".WireGuardActivity"
            android:exported="false" />""",
        """        <activity
            android:name=".WireGuardActivity"
            android:exported="false" />

        <activity
            android:name=".AppRoutingActivity"
            android:exported="false" />""",
    )

    layout = source / "app/src/main/res/layout/activity_main.xml"
    replace_once(
        layout,
        """                android:text="@string/wireguard_open" />""",
        """                android:text="@string/wireguard_open"
                android:visibility="gone" />

            <com.google.android.material.button.MaterialButton
                android:id="@+id/appRoutingButton"
                style="@style/Button.Text"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:layout_marginTop="4dp"
                android:text="@string/app_routing_open"
                android:visibility="gone" />""",
    )
    # Keep language controls in the layout for the existing activity, but use
    # a cleaner client-style home screen without the old language picker.
    content = layout.read_text(encoding="utf-8")
    content = content.replace(
        'android:id="@+id/languageBar"\n        android:layout_width="wrap_content"',
        'android:id="@+id/languageBar"\n        android:visibility="gone"\n        android:layout_width="wrap_content"',
        1,
    )
    layout.write_text(content, encoding="utf-8")

    activity = source / "app/src/main/java/io/github/srxnvseid/goodbyedpi/MainActivity.kt"
    replace_once(
        activity,
        """        findViewById<View>(R.id.wireguardButton).setOnClickListener {
            startActivity(Intent(this, WireGuardActivity::class.java))
        }""",
        """        findViewById<View>(R.id.wireguardButton).setOnClickListener {
            startActivity(Intent(this, WireGuardActivity::class.java))
        }
        findViewById<View>(R.id.appRoutingButton).setOnClickListener {
            startActivity(Intent(this, AppRoutingActivity::class.java))
        }""",
    )

    manager = source / "app/src/main/java/io/github/srxnvseid/goodbyedpi/WireGuardManager.kt"
    replace_once(
        manager,
        """    private fun loadConfig(context: Context): Config {
        val file = configFile(context)
        check(file.isFile && file.length() in 1L..MAX_CONFIG_BYTES.toLong()) {
            "Сначала импортируй конфигурацию WireGuard (.conf)."
        }

        val prefs = context.getSharedPreferences("nexus_routing", Context.MODE_PRIVATE)
        val mode = prefs.getString("mode", "ALL") ?: "ALL"
        val selected = prefs.getStringSet("included_packages", emptySet()).orEmpty()
            .filterTo(mutableSetOf()) { app ->
                runCatching { context.packageManager.getApplicationInfo(app, 0) }.isSuccess
            }
        val rule = when (mode) {
            "INCLUDE" -> "IncludedApplications = ${(selected + context.packageName).sorted().joinToString(", ")}"
            "EXCLUDE" -> selected.minus(context.packageName).takeIf { it.isNotEmpty() }
                ?.let { "ExcludedApplications = ${it.sorted().joinToString(", ")}" }
            else -> null
        }

        val source = file.readBytes().toString(Charsets.UTF_8)
        val clean = source.lineSequence().filterNot { line ->
            val key = line.substringBefore("#").substringBefore("=").trim()
            key.equals("IncludedApplications", ignoreCase = true) ||
                key.equals("ExcludedApplications", ignoreCase = true)
        }.joinToString("\\n")
        if (rule == null) return validateConfig(clean.toByteArray(Charsets.UTF_8))

        val interfaceHeader = Regex("(?m)^[ \\t]*\\\\[Interface][ \\t]*$").find(clean)
            ?: throw IllegalArgumentException("В конфигурации отсутствует секция [Interface].")
        val insertAt = interfaceHeader.range.last + 1
        val routed = clean.substring(0, insertAt) + "\\n" + rule + clean.substring(insertAt)
        return validateConfig(routed.toByteArray(Charsets.UTF_8))
    }""",
        """    private fun loadConfig(context: Context): Config {
        val file = configFile(context)
        check(file.isFile && file.length() in 1L..MAX_CONFIG_BYTES.toLong()) {
            "Сначала импортируй конфигурацию WireGuard (.conf)."
        }

        // Default route policy: only KJ6 NEXUS itself is included. The user can
        // explicitly add apps in AppRoutingActivity. Every other app stays
        // outside the Android VPN interface and uses its normal connection.
        val selected = context.getSharedPreferences("nexus_routing", Context.MODE_PRIVATE)
            .getStringSet("included_packages", emptySet())
            .orEmpty()
            .toMutableSet()
        val installedPackages = selected.filterTo(mutableSetOf()) { packageName ->
            try {
                context.packageManager.getApplicationInfo(packageName, 0)
                true
            } catch (_: Exception) {
                false
            }
        }
        selected.clear()
        selected.addAll(installedPackages)
        selected.add(context.packageName)

        val source = file.readBytes().toString(Charsets.UTF_8)
        val withoutOldAppRules = source.lineSequence().filterNot { line ->
            val key = line.substringBefore("#").substringBefore("=").trim()
            key.equals("IncludedApplications", ignoreCase = true) ||
                key.equals("ExcludedApplications", ignoreCase = true)
        }.joinToString("\\n")

        val interfaceHeader = Regex("(?m)^[ \\t]*\\\\[Interface][ \\t]*$").find(withoutOldAppRules)
            ?: throw IllegalArgumentException("В конфигурации отсутствует секция [Interface].")
        val insertAt = interfaceHeader.range.last + 1
        val appRule = "\\nIncludedApplications = ${selected.sorted().joinToString(", ")}\\n"
        val routedConfig = withoutOldAppRules.substring(0, insertAt) + appRule +
            withoutOldAppRules.substring(insertAt).trimStart('\\n')
        return validateConfig(routedConfig.toByteArray(Charsets.UTF_8))
    }""",
    )

    values = {
        "app_name": "KJ6 NEXUS",
        "footer_format": "KJ6 NEXUS · v%1$s",
        "pref_developer": "KJ6 NEXUS",
        "pref_linkedin": "Сайт проекта",
        "link_linkedin_label": "KJ6 NEXUS",
        "link_repo_label": "Исходный код KJ6 NEXUS",
        "share_text": "KJ6 NEXUS — VPN-клиент и защита соединения для Android. %1$s",
        "wireguard_open": "Добавить сервер WireGuard",
        "wireguard_title": "Сервер WireGuard",
        "wireguard_help": "Импортируй файл .conf своего сервера. По умолчанию весь трафик устройства идёт через VPN. Можно включить или исключить отдельные приложения.",
        "app_routing_open": "Приложения через VPN",
        "app_routing_title": "Маршрутизация приложений",
        "app_routing_description": "По умолчанию весь трафик устройства идёт через VPN. Можно выбрать приложения для включения в туннель или обхода VPN.",
        "app_routing_always_included": "KJ6 NEXUS — всегда включён",
        "app_routing_empty": "Выбери режим маршрутизации и отметь приложения, если нужно ограничить туннель.",
        "app_routing_done": "Готово",
        "app_routing_count": "Выбрано приложений: %1$d",
        "app_routing_search": "Список приложений",
        "wireguard_import": "Импортировать .conf",
        "wireguard_connect": "Подключить",
        "wireguard_disconnect": "Отключить",
    }
    russian = dict(values)
    merge_strings(source / "app/src/main/res/values/strings.xml", values)
    merge_strings(source / "app/src/main/res/values-ru/strings.xml", russian)
    set_colors(source / "app/src/main/res/values/colors.xml")

    print("KJ6 NEXUS branding applied.")
    print("WireGuard defaults to full-device routing; per-app include/exclude modes are configurable.")
    print("Existing application ID and signing identity are unchanged.")


if __name__ == "__main__":
    main()
