# 다풀고 아이콘 매핑표 (`ICON_MAP.md`)

> 초안 생성: 2026-12-25 (피클) · 기준 `study-reward-app` `main` @ `90468c6` (**v0.10.39**)
> **이 작업은 에셋 + 매핑표만 만들었습니다 — `study-reward-app` Kotlin/저장소 수정·커밋·푸시 없음.** 인계: `@뮤즈`
> 미리보기: [`preview.html`](preview.html) · [`preview.png`](preview.png) · 전수조사: [`INVENTORY.md`](INVENTORY.md)

---

## 0. 조사 결과 요약

| 항목 | 수량 | 비고 |
|---|---:|---|
| 기호·이모지 등장 | **337곳 · 30종** | Kotlin·XML 전체 (`INVENTORY.md` §3) |
| 그중 **아이콘 후보 기호** | **66곳 · 18종** | `⏰ ▶ ◀ ⬇ ⌫ ↕ › ‹ ● ○ ★ ⚙ ✎ ① ② ③ • −` |
| 드로어블 XML | 12개 | 하단 탭 5(`ic_tab_*`) + 알림 1(`ic_stat_remaining`) + 위젯 배경 6 |
| mipmap | 12개 | 런처(적응형·원형) — 이미 **크림 원형 + 새싹 곰돌이**(규격 일치, 교체 불필요) |
| 위젯 레이아웃 / 마스코트 WebP | 2 / 5 | `widget_child`·`widget_parent`, `mascot_*` |
| **빈 라벨 버튼**(`compactButton("")`) | **2곳** | 문제 읽어주기(TTS) 자리 — `MainActivity.kt:1890`(도전 문제), `:5253`(일반 문제) |
| **앞 공백으로 시작하는 문자열** | **65곳** | 이모지가 지워진 라벨 흔적 (예: `" 보너스 주기"`, `" 펜"`, `" 일부 지우개"`, `" 부모님께 메시지"`) |
| 하단 탭 | 5종 | `home·history·reward·study·settings` — `bottomNav()` `MainActivity.kt:7400~7438` |
| **신규 아이콘 세트** | **51종 · XML 101개** | full-color 50 + 틴트 50 + 알림 실루엣 1 |

- 하단 탭은 코드에서 **`ImageView.setColorFilter(active ? COLOR_PRIMARY_DARK : COLOR_MUTED)`** 로 틴트하므로, 원형 배지를 유지하면서 틴트가 먹는 **`_tint` 변형**을 따로 만들었습니다.
- 아이콘 자산은 `res-drawable/`(평면 폴더)에 넣을 수 있게 파일명이 모두 `ic_dapulgo_*.xml` 입니다.

---

## 1. 산출물 & 규격

```
work/dapulgo-icons/
├─ res-drawable/                  ← Android res/drawable 로 그대로 복사할 XML 101개
│   ├─ ic_dapulgo_<name>.xml          (50) full-color 원형 배지 — 틴트 금지
│   ├─ ic_dapulgo_<name>_tint.xml     (50) setColorFilter 틴트 호환(연한 원 + 단색 라인)
│   └─ ic_dapulgo_stat_time.xml       (1)  상태바 알림용 흰 실루엣
├─ png/                           ← 참고용 렌더(256px 색 배지 50 + 틴트 active/inactive 128px 100 + 상태바 2)
├─ preview.html / preview.png     ← 51종 갤러리 + 하단 탭 mock (active/inactive)
├─ ICON_MAP.md                    ← 이 문서
├─ INVENTORY.md / inventory.json  ← 전수 조사 원본(스캔 결과)
├─ icon_geom.py / icon_defs.py / generate_icons.py / survey.py  ← 생성·조사 스크립트(재현용)
```

### 규격
- **24dp × 24dp**, `viewportWidth/Height = 24`, `width/height = 24dp` (모든 XML 동일)
- 라인: `strokeWidth 1.5`(본선) · `strokeLineCap/Join = round` · 단순 화살표·키패드 등은 1.7~2.4
- 뷰포트 안 모든 좌표 **1.0 ~ 23.0** (원 배지 지름 22 = `circle(12,12,11)`) — 정적 검증 스크립트로 확인
- `android:fillType="evenOdd"` 사용(기어 가운데 구멍·열쇠 고리·렌치 머리·시계바늘 뚫림) — minSdk 26이라 문제 없음

### 팔레트 (다풀고 테마·새싹 곰돌이와 조화)

| 이름 | 값 | 쓰임 |
|---|---|---|
| 배지 원 | `#FFF6EB` | 런처 배경 `ic_launcher_background` 와 동일 |
| 라인 | `#6B4A3A` | 코코아 브라운 외곽선 (달토끼 `#7A5542` 톤 맞춤) |
| 종이 | `#FFFDF9` | 카드·말풍선·시계판 |
| 코랄 | `#FF7E5F` | 테마 primary — 포인트·active 틴트(`#E85D3D`) |
| 코랄 소프트 | `#FFD3C2` | 지붕·상자·강조 채움 |
| 민트 / 민트 소프트 | `#2FBFA5` / `#C9EFE7` | 성공·허용·이월 |
| 버터 | `#F9DE8B` | 별·잠금·트로피·헤더 |
| 핑크 소프트 | `#FFE0E4` | 벌점·하트·지우개 |
| 코코아 소프트 | `#EBD9CC` | 톱니·렌치·문 |
| 하늘 소프트 | `#CBE4FF` | 지우개 끝·테마 점 |
| 위험(포인트) | `#DC4C4C` / `#E85D3D` | 벌점 빼기 |

### 두 가지 변형 — 꼭 구분해서 쓰기
| 변형 | 파일 | 특징 | 쓰는 곳 |
|---|---|---|---|
| **color** | `ic_dapulgo_<name>.xml` | 크림 원 + 코코아 라인 + 파스텔 채움 | 틴트하지 않는 ImageView (설정 행 아이콘, 카드, 빈 상태, 버튼 앞) |
| **tint** | `ic_dapulgo_<name>_tint.xml` | 전부 `#FF000000` + 알파만: 배지 원 14% · 채움 10~58% · 라인 100% → `setColorFilter` 하면 **연한 원 배지 + 단색 라인** | `setColorFilter(tint)` 하는 곳(하단 탭), active/inactive 색을 바꿔야 하는 곳 |
| **single** | `ic_dapulgo_stat_time.xml` | 흰 실루엣(알파만) | 상태바 알림 `setSmallIcon` |

> ⚠️ color 변형에 `setColorFilter`를 걸면 배지·채움·라인이 전부 한 색 실루엣으로 덮입니다. 틴트가 필요하면 `_tint`를 쓰세요.
> 틴트 색 제안: active `#E85D3D`(`COLOR_PRIMARY_DARK`) · inactive `#8A7F76`(`COLOR_MUTED`) — 현재 `bottomNav()` 값 그대로.

### 하단 탭 교체 예 (기존 코드 구조 그대로)
```kotlin
// MainActivity.kt bottomNav() — Tab(..., R.drawable.ic_tab_home) → 아래처럼 교체
Tab("home", "홈", R.drawable.ic_dapulgo_home_tint) { ... }
Tab("history", "이력", R.drawable.ic_dapulgo_history_tint) { ... }
Tab("reward", "보상", R.drawable.ic_dapulgo_reward_tint) { ... }
Tab("study", "문제풀기", R.drawable.ic_dapulgo_study_tint) { ... }
Tab("settings", "설정", R.drawable.ic_dapulgo_settings_tint) { ... }
```
`ImageView` 크기는 지금 `dp(22)` → 24dp 권장(아이콘 뷰포트가 24dp라 22dp면 0.92배, 배지 원이 약간 작게 보임).

### 설정 행·버튼에 아이콘 붙이는 예
```kotlin
// settingsRow(...) 왼쪽에 24dp ImageView (color 변형, 틴트 없음)
row.addView(ImageView(this).apply {
    setImageResource(R.drawable.ic_dapulgo_pairing)
    layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(8) }
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
})
```
- **TTS 빈 버튼(2곳)** `compactButton("", heightDp = 40) { speak(question) }` → `setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_dapulgo_sound_tint, …)` 또는 48dp ImageView로 교체. tint면 `setColorFilter(COLOR_PRIMARY_DARK)`.
- **알림 아이콘**: `RemainingTimeNotification.kt:40`, `TimeRequests.kt:371` `R.drawable.ic_stat_remaining` → `R.drawable.ic_dapulgo_stat_time` (흰 실루엣, 상태바가 자동 착색).
- **런처·위젯**: `mipmap-anydpi-v26/ic_launcher(.round).xml` + 새싹 곰돌이 PNG는 이미 크림 원형 배지 규격이라 **그대로 두길 권장**. 위젯의 `●` 점(`widget_parent.xml:88·117·146`, `ParentWidgetProvider.kt:131·135·138`)과 심박 점은 색을 코드로 칠하는 TextView라 유지 가능(원하면 `ic_dapulgo_radio_on_tint` 12dp로 대체).
- **체크박스/라디오 위젯**: `CheckBox`/`RadioButton` 기본 위젯을 쓰고 있어(기기 등록·자녀 선택) 이번 아이콘 세트에는 별도 체크 상태 아이콘을 넣지 않았습니다.

---

## 2. 매핑표 — 51종

기준 파일: `MainActivity.kt` (별도 표기 없으면), `LockActivity.kt`, `ParentWidgetProvider.kt` 등.

### 2-1. 하단 탭 (5)

| # | 아이콘 (파일) | 뜻 | 지금 쓰는 것 · 위치 | 적용 제안 |
|---:|---|---|---|---|
| 1 | `home` | 홈 | `ic_tab_home.xml` — `MainActivity.kt:7400`(부모)·`:7424`(자녀) | `ic_dapulgo_home_tint` (color: `ic_dapulgo_home`) |
| 2 | `history` | 이력 | `ic_tab_history.xml` — `:7403`·`:7435` | `ic_dapulgo_history_tint` |
| 3 | `reward` | 보상 | `ic_tab_reward.xml` — `:7410` | `ic_dapulgo_reward_tint` |
| 4 | `study` | 문제풀기 | `ic_tab_study.xml` — `:7425` | `ic_dapulgo_study_tint` |
| 5 | `settings` | 설정 | `ic_tab_settings.xml` — `:7417`·`:7438` | `ic_dapulgo_settings_tint` |

### 2-2. 내비게이션·액션 (10)

| # | 아이콘 | 뜻 | 지금 쓰는 기호 · 위치 | 적용 제안 |
|---:|---|---|---|---|
| 6 | `back` | 뒤로 | 헤더 `‹` `:7347`(subHeader) · `← 부모 화면으로 돌아가기` `:710` · `← 처음으로` `:872`·`:936`·`:1087`·`:1185` | 헤더는 24dp tint, 버튼은 `setCompoundDrawablesWithIntrinsicBounds(ic_dapulgo_back_tint)` |
| 7 | `chevron_right` | 다음/자세히 | `settingsRow` `›` `:8019` · `이력 보기 ›` `:3064` · `설정 변경 ›` `:3097` · `n분 ›` `:6463`·`:6470` · `끔 ›`/`미설정 ›` `:8041~8043` | 행 끝 18dp tint(`COLOR_MUTED`) 또는 문구에서 `›` 제거 |
| 8 | `play` | 시작 | `▶ 이어서 풀기` `:1659` · `▶ 문제 풀기 시작` `:4993` · `▶ 시작하기` `:5096` · `다음 문제 ▶` `:5431` | 주 버튼 아이콘 20dp (white tint 또는 color) |
| 9 | `download` | 다운로드/설치 | `⬇ 앱 업데이트 설치 허용하기` `:1155` | 버튼 앞 20dp tint |
| 10 | `backspace` | 지우기 | PIN `⌫` `:1228`·`:1240`·`:1262` · 숫자 키패드 `⌫` `:8369`·`:8387`·`:8403` · `LockActivity.kt:526`·`:563`·`:587` | 키 라벨 `⌫`을 24dp ImageView/compound drawable로 |
| 11 | `minus` | 빼기 | `−10분` `:7937` · 스테퍼 `−` `:8123` | 스테퍼 키 18dp tint |
| 12 | `plus` | 더하기/추가 | 스테퍼 `+` `:8127` · `+ 아이 추가` `:3881`·`:2776` | `+ 아이 추가` → `add_child`와 함께 쓰거나 plus 18dp |
| 13 | `help` | 도움말 | `?` helpIcon `:3688` (24dp 원형 TextView) | 24dp `ic_dapulgo_help` (color) 또는 tint |
| 14 | `scroll` | 스크롤 | `↕\n스\n크\n롤` 레일 `:8252` | 36dp 레일 안 20dp tint(아이콘 + 작은 세로 라벨) |
| 15 | `calendar` | 날짜/요일 | 이력 날짜 이동 바 `:1724~1810` · 요일별 기본 시간 `:6463` · 날짜를 눌러 달력 | 날짜 바 가운데 20dp, 요일 행 왼쪽 20dp |

### 2-3. 학습·보상 (13)

| # | 아이콘 | 뜻 | 지금 쓰는 기호 · 위치 | 적용 제안 |
|---:|---|---|---|---|
| 16 | `time` | 남은 시간 | `⏰` `:1112`(온보딩 안내) · `:1474`(자녀 홈) · `:2956`(부모 홈) · `:5738`(결과) | 카드 제목 앞 22dp color; 문자열에서 `⏰ ` 제거 |
| 17 | `bonus` | 보너스 | ` 보너스 주기` `:3012`·`:2649` · 보너스 내역 (`bonusBreakdownText`) | 버튼/카드 아이콘 22~24dp color |
| 18 | `penalty` | 벌점 | `기본 시간 벌점` `:3669` · 이력 `벌점` 배지 `:3583` · `내일 이월 벌점` | 버튼 앞 20dp color / 배지 16dp |
| 19 | `challenge` | 도전 문제 | ` 도전 문제` `:1870`(헤더)·`:5855~5858`(버튼) · ` 도전문제` 배지 `:3573` · ` 도전 성공!` `:2072` | 헤더·버튼 22~26dp color, 배지 16dp |
| 20 | `notification` | 알림 | ` 알림 허용하기` `:1141` · 권한 안내 `:1128` | 버튼 앞 20dp tint/color |
| 21 | `sound` | 소리/읽어주기 | **빈 라벨 버튼** `:1890`·`:5253` (`문제 읽어주기` contentDescription `:1894`·`:5257`) | `ic_dapulgo_sound_tint` 24dp (버튼이 48dp라 딱 맞음) |
| 22 | `keypad` | 숫자 키패드 | `numericKeypad()` `:8360~` · `답을 입력해요` `:1948`·`:5357` | 안내 제목/힌트용 20dp(color), 키 자체는 숫자 유지 |
| 23 | `star` | 스페셜 보너스 | `100점이면 최대 +n분` `:2402` · `스페셜 +n분` `:2414`·`:2499` · `:5772` | 문장 앞 18dp color (★ 대체) |
| 24 | `pen` | 펜 | `" 펜"` `:8275` (앞 공백) | 풀이노트 도구 버튼 18dp tint |
| 25 | `eraser` | 지우개 | `" 일부 지우개"` `:8281` | 풀이노트 도구 버튼 18dp tint |
| 26 | `trash` | 전체 지우기 | `전체 지우기` `:8290` · 연결 해제·삭제 `:6091~` | 도구 버튼 18dp tint (파괴적 동작은 danger 색) |
| 27 | `radio_on` | 선택됨 | 테마 선택 `● ` `:291` · 고른 보기 `" $choice"` `:7777` · 페이지 점 `●` `:2802` · 자녀 색 점 `●` `:1337`·`:7192`·`:7240` · 위젯 `●` `ParentWidgetProvider.kt:131`·`:135`·`:138` | 테마·보기 카드 20dp; 페이지 점은 14dp `radio_on`/`radio_off`(지금 색은 코드에서 칠함) |
| 28 | `radio_off` | 선택 안 됨 | 테마 선택 `○ ` `:291` · 페이지 점 `○` `:2802` · 보기 `○  $choice` `:7777` | 위와 동일 |
| — | `check` → 50번 | 정답/완료 | `처음에 맞혔어요` `:5799` · `도전 성공!` `:2072` · 위젯 `모두 완료` | 2-6 표 참고 |

> **참고 — 번호 기호 ①②③**(`MainActivity.kt:6690~6705`, 보상 방식 3택): 문장 안 번호라 아이콘으로 대체하지 않고 그대로 두는 걸 권장. 원하면 `policy` 아이콘과 함께 단계 배지로 쓸 수 있게 같은 규격으로 추가 제작 가능.
> **`•` 불릿**(`:4266` 등)은 목록 기호라 그대로 유지.

### 2-4. 잠금·감시 (4)

| # | 아이콘 | 뜻 | 지금 쓰는 곳 · 위치 | 적용 제안 |
|---:|---|---|---|---|
| 29 | `lock` | 잠금 | 잠금 화면(`LockActivity`), `잠금 화면 미리보기` `:1700`, 잠금 상태 | 잠금 화면·미리보기 행 22~24dp color |
| 30 | `deletion_protect` | 앱 삭제 방지 | `앱 삭제 방지가 꺼져 있어요` `:1597` · `앱 삭제 방지` `:7146` · `삭제 방지 켜기` `:7162` | 카드 제목 24dp color |
| 31 | `warning` | 이상 의심/확인할 일 | `확인할 일` `:3120` · `이상 의심 n건 확인` `:3122` · 로그 무결성 실패(`GuardSettingsActivity.kt:149`) | 섹션·버튼 20dp color |
| 32 | `heartbeat` | 생존 확인 | `생존 확인 주기` `:4107` · 심박 상태 `:3145~3147` | 개발자 설정 카드 20dp color |

### 2-5. 가족·페어링 (9)

| # | 아이콘 | 뜻 | 지금 쓰는 곳 · 위치 | 적용 제안 |
|---:|---|---|---|---|
| 33 | `pairing` | 페어링 | `자녀 기기 페어링` `:3796`·`:4525` · `페어링 다시 요청하기` `:1709` · `페어링 코드 받기` `:855` | 행·헤더 24dp color |
| 34 | `device` | 기기 | `기기 관리` `:3835` · `기기·페어링` `:6030` · `새 기기 등록` `:6122` · 기기 카드 `:6090` | 행·카드 24dp color |
| 35 | `device_apps` | 허용 앱/기기별 설정 | `기기별 설정 · 허용 앱` `:6100` · `허용 앱` `:6207` · `허용된 앱` `LockActivity.kt:195` | 20~24dp color |
| 36 | `family` | 가족 | `가족 만들기` `:3788` · `가족 정보` 섹션 · `가족에 가입 요청하기 (배우자)` `:3826` | 섹션·행 24dp color |
| 37 | `add_child` | 자녀 추가 | `+ 아이 추가` `:3881`·`:2776` | 행 왼쪽 24dp color (`+` 제거) |
| 38 | `spouse` | 배우자(공동 부모) | `배우자(공동 부모) 추가 승인` `:3809` | 행 24dp color |
| 39 | `message` | 부모님께 메시지 | `" 부모님께 메시지"` `:1630` · `" 부모님께 메시지 보내기"` `LockActivity.kt:449` | 버튼 18~20dp tint |
| 40 | `time_request` | 시간 요청 | `부모님께 시간 요청하기` `LockActivity.kt:205`·`:425` · 시간 요청 카드 `:2616` | 버튼·카드 22dp color |
| 41 | `pin` | 부모 PIN | `부모 PIN 변경` `:3944` · `부모 PIN 설정하기/다시 설정` `:988` | 행 22dp color |

### 2-6. 설정 (8)

| # | 아이콘 | 뜻 | 지금 쓰는 곳 · 위치 | 적용 제안 |
|---:|---|---|---|---|
| 42 | `theme` | 테마 | `테마 바꾸기` `:1684` · `테마` `:3921` | 행 22dp color |
| 43 | `policy` | 정책/보상 설정 | `보상 설정 현황` `:3072` · `보상 방식·값 설정` `:6530` · `정책 저장` | 카드 제목·버튼 22dp color |
| 44 | `carryover` | 이월 | `지난번 남은 시간 이월` `:6478` · `오늘로` `:1810` | 섹션 20dp color |
| 45 | `developer` | 개발자 설정/진단 | `개발자 설정` `:3981`·`:4012` · `동기화` `:4024` | 행 22dp color |
| 46 | `sync` | 동기화 | `지금 동기화` `:4061` · 동기화 상태 | 버튼 20dp tint/color |
| 47 | `update` | 업데이트 | `업데이트 확인` `:3941` · `업데이트 확인` 버튼 `:4978` | 행·버튼 20dp color |
| 48 | `logout` | 로그아웃 | `구글 로그아웃` `:3993` | 행 22dp danger 색 가능(틴트 변형에 `COLOR_DANGER`) |
| 49 | `role_switch` | 기기 역할 전환 | `기기 역할 전환` `:3947` | 행 22dp color |

### 2-7. 상태·알림 (2)

| # | 아이콘 | 뜻 | 지금 쓰는 곳 · 위치 | 적용 제안 |
|---:|---|---|---|---|
| 50 | `check` | 정답/완료 | `처음에 맞혔어요` `:5799` · `도전 성공!` `:2072` · 위젯 `모두 완료` `ParentWidgetProvider.kt:191` | 결과 카드·배지 18~22dp color |
| 51 | `stat_time` | 알림 상태바(남은 시간) | `ic_stat_remaining.xml` — `RemainingTimeNotification.kt:40` · `TimeRequests.kt:371` | `setSmallIcon(R.drawable.ic_dapulgo_stat_time)` (흰 실루엣, `_tint` 없음) |

---

## 3. 기호 → 아이콘 치환표 (남아 있는 18종)

| 지금 기호 | 횟수 | 치환 아이콘 | 비고 |
|---|---:|---|---|
| `⏰` | 4 | `time` | `:1112`·`:1474`·`:2956`·`:5738` |
| `▶` | 7 | `play` (앞) / `chevron_right` (뒤) | `:1659`·`:4993`·`:5096`·`:5431`, 날짜 바 `:1803` |
| `◀` | 3 | `back` | 날짜 바 `:1753`, 안내 `:2126` |
| `⬇` | 1 | `download` | `:1155` |
| `⌫` | 9 | `backspace` | `:1228`·`:1240`·`:1262`·`:8369`·`:8387`·`:8403` · `LockActivity.kt:526`·`:563`·`:587` |
| `↕` | 1 | `scroll` | `:8252` |
| `›` | 8 | `chevron_right` | `:3064`·`:3097`·`:6463`·`:6470`·`:8019`·`:8041~8043` |
| `‹` | 3 | `back` | `:7347` (주석 2곳) |
| `●` | 13 | `radio_on` (선택) · 색 점은 유지 가능 | `:291`·`:1337`·`:2802`·`:6165`·`:7192`·`:7240` · 위젯 3곳 |
| `○` | 3 | `radio_off` | `:291`·`:2802`·`:7777` |
| `★` | 1 | `star` | `ReleaseNotes.kt:54` (옛 릴리즈 노트 문구 — 그대로 둬도 됨) |
| `⚙` | 1 | `settings` | `ReleaseNotes.kt:54` |
| `✎` | 1 | `study` | `ReleaseNotes.kt:54` |
| `① ② ③` | 7 | (유지) | 보상 방식 번호 — `:6690~6705` |
| `•` | 1 | (유지) | 목록 불릿 `:4266` |
| `−` | 3 | `minus` | `:7937`·`:8123` (`ProblemReadingSettings.kt:49`는 TTS용 빼기 치환 문자열) |
| `?` | 1 | `help` | 도움말 아이콘 `:3688` (기호 아님, TextView) |

**빈 라벨 버튼** `compactButton("")` 2곳(`:1890`, `:5253`) = **문제 읽어주기(TTS)** → `sound` 아이콘.

---

## 4. `@뮤즈` 인계 체크리스트

1. `work/dapulgo-icons/res-drawable/*.xml` 101개를 `app/src/main/res/drawable/`로 복사 (파일명 그대로 → `R.drawable.ic_dapulgo_*`).
2. `MainActivity.kt` `bottomNav()`의 `ic_tab_*` 5개 → `ic_dapulgo_*_tint` 로 치환 (틴트 로직 그대로, 아이콘 크기 `dp(22)` → `dp(24)` 권장).
3. 알림 `ic_stat_remaining` → `ic_dapulgo_stat_time` (2곳: `RemainingTimeNotification.kt:40`, `TimeRequests.kt:371`).
4. TTS 빈 버튼 2곳에 `ic_dapulgo_sound_tint` 적용.
5. 설정 행·카드 아이콘은 **color 변형**(`ic_dapulgo_<name>.xml`)을 24dp ImageView로; 버튼 앞 등 틴트가 필요하면 `_tint`만.
6. 기존 `ic_tab_*.xml`·`ic_stat_remaining.xml`은 되돌리기 쉽게 한 묶음에서만 교체·삭제. `preview.png`/`ICON_MAP.md`로 실제 화면 대조.
7. 릴리즈 노트에 "다풀고 전체 아이콘 원형 배지 리디자인" 한 줄 추가 (다음 버전 묶음).
8. 이번 피클 작업은 **에셋·매핑표만** — 저장소 커밋·푸시·Firebase 변경 없음. `v0.10.39` 테스트(콘텐츠와 무관)에 영향 없음.

---

## 5. 검증 기록
- XML 101개: ElementTree 파싱 OK, 모든 `<path>`에 `pathData` 존재, 아크 플래그(0/1) 유효, 좌표 범위 1.0~23.0 (뷰포트 24 안), `width/height=24dp`·`viewport=24`.
- `preview.html`: 같은 pathData로 SVG 인라인 렌더(색 변형·틴트 active/inactive·하단 탭 mock).
- `preview.png`: PIL 슈퍼샘플 렌더 1560×2104 — 51종 그리드 + 탭 mock.
- 재현: `python3 work/dapulgo-icons/survey.py` → `python3 work/dapulgo-icons/generate_icons.py`.
