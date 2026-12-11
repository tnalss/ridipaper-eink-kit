# RIDIPAPER E-Ink Kit (`ridipaper-eink-kit`)

> **무거운 기본 서점 앱 없이 커스텀 런처 + `AlReader` + `SCViewer` 조합으로 Android 4.4.2 기반 리디페이퍼 3세대 · 리디페이퍼 프로를 초쾌적 전용 리더기로 쓰기 위한 비공식 유틸리티 & 실전 가이드**

> **고지**: 본 프로젝트는 개인 사용자가 제작·공유하는 **비공식 오픈소스 툴킷**으로, 리디주식회사 및 각 서드파티 앱 개발사와 무관합니다. 포함된 자체 앱과 패키지는 모두 중립 브랜드(`InkClock`, `InkBT`, `AppCleaner`, `com.reoitapp.*`)를 사용합니다.

---

## 왜 기본 서점 앱 대신 `AlReader` + `SCViewer` 인가요?

리디페이퍼 3세대와 페이퍼 프로는 Android 4.4.2(KitKat) / RAM 1GB 환경입니다. 기본 뷰어 앱은 상시 메모리를 약 `120~135 MB` 점유해 반응이 무겁고, 대용량 `.txt` 소설이나 스캔 `.zip` 만화책을 로컬에서 읽기에는 아쉽습니다.

그래서 **커스텀 E-Ink 런처 + `AlReader` (소설·EPUB·TXT) + `SCViewer` (만화·이미지)** 세팅으로 넘어가면 훨씬 쾌적해지지만, 막상 기본 앱을 끄면 몇 가지 일상 기능이 함께 사라집니다. 이 리포지토리와 자매 리포지토리([`InkRemote`](https://github.com/tnalss/ink-remote))가 그 빈칸을 깔끔하게 채워줍니다.

1. **블루투스 없는 기기(페이퍼 프로 등)에서 무선 페이지 넘김** → 독립 리포지토리 **[`InkRemote`](https://github.com/tnalss/ink-remote)** 로 해결 *(범용 무루트 Android 7~16 + 구형 KitKat 루트 + 폰 볼륨키 리모컨 + QR 웹 리모컨)*
2. **리디페이퍼 3세대에서 기본 앱 없이 블루투스 리모컨·오디오 연결** → **`InkBT`** (`com.reoitapp.inkbt`) 로 해결
3. **기본 설정 화면 없이 프론트라이트 밝기·색온도 조절 + 탁상 시계** → **`InkClock`** (`com.reoitapp.inkclock`) 로 해결
4. **'최근 앱(Recents)' UI가 빠진 펌웨어에서 백그라운드 앱 정리** → **`AppCleaner`** (`com.reoitapp.appcleaner`) 로 해결

> **서드파티 앱 미포함 안내**: `AlReader`, `SCViewer`, 커스텀 E-Ink 런처, `UDN lite` 등은 원작자 저작권 존중을 위해 바이너리를 포함하지 않으며, 최적 설정값과 노하우만 [실전 기술 노트](docs/paper3-and-pro-guide.md)에 정리해 두었습니다.

---

## 무선 리모컨 앱은 별도 저장소로 분리되었습니다: [`InkRemote`](https://github.com/tnalss/ink-remote)

블루투스 없는 구형 E-Ink 기기뿐 아니라 Android 7.0+ 일반 이북리더기·태블릿에서도 **루팅 없이** 쓸 수 있도록 독립 오픈소스로 분리했습니다.
- **저장소 / 다운로드**: https://github.com/tnalss/ink-remote
- 스마트폰 앱 설치 시 **볼륨 업/다운 물리키로 페이지 넘김** · 같은 Wi-Fi **UDP 자동 탐색** · 아이폰용 **QR 웹 리모컨** 지원 (`com.reoitapp.inkremote`)

---

## 기기별 호환성 (본 저장소 유틸리티)

| 기기 | 화면 해상도 | Android / API | 블루투스 | 호환 앱 · 도구 |
|---|---|---|---|---|
| **리디페이퍼 3세대** | `1072 × 1448` (6인치) | Android 4.4.2 (API 19) | Bluetooth 4.2 지원 | `InkClock`, `InkBT`, `AppCleaner`, 기술 노트 |
| **리디페이퍼 프로** | `1404 × 1872` (7.8인치) | Android 4.4.2 (API 19) | 하드웨어 미지원 | `InkClock`, `AppCleaner`, 만화 업스케일러, 기술 노트 |

---

## 포함된 앱 (`apps/`)

외부 라이브러리 없이 순정 Android SDK만으로 작성해 **`17 KB ~ 2 MB` 수준**으로 가볍고 E-Ink 화면에 맞춘 고대비 UI를 제공합니다.

> **다운로드**: [GitHub Releases](https://github.com/tnalss/ridipaper-eink-kit/releases)에서 APK를 내려받을 수 있습니다.

| 앱 이름 | 패키지 / APK | 루팅(`su`) | 핵심 기능 |
|---|---|---|---|
| **탁상 시계 (`InkClock`)** | `com.reoitapp.inkclock`<br>`InkClock.apk` | 불필요 (`su` 0회) | E-Ink 탁상 시계 + 수동 지역 날씨(Open-Meteo) + 절전 Wi-Fi 자동 ON/OFF + 15분 잔상 제거 반전 + 순정 조명/색온도 조절 |
| **블루투스 (`InkBT`)** | `com.reoitapp.inkbt`<br>`InkBT.apk` | 불필요 (`su` 0회) | *(리페3 등 BT 내장 기기 전용)* 기본 서점 앱 없이 홈에서 블루투스 ON/OFF, 클래식/BLE 순차 스캔, 리모컨(`HID`)·오디오(`A2DP`/`Headset`) 연결·삭제 |
| **앱 정리 (`AppCleaner`)** | `com.reoitapp.appcleaner`<br>`AppCleaner.apk` | **필요 (`su`)** | 원터치 백그라운드 실행 앱 일괄 강제 종료 + E-Ink 런처·UDN·Xposed·`Ink*` 유틸리티 자동 보호 + 확보 RAM 토스트 안내 |

### 1. 탁상 시계 (`apps/inkclock`)
- [sjk3446/ridipaper-clock](https://github.com/sjk3446/ridipaper-clock)에서 영감을 받아 Android 4.4.2 네이티브 `Canvas` 뷰로 새로 구현한 탁상 시계 + 날씨 대시보드입니다.
- **수동 지역 설정 & 영구 저장**: 국내 주요 도시 24곳 프리셋, Open-Meteo 도시 검색, 위도·경도 직접 입력 지원(`SharedPreferences` 저장).
- **절전 Wi-Fi 자동 사이클 & 오프라인 48시간 캐시**: 기본 1시간 주기로 Wi-Fi를 자동 ON해 날씨를 받은 뒤 2초 후 OFF하며, 오프라인에서도 48시간 예보 캐시가 정각마다 슬라이딩됩니다.
- **순정 조명·색온도 제어 & 안전한 종료**: `WRITE_SETTINGS`로 `Settings.System`을 직접 조절하며, 뒤로가기 2연타 또는 홈 런처 이탈 시 Wi-Fi를 정리하고 즉시 종료됩니다.

### 2. 블루투스 (`apps/inkbt`)
- 무거운 기본 앱 없이 홈 화면에서 **블루투스 ON/OFF · 기기 검색 · 리모컨/오디오 연결**을 관리합니다.
- 클래식 검색이 끝나면 **BLE 5초 스캔**을 연달아 수행해 저전력(BLE) 페이지 넘김 리모컨도 놓치지 않으며, 페어링 완료 시 `INPUT_DEVICE` / `A2DP` / `HEADSET` 연결을 시도합니다.

<details>
<summary>InkBT 실행 화면 미리보기</summary>

<p align="center">
  <img src="docs/images/inkbt_ui.png" alt="InkBT E-Ink UI" width="360" />
</p>

</details>

### 3. 앱 정리 (`apps/appcleaner`)
- 화면 없는 투명 액티비티로 실행 즉시 백그라운드 일반 앱을 정리하고(`am force-stop`), 커스텀 런처 · `UDN lite` · SuperSU · Xposed 모듈 · `com.reoitapp.*` 유틸리티는 보호한 뒤 바로 종료됩니다.

---

## 만화 E-Ink 업스케일링 파이프라인 (`tools/`)

- **[tools/manga_eink_upscale.py](tools/manga_eink_upscale.py)**: `.zip`/`.cbz` 스캔 만화를 **`realcugan-ncnn-vulkan` (`models-pro`, `-n -1`)**으로 저해상도 페이지만 선별(`3x` / `2x` / `1x`) 복원한 뒤, 7.8인치 E-Ink(`1404×1872` / 양면 `2808×1872`)에 맞춘 **8비트 그레이스케일 + 퍼센타일 톤 보정 + 검정 화면 자동 복구**를 수행합니다.
- 자세한 사용법은 [tools/README.md](tools/README.md)를 참고하세요.

---

## 실전 기술 & 탈-리디북스 세팅 가이드 (`docs/`)

- **[docs/paper3-and-pro-guide.md](docs/paper3-and-pro-guide.md)**
  - `AlReader` + `SCViewer` + 커스텀 런처 세팅 핵심 포인트
  - 순정 `Settings.System` 밝기·색온도 제어 및 `screen_brightness_color` 역방향 스케일
  - `su` 빈번 호출 시 발생하는 Magisk 투명 창 루프 함정과 `sendevent` 커널 키 주입 원리
  - `MaruBuri` E-Ink 폰트 글리프 누락(`□`) 회피, 로컬 프록시(`127.0.0.1:18080`) 우회, API 19 v1 서명 규칙

---

## ADB 설치 방법

[Releases](https://github.com/tnalss/ridipaper-eink-kit/releases)에서 APK를 받아 USB 연결 후 설치합니다.

**Windows PowerShell:**
```powershell
adb install -r .\InkClock.apk
adb install -r .\InkBT.apk        # 리페3 등 블루투스 내장 기기 전용
adb install -r .\AppCleaner.apk   # 루팅된 기기 전용
```

**macOS / Linux:**
```bash
adb install -r ./InkClock.apk
adb install -r ./InkBT.apk
adb install -r ./AppCleaner.apk
```

---

## 소스에서 직접 빌드하기

```bash
python scripts/build_all.py
```

빌드 및 `apksigner verify`가 완료되면 `./dist/` 아래에 `InkClock.apk`, `InkBT.apk`, `AppCleaner.apk`가 생성됩니다. Android 4.4.2(API 19) 설치 호환을 위해 자동으로 v1 서명이 적용됩니다.

---

## 라이선스 및 크레딧

- 전체 소스코드 및 문서: [MIT License](LICENSE)
- `apps/inkclock/assets/fonts/MaruBuri-*.ttf`: 네이버 마루부리 폰트 (SIL Open Font License 1.1)
- `InkClock` UI 디자인은 [sjk3446/ridipaper-clock](https://github.com/sjk3446/ridipaper-clock)에서 영감을 받았습니다.
