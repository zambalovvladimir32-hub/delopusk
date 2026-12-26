#!/usr/bin/env python3
"""Apply KJ6 branding without replacing upstream Android resources."""
from __future__ import annotations

import argparse
import shutil
import xml.etree.ElementTree as ET
from pathlib import Path

REPLACEMENTS = [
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
     'import io.github.srxnvseid.goodbyedpi.update.ReleaseFeed',
     'import io.github.srxnvseid.goodbyedpi.update.GitHubReleasesClient\\nimport io.github.srxnvseid.goodbyedpi.update.ReleaseFeed'),
    ("app/src/test/java/io/github/srxnvseid/goodbyedpi/ReleaseSelectionTest.kt",
     '"https://github.com/srxnvseid/goodbyedpi-android/releases/download/v0.4.0/GoodbyeDPI-v0.4.0-arm64-v8a.apk"',
     '"${GitHubReleasesClient.RELEASES_PAGE}/download/v0.4.0/GoodbyeDPI-v0.4.0-arm64-v8a.apk"'),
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
    "share_text": "KJ6 Native DPI — локальный обход DPI на Android без ROOT и удалённого VPN-сервера. %1$s",
}

RUSSIAN_STRINGS = {
    "share_text": "KJ6 Native DPI — локальный обход DPI на Android без ROOT и удалённого VPN-сервера. %1$s",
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

    print("KJ6 branding applied; package ID is ru.kj6.nativedpi.")
    print("All upstream string resources were preserved.")
    print("Release feed: zambalovvladimir32-hub/delopusk")

if __name__ == "__main__":
    main()
