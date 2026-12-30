# 어시스티브 터치 (Assistive Touch)

안드로이드용 **네이티브 Kotlin 어시스티브 터치** 앱입니다.
화면 가장자리에 떠 있는 동그란 플로팅 버튼 하나로 **홈으로 가기 · 최근 앱 · 화면 캡처**(필수)와
**뒤로가기 · 알림창 · 화면 잠금**(보너스)을 실행합니다.

- 패키지명: `com.modeline.assistivetouch`
- 지원 버전: Android 9.0 (API 28) 이상, `compileSdk/targetSdk = 34`
- UI: 순수 Android Views + Material Components (외부 라이브러리 최소화)

## 주요 기능

### 플로팅 버튼
- 드래그로 이동, 손을 떼면 좌/우 화면 가장자리로 부드럽게 스냅
- 유휴 시 반투명(딤 처리), 위치를 `SharedPreferences`에 저장해 다시 켜도 같은 자리
- 크기: 작게 44dp / 보통 54dp / 크게 64dp
- 투명도: 30% ~ 100% 슬라이더로 조절 (실시간 반영)

### 제스처 커스터마이징 (3가지 제스처 × 8가지 동작)

| 제스처 | 기본값 | 판정 |
|---|---|---|
| 한 번 터치 | 홈으로 가기 | 250ms 안에 두 번째 탭이 없으면 실행 |
| 두 번 터치 | 화면 캡처 | 250ms 안에 두 번째 탭이 오면 즉시 실행 |
| 길게 누르기 | 퀵 패널 열기 | 약 450ms 누르면 진동(햅틱) 후 실행 |

선택 가능한 동작: `퀵 패널 열기`, `홈`, `최근 앱(이전 앱)`, `캡처`, `뒤로가기`, `알림창`, `화면 잠금`, `없음`

- `touchSlop`을 넘겨 드래그하면 탭/롱프레스 예약이 모두 취소됩니다.
- 두 번 터치가 **`없음`**으로 설정되면 한 번 터치가 지연 없이 즉시 실행됩니다.
- 길게 누르기로 퀵 패널을 연 뒤 손을 떼도 싱글 탭이 중복 실행되지 않습니다.

### 2×3 퀵 패널
- 어두운 반투명 카드 + 흐린 배경(바깥 터치 시 닫힘)
- 1행: 홈 · 최근 앱 · 캡처 / 2행: 뒤로가기 · 알림창 · 화면 잠금

### 화면 캡처 디테일
- 퀵 패널이 열려 있으면 먼저 닫고 `220ms` 뒤 캡처합니다.
- 캡처 직전 플로팅 버튼 자체를 잠깐 숨겼다(`View.INVISIBLE`)가 `350ms` 후 복원해
  스크린샷에 동그라미 버튼과 퀵 패널이 찍히지 않습니다.

### 메인 화면 (한국어 다크 UI)
1. `다른 앱 위에 표시` 권한 상태(`허용됨` / `필요`) + 설정 바로 열기
2. `접근성 서비스` 상태(`켜짐` / `꺼짐`) + 설정 바로 열기
3. `플로팅 버튼 켜기` 스위치
4. 버튼 크기 선택(작게 44 / 보통 54 / 크게 64) + 투명도 슬라이더
5. 제스처 설정 카드(한 번 터치 / 두 번 터치 / 길게 누르기 드롭다운)

## 프로젝트 구조

```
assistive-touch/
├── .github/workflows/build-apk.yml      # GitHub Actions: assembleDebug → Artifact 업로드
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
├── .gitignore
├── README.md
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/modeline/assistivetouch/
        │   ├── MainActivity.kt
        │   ├── OverlayService.kt            # 플로팅 버튼·제스처·퀵 패널·캡처
        │   ├── TouchAccessibilityService.kt # performGlobalAction 싱글톤(instance)
        │   └── Prefs.kt                     # SharedPreferences 키·GestureAction enum
        └── res/
            ├── drawable/                    # 벡터 아이콘 7종 + 상태 배지·드롭다운 배경 + 런처 전경
            ├── layout/activity_main.xml, item_spinner_selected.xml, item_spinner_dropdown.xml
            ├── mipmap-anydpi-v26/ic_launcher(.round).xml  # 적응형 동심원 런처 아이콘
            ├── values/strings.xml, colors.xml, themes.xml
            └── xml/accessibility_service_config.xml
```

## 빌드 방법

### 1) GitHub Actions (자동)
`main` 브랜치에 push 하거나 Actions 탭에서 **Build Debug APK** 를 수동 실행(`workflow_dispatch`)하면 됩니다.

- JDK 17 + `gradle/actions/setup-gradle@v4` (`gradle-version: '8.9'`)로 Gradle 8.9를 설치한 뒤
  `gradle assembleDebug` 실행 → `app/build/outputs/apk/debug/app-debug.apk`
- 결과물은 Artifact **`assistive-touch-apk`** 로 업로드 (Actions 실행 페이지 하단 → Artifacts → 다운로드 후 압축 해제하면 APK)
- Release 생성은 사용하지 않고 `actions/upload-artifact@v4` 만 사용하므로 권한 이슈가 없습니다.

### 2) 로컬 빌드
```bash
# JDK 17, Gradle 8.9 필요 (Android SDK Platform 34 / Build-Tools 설치)
gradle assembleDebug
# 산출물: app/build/outputs/apk/debug/app-debug.apk
```
> 이 저장소에는 바이너리 `gradle-wrapper.jar` 가 포함되어 있지 않습니다.
> 필요하면 로컬에서 `gradle wrapper --gradle-version 8.9` 로 래퍼를 생성하세요.

### 버전 조합
| 항목 | 버전 |
|---|---|
| AGP | 8.6.1 |
| Kotlin | 1.9.24 |
| Gradle | 8.9 |
| JDK | 17 |
| androidx.core:core-ktx | 1.13.1 |
| androidx.appcompat:appcompat | 1.7.0 |
| com.google.android.material:material | 1.12.0 |

## 설치 및 사용 순서

1. `app-debug.apk` 를 휴대폰에 설치합니다. (출처를 알 수 없는 앱 설치 허용 필요)
2. 앱을 열고 **다른 앱 위에 표시 → 설정 열기** → `어시스티브 터치` 허용
3. **접근성 서비스 → 설정 열기** → 설치된 서비스(또는 접근성) → `어시스티브 터치` 켜기
4. **플로팅 버튼 켜기** 스위치를 켭니다. (Android 13+ 는 알림 권한을 묻고, 허용하지 않아도 동작)
5. 화면 가장자리의 동그란 버튼을 드래그해 옮기고, 한 번 터치=홈 / 두 번 터치=캡처 / 길게 누르기=퀵 패널(기본값)을 사용합니다.
6. 원하면 메인 화면의 **제스처 설정**에서 세 제스처의 동작을 바꿀 수 있습니다.

## Android 14(API 34) 대응
- `OverlayService` 는 `android:foregroundServiceType="specialUse"` +
  `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="Assistive touch floating button overlay" />`
- `FOREGROUND_SERVICE_SPECIAL_USE` / `FOREGROUND_SERVICE` / `POST_NOTIFICATIONS` 권한 선언
- `POST_NOTIFICATIONS` 는 런타임 요청하되 거부해도 서비스는 정상 동작

## 권한 설명
- `SYSTEM_ALERT_WINDOW` (다른 앱 위에 표시): 화면 위 플로팅 버튼·퀵 패널 표시
- `BIND_ACCESSIBILITY_SERVICE` (접근성 서비스): `performGlobalAction` 으로 홈·최근 앱·뒤로가기·알림창·화면 잠금·화면 캡처 실행
  - `canRetrieveWindowContent="false"` — 화면 내용은 읽지 않습니다.
- `POST_NOTIFICATIONS`: 포그라운드 서비스 실행 중 알림 표시(선택)
