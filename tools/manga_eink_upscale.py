import argparse
import io
import os
import shutil
import subprocess
import tempfile
import time
import zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np
from PIL import Image, ImageOps

IMAGE_EXTS = {".jpg", ".jpeg", ".png", ".webp", ".bmp", ".gif", ".tif", ".tiff"}

TARGET_SINGLE_W = 1404
TARGET_SINGLE_H = 1872
TARGET_SPREAD_W = 2808
TARGET_SPREAD_H = 1872


def resolve_realcugan_exe(cli_path: str | None = None) -> Path:
    """Resolve realcugan-ncnn-vulkan executable from CLI arg, env var, or PATH."""
    candidates: list[str] = []
    if cli_path:
        candidates.append(cli_path)
    env_path = os.environ.get("REALCUGAN_EXE")
    if env_path:
        candidates.append(env_path)
    which_path = shutil.which("realcugan-ncnn-vulkan") or shutil.which("realcugan-ncnn-vulkan.exe")
    if which_path:
        candidates.append(which_path)

    for cand in candidates:
        p = Path(cand).expanduser()
        if p.is_file():
            return p.resolve()

    raise FileNotFoundError(
        "realcugan-ncnn-vulkan 실행 파일을 찾을 수 없습니다. "
        "--realcugan-exe 인자 또는 REALCUGAN_EXE 환경변수를 지정하거나 PATH에 추가해주세요."
    )


def decode_zip_name(info: zipfile.ZipInfo) -> str:
    if info.flag_bits & 0x800:
        return info.filename
    raw = info.filename.encode("cp437")
    for enc in ("cp949", "euc-kr", "utf-8"):
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            pass
    return info.filename


def decide_scale(w: int, h: int) -> tuple[int, bool]:
    is_spread = w > h * 1.1
    if is_spread:
        if h < 700:
            return 3, True
        if h < 1600:
            return 2, True
        return 1, True
    else:
        if h < 780:
            return 3, False
        if h < 1600:
            return 2, False
        return 1, False


def eink_postprocess(img: Image.Image, is_cover: bool, is_spread: bool, quality: int) -> bytes:
    gray = img.convert("L")
    w, h = gray.size
    max_w = TARGET_SPREAD_W if is_spread else TARGET_SINGLE_W
    max_h = TARGET_SPREAD_H if is_spread else TARGET_SINGLE_H

    if w > max_w or h > max_h:
        ratio = min(max_w / w, max_h / h)
        new_w = max(1, int(round(w * ratio)))
        new_h = max(1, int(round(h * ratio)))
        gray = gray.resize((new_w, new_h), Image.Resampling.LANCZOS)

    arr = np.asarray(gray, dtype=np.float32)

    if is_cover:
        p1, p96 = np.percentile(arr, [1, 96])
        black_pt = min(10.0, float(p1))
        white_pt = max(238.0, min(252.0, float(p96)))
        gamma = 1.02
    else:
        p1, p95 = np.percentile(arr, [1, 95])
        black_pt = min(12.0, float(p1))
        white_pt = max(235.0, min(248.0, float(p95)))
        gamma = 1.03

    if white_pt > black_pt + 20.0:
        norm = np.clip((arr - black_pt) / (white_pt - black_pt), 0.0, 1.0)
        adj = np.power(norm, gamma) * 255.0
        out_arr = np.clip(np.rint(adj), 0, 255).astype(np.uint8)
        gray = Image.fromarray(out_arr)

    buf = io.BytesIO()
    gray.save(buf, format="JPEG", quality=quality, optimize=True)
    return buf.getvalue()


def run_realcugan_batch(
    realcugan_exe: Path,
    in_dir: Path,
    out_dir: Path,
    scale: int,
    denoise: int,
    threads: str,
    model: str = "models-pro",
    tile_size: int = 512,
    syncgap: int = 0,
    gpu_id: int | None = None,
) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    cmd = [
        str(realcugan_exe),
        "-i", str(in_dir),
        "-o", str(out_dir),
        "-s", str(scale),
        "-n", str(denoise),
        "-m", model,
        "-c", str(syncgap),
        "-t", str(tile_size),
        "-j", threads,
        "-f", "png",
    ]
    if gpu_id is not None:
        cmd.extend(["-g", str(gpu_id)])
    res = subprocess.run(cmd, cwd=str(realcugan_exe.parent), capture_output=True, text=True)
    if res.returncode != 0:
        raise RuntimeError(
            f"realcugan failed (scale={scale}, rc={res.returncode}):\n{res.stdout}\n{res.stderr}"
        )


def find_bad_outputs(in_dir: Path, out_dir: Path, orig_spans: dict[str, int]) -> list[str]:
    bad: list[str] = []
    for in_file in sorted(in_dir.glob("*.png")):
        tag = in_file.name
        out_file = out_dir / tag
        if not out_file.exists() or out_file.stat().st_size == 0:
            bad.append(tag)
            continue
        if orig_spans.get(tag, 0) > 20:
            try:
                with Image.open(out_file) as im:
                    lo, hi = im.convert("L").getextrema()
                if hi - lo <= 15:
                    bad.append(tag)
            except Exception:
                bad.append(tag)
    return bad


def run_retry_subset(
    realcugan_exe: Path,
    tags: list[str],
    in_dir: Path,
    out_dir: Path,
    orig_spans: dict[str, int],
    scale: int,
    denoise: int,
    model: str,
    threads: str,
    tile_size: int,
    gpu_id: int | None = None,
) -> list[str]:
    with tempfile.TemporaryDirectory(prefix="rcg_retry_") as td:
        td_path = Path(td)
        r_in = td_path / "in"
        r_out = td_path / "out"
        r_in.mkdir()
        r_out.mkdir()
        for tag in tags:
            shutil.copy2(in_dir / tag, r_in / tag)
        try:
            run_realcugan_batch(
                realcugan_exe,
                r_in,
                r_out,
                scale=scale,
                denoise=denoise,
                threads=threads,
                model=model,
                tile_size=tile_size,
                syncgap=0,
                gpu_id=gpu_id,
            )
        except RuntimeError as e:
            print(f"[WARN] Retry error (gpu={gpu_id}, t={tile_size}, j={threads}): {e}", flush=True)
        for tag in tags:
            cand = r_out / tag
            if cand.exists() and cand.stat().st_size > 0:
                shutil.copy2(cand, out_dir / tag)
        still_bad = set(find_bad_outputs(r_in, out_dir, orig_spans))
        return [t for t in tags if t in still_bad]


def run_realcugan_with_recovery(
    realcugan_exe: Path,
    in_dir: Path,
    out_dir: Path,
    scale: int,
    denoise: int,
    threads: str,
    model: str,
    orig_spans: dict[str, int],
    zip_name: str,
) -> None:
    try:
        run_realcugan_batch(
            realcugan_exe,
            in_dir,
            out_dir,
            scale=scale,
            denoise=denoise,
            threads=threads,
            model=model,
            tile_size=512,
            syncgap=0,
        )
    except RuntimeError as e:
        print(f"[WARN] Primary GPU batch error on {zip_name} (scale={scale}): {e}", flush=True)

    bad_tags = find_bad_outputs(in_dir, out_dir, orig_spans)
    if not bad_tags:
        return

    initial_bad_cnt = len(bad_tags)
    bad_tags = run_retry_subset(
        realcugan_exe, bad_tags, in_dir, out_dir, orig_spans, scale, denoise, model, threads="1:1:1", tile_size=1024
    )
    if bad_tags:
        bad_tags = run_retry_subset(
            realcugan_exe, bad_tags, in_dir, out_dir, orig_spans, scale, denoise, model, threads="2:4:2", tile_size=512, gpu_id=-1
        )
    if bad_tags:
        for tag in bad_tags:
            shutil.copy2(in_dir / tag, out_dir / tag)
        print(
            f"[RECOVER] {zip_name} scale={scale}: {initial_bad_cnt} bad page(s) "
            f"({len(bad_tags)} Lanczos fallback)",
            flush=True,
        )
    else:
        print(f"[RECOVER] {zip_name} scale={scale}: recovered {initial_bad_cnt} flat/failed page(s)", flush=True)


def parse_page_range(spec: str | None, total: int) -> list[int]:
    if not spec:
        return list(range(total))
    # 1-based inclusive range e.g. "10-14"
    parts = spec.split("-")
    start = max(1, int(parts[0]))
    end = min(total, int(parts[1]) if len(parts) > 1 else start)
    return list(range(start - 1, end))


def open_image_resilient(raw_bytes: bytes) -> Image.Image:
    try:
        im = Image.open(io.BytesIO(raw_bytes))
        im.load()
        return im
    except Exception:
        for sig in (b"\xff\xd8\xff", b"\x89PNG\r\n\x1a\n"):
            pos = raw_bytes.find(sig)
            if pos > 0:
                try:
                    im = Image.open(io.BytesIO(raw_bytes[pos:]))
                    im.load()
                    return im
                except Exception:
                    pass
        raise


def process_zip(
    src_zip: Path,
    dst_zip: Path,
    realcugan_exe: Path,
    quality: int = 68,
    denoise: int = -1,
    threads: str = "2:2:2",
    page_range: str | None = None,
    model: str = "models-pro",
) -> dict:
    t0 = time.perf_counter()
    if not realcugan_exe.exists():
        raise FileNotFoundError(f"Missing Real-CUGAN executable: {realcugan_exe}")

    with zipfile.ZipFile(src_zip, "r") as zin:
        img_infos = []
        for info in zin.infolist():
            if info.is_dir():
                continue
            nm = decode_zip_name(info)
            ext = Path(nm).suffix.lower()
            if ext in IMAGE_EXTS:
                img_infos.append((nm, info))
        img_infos.sort(key=lambda x: x[0])

        selected_indices = parse_page_range(page_range, len(img_infos))
        selected = []
        for idx in selected_indices:
            nm, info = img_infos[idx]
            try:
                raw_bytes = zin.read(info)
                selected.append((idx, nm, raw_bytes))
            except Exception as e:
                print(f"[WARN] Skip corrupt zip entry {nm} in {src_zip.name}: {e}", flush=True)

    scale_counts = {1: 0, 2: 0, 3: 0}
    tmp_root = Path(tempfile.mkdtemp(prefix="rcg_eink_"))
    try:
        in_s2 = tmp_root / "in_s2"
        out_s2 = tmp_root / "out_s2"
        in_s3 = tmp_root / "in_s3"
        out_s3 = tmp_root / "out_s3"
        in_s2.mkdir()
        in_s3.mkdir()

        meta = []  # (seq_idx, orig_idx, orig_name, scale, is_spread, fallback_rgb_img_or_None)
        orig_spans: dict[str, int] = {}
        raw_passthrough = {}
        for seq_idx, (orig_idx, orig_name, raw_bytes) in enumerate(selected):
            try:
                im = ImageOps.exif_transpose(open_image_resilient(raw_bytes))
            except Exception as e:
                print(f"[WARN] Keep raw unparsed page {orig_name} in {src_zip.name}: {e}", flush=True)
                raw_passthrough[seq_idx] = (orig_name, raw_bytes)
                continue
            if im.mode != "RGB":
                im = im.convert("RGB")
            w, h = im.size
            lo, hi = im.convert("L").getextrema()
            scale, is_spread = decide_scale(w, h)
            scale_counts[scale] += 1
            tag_name = f"{seq_idx:06d}.png"
            orig_spans[tag_name] = hi - lo
            if scale == 2:
                im.save(in_s2 / tag_name, format="PNG", compress_level=1)
                meta.append((seq_idx, orig_idx, orig_name, scale, is_spread, None))
            elif scale == 3:
                im.save(in_s3 / tag_name, format="PNG", compress_level=1)
                meta.append((seq_idx, orig_idx, orig_name, scale, is_spread, None))
            else:
                meta.append((seq_idx, orig_idx, orig_name, 1, is_spread, im))

        t_ai_start = time.perf_counter()
        if scale_counts[2] > 0:
            run_realcugan_with_recovery(realcugan_exe, in_s2, out_s2, 2, denoise, threads, model, orig_spans, src_zip.name)
        if scale_counts[3] > 0:
            run_realcugan_with_recovery(realcugan_exe, in_s3, out_s3, 3, denoise, threads, model, orig_spans, src_zip.name)
        t_ai_end = time.perf_counter()

        def finish_one(item):
            seq_idx, orig_idx, orig_name, scale, is_spread, direct_im = item
            tag_name = f"{seq_idx:06d}.png"
            if scale == 2:
                with Image.open(out_s2 / tag_name) as up_im:
                    jpg_bytes = eink_postprocess(up_im, is_cover=(orig_idx == 0), is_spread=is_spread, quality=quality)
            elif scale == 3:
                with Image.open(out_s3 / tag_name) as up_im:
                    jpg_bytes = eink_postprocess(up_im, is_cover=(orig_idx == 0), is_spread=is_spread, quality=quality)
            else:
                jpg_bytes = eink_postprocess(direct_im, is_cover=(orig_idx == 0), is_spread=is_spread, quality=quality)
            out_rel = Path(orig_name).with_suffix(".jpg").as_posix()
            return out_rel, jpg_bytes

        workers = min(8, max(1, os.cpu_count() or 4))
        with ThreadPoolExecutor(max_workers=workers) as ex:
            processed_map = {item[0]: res for item, res in zip(meta, ex.map(finish_one, meta))}

        results = []
        for seq_idx in range(len(selected)):
            if seq_idx in processed_map:
                results.append(processed_map[seq_idx])
            elif seq_idx in raw_passthrough:
                results.append(raw_passthrough[seq_idx])

        dst_zip.parent.mkdir(parents=True, exist_ok=True)
        tmp_zip = dst_zip.with_name(dst_zip.name + ".tmp")
        if tmp_zip.exists():
            tmp_zip.unlink()
        with zipfile.ZipFile(tmp_zip, "w", compression=zipfile.ZIP_STORED) as zout:
            for out_rel, jpg_bytes in results:
                zout.writestr(out_rel, jpg_bytes)
        tmp_zip.replace(dst_zip)

        elapsed = time.perf_counter() - t0
        ai_elapsed = t_ai_end - t_ai_start
        src_sz = src_zip.stat().st_size
        dst_sz = dst_zip.stat().st_size
        return {
            "src": str(src_zip),
            "dst": str(dst_zip),
            "pages": len(selected),
            "scales": scale_counts,
            "elapsed_sec": elapsed,
            "ai_sec": ai_elapsed,
            "src_bytes": src_sz,
            "dst_bytes": dst_sz,
        }
    finally:
        shutil.rmtree(tmp_root, ignore_errors=True)


def is_valid_existing_zip(dst_zip: Path) -> bool:
    if not dst_zip.exists() or dst_zip.stat().st_size == 0:
        return False
    try:
        with zipfile.ZipFile(dst_zip, "r") as z:
            return len(z.infolist()) > 0
    except Exception:
        return False


def main():
    parser = argparse.ArgumentParser(description="리디페이퍼 프로(1404x1872) 전용 만화 화질개선 + E-Ink 최적화")
    parser.add_argument("input", help="입력 .zip 파일 또는 작품 디렉터리")
    parser.add_argument("-o", "--output", required=True, help="출력 .zip 파일 또는 출력 디렉터리")
    parser.add_argument("--quality", type=int, default=68, help="JPEG 품질 (기본 68)")
    parser.add_argument("--denoise", type=int, default=-1, choices=[-1, 0, 3], help="Real-CUGAN 노이즈 제거 레벨 (기본 -1 conservative, 글씨 보존)")
    parser.add_argument("--model", default="models-pro", choices=["models-pro", "models-se", "models-nose"], help="Real-CUGAN 모델 (기본 models-pro)")
    parser.add_argument("--threads", default="2:2:2", help="realcugan -j 스레드 설정 (기본 2:2:2)")
    parser.add_argument("--page-range", default=None, help="테스트용 페이지 범위 (1-based, 예: 10-14)")
    parser.add_argument("--skip-existing", action="store_true", help="이미 정상 변환된 출력 .zip이 있으면 건너뜀")
    parser.add_argument("--continue-on-error", action="store_true", help="디렉터리 모드에서 권별 오류 발생 시 중단하지 않고 계속 진행")
    parser.add_argument("--realcugan-exe", default=None, help="realcugan-ncnn-vulkan 실행 파일 경로 (미지정 시 REALCUGAN_EXE 환경변수 또는 PATH 탐색)")
    args = parser.parse_args()

    realcugan_exe = resolve_realcugan_exe(args.realcugan_exe)
    in_path = Path(args.input)
    out_path = Path(args.output)

    if in_path.is_file():
        dst = out_path / in_path.name if out_path.is_dir() or str(args.output).endswith(("\\", "/")) else out_path
        if args.skip_existing and is_valid_existing_zip(dst):
            print(f"[SKIP] {dst.name} (already valid)", flush=True)
            return
        st = process_zip(in_path, dst, realcugan_exe, args.quality, args.denoise, args.threads, args.page_range, args.model)
        print(
            f"[OK] {Path(st['dst']).name}: {st['pages']}p | scales={st['scales']} | "
            f"time={st['elapsed_sec']:.2f}s (AI {st['ai_sec']:.2f}s, {st['elapsed_sec']/max(1,st['pages']):.2f}s/p) | "
            f"{st['src_bytes']/1024/1024:.2f}MB -> {st['dst_bytes']/1024/1024:.2f}MB",
            flush=True,
        )
    elif in_path.is_dir():
        zips = sorted(in_path.rglob("*.zip"))
        if not zips:
            raise FileNotFoundError(f"No .zip files under {in_path}")
        out_path.mkdir(parents=True, exist_ok=True)
        # Copy non-zip files (e.g. [Cover].jpg)
        for other in sorted(in_path.rglob("*")):
            if other.is_file() and other.suffix.lower() != ".zip" and not other.name.endswith(".tmp"):
                rel_o = other.relative_to(in_path)
                dst_o = out_path / rel_o
                dst_o.parent.mkdir(parents=True, exist_ok=True)
                if not (args.skip_existing and dst_o.exists() and dst_o.stat().st_size == other.stat().st_size):
                    shutil.copy2(other, dst_o)
                    print(f"[COPY] {rel_o.as_posix()}", flush=True)

        total_z = len(zips)
        errors = 0
        for idx, zp in enumerate(zips, 1):
            rel = zp.relative_to(in_path)
            dst = out_path / rel
            if args.skip_existing and is_valid_existing_zip(dst):
                print(f"[{idx}/{total_z}][SKIP] {rel.as_posix()} (already valid)", flush=True)
                continue
            try:
                st = process_zip(zp, dst, realcugan_exe, args.quality, args.denoise, args.threads, args.page_range, args.model)
                print(
                    f"[{idx}/{total_z}][OK] {rel.as_posix()}: {st['pages']}p | scales={st['scales']} | "
                    f"time={st['elapsed_sec']:.2f}s | {st['src_bytes']/1024/1024:.2f}MB -> {st['dst_bytes']/1024/1024:.2f}MB",
                    flush=True,
                )
            except Exception as e:
                errors += 1
                print(f"[{idx}/{total_z}][ERROR] {rel.as_posix()}: {e}", flush=True)
                if not args.continue_on_error:
                    raise
        if errors:
            print(f"[SUMMARY] Finished with {errors} error(s) out of {total_z} zip(s).", flush=True)
    else:
        raise FileNotFoundError(f"Input not found: {in_path}")


if __name__ == "__main__":
    main()
