# 만화 E-Ink 업스케일링 파이프라인 (`manga_eink_upscale.py`)

스캔 해상도가 낮거나 흐릿한 `.zip`/`.cbz` 만화책을 AI 초해상도(`realcugan-ncnn-vulkan`)로 복원한 뒤, 리디페이퍼 프로(`1404×1872`) 등 E-Ink 리더 화면에 딱 맞는 용량과 대비로 최적화해 재압축하는 스크립트입니다.

## 주요 동작

1. **페이지별 자동 배율 판정 (`decide_scale`)**:
   - 단면 / 양면(`w > h * 1.1`) 여부를 구분하고 높이에 따라 `3x` / `2x` / `1x(리사이즈만)` 자동 분기
2. **Real-CUGAN 업스케일 + 글씨 보존**:
   - 기본 `models-pro`, `-n -1` (conservative, 말풍선·세필 대사 뭉개짐 최소화)
3. **검정/단색 실패 자동 복구 (`run_realcugan_with_recovery`)**:
   - GPU 타일 처리 중 간혹 발생하는 검은 화면·단색 출력 페이지를 자동 검출해 타일/스레드 재시도 → CPU(`-g -1`) 재시도 → 최후에는 원본 Lanczos 폴백까지 처리
4. **E-Ink 그레이스케일 후처리 (`eink_postprocess`)**:
   - 단면 최대 `1404×1872` / 양면 최대 `2808×1872` 비율 유지 리사이즈 (`LANCZOS`)
   - 8-bit Grayscale(`L`) 변환 + 백그라운드 누런 잡티/어두운 바탕을 정리하는 퍼센타일 스트레치 & 감마(`1.03`) 보정
   - `ZIP_STORED`(무압축 컨테이너, 이미 JPEG 압축 완료)로 저장해 E-Ink 뷰어의 페이지 디코딩 지연을 최소화

---

## 사전 준비

1. **Python 3.10+** 및 패키지 설치:
   ```bash
   pip install pillow numpy
   ```
2. **`realcugan-ncnn-vulkan`** 다운로드:
   - [nihui/realcugan-ncnn-vulkan Releases](https://github.com/nihui/realcugan-ncnn-vulkan/releases)에서 OS에 맞는 바이너리와 `models-pro` 폴더를 내려받습니다.
   - `PATH`에 추가하거나 `REALCUGAN_EXE` 환경변수, 또는 실행 시 `--realcugan-exe` 인자로 실행 파일 경로를 지정합니다.

---

## 사용 예시

**단일 `.zip` 테스트 (일부 페이지만 시험):**
```bash
python tools/manga_eink_upscale.py "input/만화_01권.zip" -o "output/만화_01권.zip" --realcugan-exe "/path/to/realcugan-ncnn-vulkan" --page-range 1-10
```

**작품 폴더 일괄 변환 (완료된 권 자동 건너뛰기):**
```bash
export REALCUGAN_EXE="/path/to/realcugan-ncnn-vulkan"
python tools/manga_eink_upscale.py "./input_series" -o "./output_series" --skip-existing --continue-on-error
```

## 주요 옵션

| 옵션 | 기본값 | 설명 |
|---|---|---|
| `-o, --output` | *(필수)* | 출력 `.zip` 파일 또는 출력 디렉터리 |
| `--realcugan-exe` | 환경변수 / `PATH` 탐색 | `realcugan-ncnn-vulkan` 실행 파일 경로 |
| `--quality` | `68` | 출력 JPEG 품질 (`65~72`가 E-Ink 화질·용량 균형이 좋음) |
| `--denoise` | `-1` | Real-CUGAN 노이즈 제거 (`-1`, `0`, `3`) |
| `--model` | `models-pro` | 모델 선택 (`models-pro`, `models-se`, `models-nose`) |
| `--threads` | `2:2:2` | `realcugan -j` 스레드 비율 |
| `--page-range` | 전체 | 1-based 부분 변환 범위 (예: `10-14`) |
| `--skip-existing` | 꺼짐 | 유효한 출력 `.zip`이 이미 있으면 건너뜀 |
| `--continue-on-error` | 꺼짐 | 폴더 배치 중 일부 권 오류 시 계속 진행 |
