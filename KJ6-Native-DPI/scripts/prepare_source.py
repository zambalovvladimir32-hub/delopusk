#!/usr/bin/env python3
"""Apply KJ6 branding and repository settings to a pinned upstream checkout."""
from __future__ import annotations
import argparse
import shutil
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
]

def replace_once(path: Path, old: str, new: str) -> None:
    text = path.read_text(encoding="utf-8")
    count = text.count(old)
    if count != 1:
        raise SystemExit(f"{path}: expected one occurrence of {old!r}, found {count}")
    path.write_text(text.replace(old, new, 1), encoding="utf-8")

def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, required=True)
    source = parser.parse_args().source.resolve()
    project = Path(__file__).resolve().parents[1]
    if not (source / "app/build.gradle.kts").is_file():
        raise SystemExit(f"Upstream checkout not found at {source}")
    for relative, old, new in REPLACEMENTS:
        replace_once(source / relative, old, new)
    overlay = project / "overlay"
    for item in overlay.rglob("*"):
        if item.is_dir():
            continue
        destination = source / item.relative_to(overlay)
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(item, destination)
    print("KJ6 branding applied; package ID is ru.kj6.nativedpi.")
    print("Release feed: zambalovladimir32-hub/delopusk")

if __name__ == "__main__":
    main()
