#!/usr/bin/env python3
"""Build all E-Ink KitKat utility APKs into ./dist/."""

from __future__ import annotations

import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_ROOT / "scripts"))

from build_apk import build_app  # noqa: E402

APPS = [
    ("inkclock", "com.reoitapp.inkclock", "InkClock.apk"),
    ("inkbt", "com.reoitapp.inkbt", "InkBT.apk"),
    ("appcleaner", "com.reoitapp.appcleaner", "AppCleaner.apk"),
]


def main() -> None:
    dist_dir = REPO_ROOT / "dist"
    built: list[Path] = []
    for folder, pkg, apk_name in APPS:
        out = build_app(REPO_ROOT / "apps" / folder, pkg, dist_dir / apk_name)
        built.append(out)

    print("\nAll APKs built and verified:")
    for p in built:
        print(f"  - {p.relative_to(REPO_ROOT)} ({p.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
