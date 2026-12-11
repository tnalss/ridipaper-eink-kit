# 리디페이퍼 3세대 / 프로 (Android 4.4.2) 커스텀 실전 기술 노트

리디페이퍼 3세대(`1072×1448`, Bluetooth 4.2)와 리디페이퍼 프로(`1404×1872`, BT 미지원)에서 **무거운 순정 리디북스 앱(`com.ridi.paper`)을 띄우지 않고 커스텀 런처 + `AlReader` + `SCViewer` 환경**으로 최적화하면서 직접 검증한 하드웨어·펌웨어 노하우입니다.

---

## 0. 탈-리디북스 (`AlReader` + `SCViewer`) 구성 핵심 포인트

- **홈 런처 고정**: `com.ridi.paper` 전체를 삭제하지 않고 `SetupWizardActivity`만 비활성화한 뒤 가벼운 E-Ink 전용 런처(`EInkLauncher`)를 기본 홈으로 두면, 평소 대기·독서 시 리디 앱의 `120~135 MB` 상주 메모리를 아낄 수 있습니다.
- **소설/EPUB/TXT 뷰어 (`AlReader`)**:
  - `EINK=true`, 애니메이션 없음, 순백(`#FFFFFF`) / 순흑(`#000000`) 프로필, 줄간격·마루부리/리디바탕 폰트 적용 시 통짜 대용량 `.txt`도 즉시 열립니다.
  - 창의 `screenBrightness` 강제 오버라이드를 `-1.0f`로 풀어두고 `Settings.System`과 직접 연동하면 기기를 껐다 켜도 밝기와 색온도가 초기화되지 않습니다.
- **만화 뷰어 (`SCViewer`)**:
  - 물리 페이지 키(`92`/`93`) 매핑 시 **긴 누르기(롱프레스) 반복 입력을 무시**해 `1클릭 = 1페이지`만 넘어가게 하면 주머니 속 오작동이나 연속 페이지 튐이 사라집니다.
  - 매 5페이지 정도 간격으로 E-Ink 네이티브 풀 리프레시를 주면 잔상이 깔끔합니다.
  - 양면 스캔(`w > h * 1.1`) 표지를 슬립화면이나 썸네일로 쓸 때는 절반을 크롭해 단일 페이지 비율로 맞추는 것이 깔끔합니다.

---

## 1. 프론트라이트 밝기 및 색온도 제어 원리 (`Settings.System`)

리디페이퍼는 리디북스 앱(`com.ridi.paper`)을 띄우지 않아도 Android 순정 `Settings.System` 값을 통해 하드웨어 백라이트·색온도를 바로 제어할 수 있습니다.

- **`WRITE_SETTINGS` 권한**만 매니페스트에 선언하면 API 19(KitKat)에서는 설치 시 자동 부여되므로 **`su` 루트 호출 없이** 앱 내부에서 즉시 조절 가능합니다.
- **시스템 설정 키**:
  - `front_light_switch`: `0` (조명 꺼짐) / `1` (조명 켜짐)
  - `screen_brightness`: `0` ~ `255` (하드웨어 0~100% 단계에 대응)
  - `screen_brightness_color`: **주의 — 역방향 스케일(`0` ~ `100`)**
    - 사용자 색온도 0단계(차가움/하양) → `100`
    - 사용자 색온도 10단계(따뜻함/주황) → `0`
    - 환산식: `screen_brightness_color = 100 - (warmLevel * 10)`
- **창 밝기 오버라이드 주의 (`WindowManager.LayoutParams.screenBrightness`)**:
  - 일반 서드파티 독서 앱이 `screenBrightness`를 `1.0f` 같은 고정값으로 설정하면 안드로이드 시스템이 `Settings.System` 값 대신 그 값을 강제 덮어쓰게 됩니다. 순정 시스템 밝기를 따르려면 `-1.0f` (`BRIGHTNESS_OVERRIDE_NONE`)로 두어야 합니다.

### 왜 `su -c settings put ...` 호출을 피해야 할까?
- 앱 안에서 `su` 프로세스를 자주 호출하면(예: 슬라이더나 `onResume`마다 호출) 특히 Magisk 환경에서는 슈퍼유저 토스트/투명 인증 액티비티가 잠깐 떴다 사라지면서 **현재 앱의 `onPause()` → `onResume()` 연쇄 루프**가 유발될 수 있습니다.
- 또한 Dalvik `settings put` CLI 실행 지연(수 초) 때문에 독서 중 밝기가 뒤늦게 튀는 현상이 생길 수 있으므로, 밝기/색온도는 반드시 순정 `android.provider.Settings.System` Java API를 단일 소스로 쓰는 것이 안전합니다.

---

## 2. E-Ink 한글 폰트 글리프 누락 (`□` 깨짐) 주의

- 리디페이퍼에서 E-Ink 시스템/커스텀 폰트(`MaruBuri` 등)로 렌더링할 때, **이모지(🌤, ⚡ 등)나 일부 유니코드 특수 기호(`▾`, `✓`, `✕`, `•`)는 폰트에 글리프가 없어 `□`(두부)로 깨집니다.**
- 자체 앱 UI를 그릴 때는:
  - 텍스트에는 한글 · 영문 · 숫자 · 기본 ASCII(`-`, `:`, `[ ]`, `( )`, `|`)만 사용하고,
  - 날씨 아이콘·배터리 아이콘·화살표 같은 심볼은 `Canvas`로 직접 선·도형 벡터로 그리는 것이 가장 깔끔합니다.

---

## 3. 시스템 로컬 프록시 우회 (`Proxy.NO_PROXY`)

- 리디 펌웨어 환경에 따라 `http_proxy=127.0.0.1:18080` 등의 로컬 프록시가 잡혀 있는 경우가 있습니다.
- 앱에서 외부 API(`Open-Meteo` 등)에 직접 접속할 때 `url.openConnection()`만 호출하면 프록시가 닫혀 있을 경우 `HTTP 502` 오류가 발생할 수 있으므로, **`url.openConnection(Proxy.NO_PROXY)`** 로 명시해 직결하는 것이 안전합니다.

---

## 4. Android 4.4.2 (API 19) 앱 빌드 및 서명 주의사항

- 최신 Build Tools의 `apksigner`는 기본적으로 v1 + v2 서명을 모두 적용하거나, 설정에 따라 v2 이상만 쓸 수 있습니다.
- Android 4.4.2(API 19)는 **JAR 서명(v1)** 만 인식하므로 반드시 아래 옵션으로 서명해야 `INSTALL_PARSE_FAILED_NO_CERTIFICATES` 오류를 피할 수 있습니다:
  ```bash
  apksigner sign --v1-signing-enabled true --v2-signing-enabled false ...
  ```
- 또한 `minSdkVersion=19`, `targetSdkVersion=19`, `javac --release 8`, `d8 --min-api 19` 조합이 가장 안정적입니다.

---

## 5. 기기 조작 · 키맵 · 뷰어 최적화 팁

- **리페3 물리키 / 퀵버튼 매핑 (`/system/usr/keylayout/imx-keypad.kl`)**:
  - 리페3 상·하 페이지 키는 `92` (`PAGE_UP`), `93` (`PAGE_DOWN`)에 매핑됩니다.
  - 좌측 상단 퀵버튼(`key 59 PROG_RED`)을 `key 59 PAGE_DOWN`으로 바꾸고 재부팅하면 모든 뷰어 앱에서 한 손 페이지 넘김 버튼으로 활용할 수 있습니다.
  - **경고**: `/system/usr/keylayout/` 수정 전에는 반드시 원본 백업을 남기고 권한(`root:root`, `0644`)을 유지해야 합니다.
- **리페프로 물리키 (`Xposed Additions`) & `UDN lite` 활용**:
  - 리디북스 앱(`SetupWizardActivity`) 대신 커스텀 E-Ink 런처를 쓰면 펌웨어 기본 '최근 앱' UI가 비어 있어 앱 종료가 불편할 수 있습니다.
  - `UDN lite`의 길게 누르기 동작이나 `Xposed Additions`의 물리 홈키 길게 누르기에 `KILL APP` 동작을 매핑하거나, `AppCleaner`처럼 한 번에 정리하는 유틸리티를 두면 쾌적합니다.
- **독서/만화 뷰어 E-Ink 세팅 권장값**:
  - 페이지 넘김 애니메이션 OFF (`EINK=true` / 애니메이션 `없음`) — 잔상과 CPU 소모를 크게 줄입니다.
  - 물리키 **롱프레스 무시(1클릭 = 1페이지)**: 주머니 속 오작동이나 길게 눌러 수십 페이지가 넘어가는 현상을 방지합니다.
  - 만화 뷰어 표지 크롭: 양면 스캔(`w > h * 1.1`) 표지를 슬립화면이나 썸네일로 쓸 때는 절반을 크롭해 단일 페이지 비율로 맞추면 여백 낭비가 없습니다.

---

## 6. 무선 리모컨용 커널 입력 주입 (`sendevent` vs `input keyevent`)

- 관련 구현체는 별도 공개 리포지토리 **[InkRemote](https://github.com/tnalss/ink-remote)** (`com.reoitapp.inkremote`)로 분리되어 있습니다.
- Android 4.4.2(API 19)는 `AccessibilityService.dispatchGesture()`를 지원하지 않으므로, 뷰어 종류에 무관하게 페이지를 넘기려면 루트 입력 주입이 필요합니다. (Android 7.0+에서는 무루트 접근성 제스처로 동작 가능)
- **단발성 `input keyevent` 실행의 한계**: 매번 `su -c input keyevent 93` 프로세스를 새로 띄우면 Dalvik/JVM 기동 때문에 약 `0.5~0.8초`의 지연이 발생해 리모컨으로 쓰기 답답합니다.
- **상주 `su` 셸 파이프 + `/dev/input/eventX` `sendevent` 방식**:
  - 리디페이퍼의 물리 버튼 장치(`/proc/bus/input/devices`에서 `gpio-keys` → `/dev/input/event0`)에 scancode를 직접 쓰면 프로세스 생성 비용이 없어 **`20~30 ms` 수준의 즉각 반응**이 나옵니다.
  - **모델별 스캔코드 차이 주의 (`/system/usr/keylayout/imx-keypad.kl`)**:
    - **리디페이퍼 3세대**: `191 = PAGE_UP`, `192 = PAGE_DOWN`
    - **리디페이퍼 프로**: `193·194 = PAGE_UP`, `191·192 = PAGE_DOWN` (즉, `191`이 리페3에서는 이전, 리페프에서는 다음 페이지로 반대!)
    - 따라서 하드코딩하지 않고 서비스 시작 시 `/system/usr/keylayout/imx-keypad.kl`을 직접 파싱해 기기에 맞는 `PAGE_UP` / `PAGE_DOWN` 스캔코드를 자동 선택하도록 구현해야 공용으로 동작합니다.
  - 서비스 시작 시 `su` 파이프를 1회만 열어두므로 독서 중에는 슈퍼유저 팝업도 다시 뜨지 않습니다.

