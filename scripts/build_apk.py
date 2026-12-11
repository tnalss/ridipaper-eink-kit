#!/usr/bin/env python3
"""Portable Android APK builder targeting Android 4.4.2 (API 19, KitKat)."""

from __future__ import annotations

import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path


def _is_windows() -> bool:
    return os.name == "nt"


def _tool_name(base: str, kind: str = "exe") -> str:
    if not _is_windows():
        return base
    return f"{base}.bat" if kind == "bat" else f"{base}.exe"


def _version_key(name: str) -> tuple[int, ...]:
    nums = [int(x) for x in re.findall(r"\d+", name)]
    return tuple(nums) if nums else (0,)


def find_android_sdk() -> Path:
    candidates: list[str] = []
    for env_key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        val = os.environ.get(env_key)
        if val:
            candidates.append(val)
    if _is_windows():
        local_app = os.environ.get("LOCALAPPDATA")
        if local_app:
            candidates.append(os.path.join(local_app, "Android", "Sdk"))
    else:
        candidates.append(os.path.expanduser("~/Android/Sdk"))
        candidates.append(os.path.expanduser("~/Library/Android/sdk"))
        candidates.append("/usr/lib/android-sdk")

    for cand in candidates:
        p = Path(cand)
        if p.is_dir() and (p / "platforms").is_dir() and (p / "build-tools").is_dir():
            return p

    raise FileNotFoundError(
        "Android SDK를 찾을 수 없습니다. ANDROID_HOME 또는 ANDROID_SDK_ROOT 환경변수를 설정해주세요."
    )


def find_android_jar(sdk_dir: Path) -> Path:
    platforms = sdk_dir / "platforms"
    candidates = sorted(
        [d for d in platforms.iterdir() if d.is_dir() and (d / "android.jar").is_file()],
        key=lambda p: _version_key(p.name),
        reverse=True,
    )
    if not candidates:
        raise FileNotFoundError(f"platforms 아래에 android.jar가 없습니다: {platforms}")
    return candidates[0] / "android.jar"


def find_build_tools(sdk_dir: Path) -> Path:
    bt_root = sdk_dir / "build-tools"
    aapt2_name = _tool_name("aapt2", "exe")
    candidates = sorted(
        [d for d in bt_root.iterdir() if d.is_dir() and (d / aapt2_name).is_file()],
        key=lambda p: _version_key(p.name),
        reverse=True,
    )
    if not candidates:
        raise FileNotFoundError(f"build-tools 아래에 {aapt2_name}가 없습니다: {bt_root}")
    return candidates[0]


def resolve_keystore() -> tuple[Path, str, str, str]:
    ks_env = os.environ.get("RIDI_KEYSTORE")
    ks_path = Path(ks_env) if ks_env else (Path.home() / ".android" / "debug.keystore")
    ks_pass = os.environ.get("RIDI_KS_PASS", "android")
    key_pass = os.environ.get("RIDI_KEY_PASS", ks_pass)
    alias = os.environ.get("RIDI_KS_ALIAS", "androiddebugkey")

    if not ks_path.is_file():
        raise FileNotFoundError(
            f"서명용 keystore를 찾을 수 없습니다: {ks_path}\n"
            "아래 명령으로 debug.keystore를 생성하거나 RIDI_KEYSTORE 환경변수를 지정하세요:\n"
            f'  keytool -genkeypair -v -keystore "{ks_path}" -storepass android '
            '-alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 '
            '-validity 10000 -dname "CN=Android Debug,O=Android,C=US"'
        )
    return ks_path, ks_pass, key_pass, alias


def build_app(
    app_dir: Path,
    package_name: str,
    out_apk: Path,
    min_sdk: int = 19,
    target_sdk: int = 19,
) -> Path:
    sdk_dir = find_android_sdk()
    android_jar = find_android_jar(sdk_dir)
    bt_dir = find_build_tools(sdk_dir)
    ks_path, ks_pass, key_pass, ks_alias = resolve_keystore()

    aapt2 = str(bt_dir / _tool_name("aapt2", "exe"))
    d8_bin = str(bt_dir / _tool_name("d8", "bat"))
    zipalign = str(bt_dir / _tool_name("zipalign", "exe"))
    apksigner = str(bt_dir / _tool_name("apksigner", "bat"))

    build_dir = app_dir / "build"
    compiled_res = build_dir / "compiled_res.zip"
    gen_src = build_dir / "gen_src"
    cls_dir = build_dir / "cls"
    dex_dir = build_dir / "dex"
    linked_apk = build_dir / "linked.apk"
    with_dex_apk = build_dir / "with_dex.apk"
    aligned_apk = build_dir / "aligned.apk"

    if build_dir.exists():
        shutil.rmtree(build_dir)
    for d in (build_dir, gen_src, cls_dir, dex_dir):
        d.mkdir(parents=True, exist_ok=True)
    out_apk.parent.mkdir(parents=True, exist_ok=True)

    print(f"=== Building {out_apk.name} ({package_name}) ===")
    print(f"  SDK       : {sdk_dir} ({android_jar.parent.name}, build-tools {bt_dir.name})")

    print("[1/6] aapt2 compile ...")
    subprocess.run([aapt2, "compile", "--dir", str(app_dir / "res"), "-o", str(compiled_res)], check=True)

    print("[2/6] aapt2 link ...")
    link_cmd = [
        aapt2, "link",
        "-o", str(linked_apk),
        "--manifest", str(app_dir / "AndroidManifest.xml"),
        "-I", str(android_jar),
        "--min-sdk-version", str(min_sdk),
        "--target-sdk-version", str(target_sdk),
        "--java", str(gen_src),
    ]
    assets_dir = app_dir / "assets"
    if assets_dir.is_dir():
        link_cmd.extend(["-A", str(assets_dir)])
    link_cmd.append(str(compiled_res))
    subprocess.run(link_cmd, check=True)

    print("[3/6] javac ...")
    pkg_rel = Path(*package_name.split("."))
    java_files = sorted(str(p) for p in (app_dir / "src" / pkg_rel).glob("*.java"))
    gen_files = sorted(str(p) for p in (gen_src / pkg_rel).glob("*.java"))
    if not java_files:
        raise FileNotFoundError(f"Java 소스가 없습니다: {app_dir / 'src' / pkg_rel}")
    subprocess.run(
        ["javac", "--release", "8", "-encoding", "UTF-8", "-cp", str(android_jar), "-d", str(cls_dir)]
        + java_files
        + gen_files,
        check=True,
    )

    print("[4/6] d8 ...")
    cls_files = sorted(str(p) for p in cls_dir.rglob("*.class"))
    subprocess.run([d8_bin, "--min-api", str(min_sdk), "--output", str(dex_dir)] + cls_files, check=True)

    print("[5/6] Repackaging classes.dex ...")
    with zipfile.ZipFile(linked_apk, "r") as zin, zipfile.ZipFile(with_dex_apk, "w") as zout:
        for item in zin.infolist():
            if item.filename == "classes.dex":
                continue
            zout.writestr(item, zin.read(item.filename))
        zout.write(dex_dir / "classes.dex", "classes.dex")

    print("[6/6] zipalign, v1 sign & verify ...")
    subprocess.run([zipalign, "-f", "-p", "4", str(with_dex_apk), str(aligned_apk)], check=True)
    subprocess.run(
        [
            apksigner, "sign",
            "--v1-signing-enabled", "true",
            "--v2-signing-enabled", "false",
            "--ks", str(ks_path),
            "--ks-pass", f"pass:{ks_pass}",
            "--key-pass", f"pass:{key_pass}",
            "--ks-key-alias", ks_alias,
            "--out", str(out_apk),
            str(aligned_apk),
        ],
        check=True,
    )
    subprocess.run([apksigner, "verify", str(out_apk)], check=True)

    print(f"BUILD_SUCCESS: {out_apk} ({out_apk.stat().st_size} bytes)")
    return out_apk


if __name__ == "__main__":
    print("Use scripts/build_all.py or apps/<name>/build.py to build APKs.", file=sys.stderr)
    sys.exit(1)
