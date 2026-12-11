#!/usr/bin/env python3
import sys
from pathlib import Path

APP_DIR = Path(__file__).resolve().parent
REPO_ROOT = APP_DIR.parent.parent
sys.path.insert(0, str(REPO_ROOT / "scripts"))

from build_apk import build_app  # noqa: E402

if __name__ == "__main__":
    build_app(APP_DIR, "com.reoitapp.appcleaner", REPO_ROOT / "dist" / "AppCleaner.apk")
