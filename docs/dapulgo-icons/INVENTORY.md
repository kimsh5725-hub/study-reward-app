# 다풀고 아이콘 전수 조사 (읽기 전용 스캔)

- 대상: `study-reward-review` `main` @ `90468c6` (2026-12-25 01:57:55 +0900 fix: v0.10.39 P0 시간 차감·초 단위 표시·알림 즉시 게시·벌점 동기화·보상설정 draft 보존) · versionName `0.10.39`
- 스캔 시각: 2026-12-25 (스크립트: `work/dapulgo-icons/survey.py`)
- 결과: 기호/이모지 등장 **337곳 · 30종** (그중 아이콘 후보 **66곳 · 18종**), 드로어블 XML 12개, mipmap 12개, 빈 라벨 버튼 2곳, 앞 공백 문자열(이모지 제거 흔적) 65곳

## 1. 하단 탭 (5종, 벡터 드로어블 · `setColorFilter` 틴트)

| 탭 | 위치 | 현재 리소스 | 상태 |
|---|---|---|---|
| 홈 `home` | `MainActivity.kt` bottomNav (부모·자녀 공용) | `ic_tab_home.xml` | 흰 24dp 단색 집 실루엣, active=`COLOR_PRIMARY_DARK`·inactive=`COLOR_MUTED` 틴트 |
| 이력 `history` | 부모·자녀 | `ic_tab_history.xml` | 목록 3줄 실루엣 |
| 보상 `reward` | 부모 전용 | `ic_tab_reward.xml` | 하트 실루엣 |
| 문제풀기 `study` | 자녀 전용 | `ic_tab_study.xml` | 연필 실루엣 |
| 설정 `settings` | 부모·자녀 | `ic_tab_settings.xml` | 슬라이더 실루엣 |

참조 위치: `MainActivity.kt:7400`, `MainActivity.kt:7424`, `MainActivity.kt:7403`, `MainActivity.kt:7435`, `MainActivity.kt:7410`, `MainActivity.kt:7425`, `MainActivity.kt:7417`, `MainActivity.kt:7438`

## 2. 드로어블/런처/위젯/알림 자산

| 자산 | 경로 | 쓰임 |
|---|---|---|
| 하단 탭 5종 | `res/drawable/ic_tab_*.xml` | 위 1번 |
| 알림 작은 아이콘 | `res/drawable/ic_stat_remaining.xml` | 남은 시간 진행 알림(상태바, 흰 실루엣) — `RemainingTimeNotification.kt`·`TimeRequests.kt` |
| 런처(적응형) | `res/mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml` | 배경 `@color/ic_launcher_background`(#FFF6EB) + `ic_launcher_foreground` PNG(새싹 곰돌이) |
| 런처 PNG | `res/mipmap-*/ic_launcher.png`, `ic_launcher_round.png`, `drawable-*/ic_launcher_foreground.png` | 5밀도 세트 — 이미 크림 원형 + 새싹 곰돌이(원형 규격 일치) |
| 마스코트 | `res/drawable-nodpi/mascot_default/cheer/happy/retry.webp`, `mascot_lock_lying_anim.webp` | 빈 상태·홈 히어로·결과·잠금 화면 |
| 위젯(자녀) | `res/layout/widget_child.xml` + `ChildWidgetProvider.kt` | 마스코트 `mascot_default`/`mascot_cheer` 56dp + '문제 풀기' 버튼 |
| 위젯(부모) | `res/layout/widget_parent.xml` + `ParentWidgetProvider.kt` | 마스코트 36dp + 자녀별 `●` 점 3개(심박 점 색) |
| 위젯 배경 | `res/drawable/widget_*.xml` | 카드/칩/버튼 모양(아이콘 아님) |

## 3. 남아 있는 기호·이모지 문자 (전수)

### 3-1. 아이콘 후보 기호 (그림처럼 쓰는 문자)

| 기호 | 코드 | 횟수 | 위치(파일:줄) | 용도 |
|---|---|---|---|---|
| `●` | U+25CF BLACK CIRCLE | 13 | `MainActivity.kt:291`, `MainActivity.kt:1337`, `MainActivity.kt:2802`, `MainActivity.kt:6165`, `MainActivity.kt:7190`, `MainActivity.kt:7192`, `MainActivity.kt:7240`, `ParentWidgetProvider.kt:131`, `ParentWidgetProvider.kt:135`, `ParentWidgetProvider.kt:138… | |
| `⌫` | U+232B ERASE TO THE LEFT | 9 | `MainActivity.kt:1228`, `MainActivity.kt:1240`, `MainActivity.kt:1262`, `MainActivity.kt:8369`, `MainActivity.kt:8387`, `MainActivity.kt:8403`, `LockActivity.kt:526`, `LockActivity.kt:563`, `LockActivity.kt:587` | |
| `›` | U+203A SINGLE RIGHT-POINTING ANGLE QUOTATION MARK | 8 | `MainActivity.kt:3064`, `MainActivity.kt:3097`, `MainActivity.kt:6463`, `MainActivity.kt:6470`, `MainActivity.kt:8019`, `MainActivity.kt:8041`, `MainActivity.kt:8042`, `MainActivity.kt:8043` | |
| `▶` | U+25B6 BLACK RIGHT-POINTING TRIANGLE | 7 | `MainActivity.kt:1659`, `MainActivity.kt:1724`, `MainActivity.kt:1803`, `MainActivity.kt:2126`, `MainActivity.kt:4993`, `MainActivity.kt:5096`, `MainActivity.kt:5431` | |
| `⏰` | U+23F0 ALARM CLOCK | 4 | `MainActivity.kt:1112`, `MainActivity.kt:1474`, `MainActivity.kt:2956`, `MainActivity.kt:5738` | |
| `○` | U+25CB WHITE CIRCLE | 3 | `MainActivity.kt:291`, `MainActivity.kt:2802`, `MainActivity.kt:7777` | |
| `‹` | U+2039 SINGLE LEFT-POINTING ANGLE QUOTATION MARK | 3 | `MainActivity.kt:572`, `MainActivity.kt:7338`, `MainActivity.kt:7347` | |
| `◀` | U+25C0 BLACK LEFT-POINTING TRIANGLE | 3 | `MainActivity.kt:1724`, `MainActivity.kt:1753`, `MainActivity.kt:2126` | |
| `①` | U+2460 CIRCLED DIGIT ONE | 3 | `MainActivity.kt:6690`, `MainActivity.kt:6698`, `MainActivity.kt:6703` | |
| `−` | U+2212 MINUS SIGN | 3 | `MainActivity.kt:7937`, `MainActivity.kt:8123`, `ProblemReadingSettings.kt:49` | |
| `②` | U+2461 CIRCLED DIGIT TWO | 2 | `MainActivity.kt:6690`, `MainActivity.kt:6704` | |
| `③` | U+2462 CIRCLED DIGIT THREE | 2 | `MainActivity.kt:6691`, `MainActivity.kt:6705` | |
| `⬇` | U+2B07 DOWNWARDS BLACK ARROW | 1 | `MainActivity.kt:1155` | |
| `•` | U+2022 BULLET | 1 | `MainActivity.kt:4266` | |
| `↕` | U+2195 UP DOWN ARROW | 1 | `MainActivity.kt:8252` | |
| `★` | U+2605 BLACK STAR | 1 | `ReleaseNotes.kt:54` | |
| `⚙` | U+2699 GEAR | 1 | `ReleaseNotes.kt:54` | |
| `✎` | U+270E LOWER RIGHT PENCIL | 1 | `ReleaseNotes.kt:54` | |

### 3-2. 아이콘 후보별 상세 (스니펫)

#### `●` (U+25CF BLACK CIRCLE) — 13곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:291` — `(if (it == current) "● " else "○ ") + it.label + "\n" + it.description`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1337` — `layout.addView(primaryButton("● ${child.name} · ${child.gradeLabel}") {`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:2802` — `if (i == index) "●" else "○", 11f,`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:6165` — `text = "● ${child.name}"; textSize = 17f; tag = child.id; minHeight = dp(52)`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:7190` — `/** "● 이름 · …" with the dot in the child's profile colour. */`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:7192` — `text("● $label", size, COLOR_INK, bold = true).apply {`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:7240` — `val dot = SpannableString("● ${colorLabel(value)}")`
- `app/src/main/java/com/kimsh5725/studyreward/widget/ParentWidgetProvider.kt:131` — `1 -> "● ${row.name} · 남은 시간 " +`
- `app/src/main/java/com/kimsh5725/studyreward/widget/ParentWidgetProvider.kt:135` — `2 -> "● ${row.name} · " +`
- `app/src/main/java/com/kimsh5725/studyreward/widget/ParentWidgetProvider.kt:138` — `else -> "● ${row.name} · " +`
- `app/src/main/res/layout/widget_parent.xml:88` — `android:text="●"`
- `app/src/main/res/layout/widget_parent.xml:117` — `android:text="●"`
- `app/src/main/res/layout/widget_parent.xml:146` — `android:text="●"`

#### `⌫` (U+232B ERASE TO THE LEFT) — 9곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1228` — `key == "⌫" -> pin = pin.dropLast(1)`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1240` — `listOf("7", "8", "9"), listOf("취소", "0", "⌫"),`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1262` — `"취소" -> COLOR_MUTED; "⌫" -> COLOR_PRIMARY_DARK; else -> COLOR_INK`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:8369` — `listOf(".", "0", "⌫"),`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:8387` — `setTextColor(if (key == "⌫") COLOR_PRIMARY_DARK else COLOR_INK)`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:8403` — `key == "⌫" -> current.dropLast(1)`
- `app/src/main/java/com/kimsh5725/studyreward/guard/LockActivity.kt:526` — `key == "⌫" -> pin = pin.dropLast(1)`
- `app/src/main/java/com/kimsh5725/studyreward/guard/LockActivity.kt:563` — `listOf("7", "8", "9"), listOf("취소", "0", "⌫"),`
- `app/src/main/java/com/kimsh5725/studyreward/guard/LockActivity.kt:587` — `"취소" -> MUTED; "⌫" -> CORAL_DARK; else -> INK`

#### `›` (U+203A SINGLE RIGHT-POINTING ANGLE QUOTATION MARK) — 8곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:3064` — `historyBox.addView(secondaryButton("이력 보기 ›") {`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:3097` — `secondaryButton("설정 변경 ›") {`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:6463` — `"${weekdayValues[index]}분 ›", 16f, COLOR_PRIMARY_DARK, bold = true,`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:6470` — `weekdayValueViews[index].text = "${picked}분 ›"`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:8019` — `row.addView(text("›", 18f, COLOR_MUTED, bold = true))`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:8041` — `current.isEmpty() && allowOff -> "끔 ›"`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:8042` — `current.isEmpty() -> "미설정 ›"`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:8043` — `else -> "$current$suffix ›"`

#### `▶` (U+25B6 BLACK RIGHT-POINTING TRIANGLE) — 7곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1659` — `"▶  이어서 풀기 (${draft.progressLabel})",`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1724` — `/** 이력 날짜 이동 바: ◀ 전날 · 날짜(누르면 달력) · 다음날 ▶ · 오늘로 · 전체/날짜별. */`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1803` — `btn("다음날 ▶", 1f) { onPick(shift(1), false) }.apply {`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:2126` — `else "이 날짜에는 푼 기록이 없어요. ◀ ▶ 로 날짜를 옮겨 보세요.",`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:4993` — `primaryButton("▶  문제 풀기 시작") { startQuiz() }`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:5096` — `primaryButton("▶  시작하기") { startQuiz() },`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:5431` — `val next = primaryButton(if (last) " 제출하기" else "다음 문제  ▶") {`

#### `⏰` (U+23F0 ALARM CLOCK) — 4곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1112` — `"⏰ 시간이 다 되면 잠금 화면이 나와요. 문제를 더 풀거나 부모님께 메시지로 부탁할 수 있어요.",`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1474` — `text("⏰ 남은 시간", 16f, COLOR_INK, bold = true).apply {`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:2956` — `text("⏰ 오늘 남은 시간", 15f, COLOR_INK, bold = true, center = true)`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:5738` — `text("⏰ 보상 시간 +${rewardMinutes}분", 30f, COLOR_ACCENT_INK, bold = true, center = true)`

#### `○` (U+25CB WHITE CIRCLE) — 3곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:291` — `(if (it == current) "● " else "○ ") + it.label + "\n" + it.description`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:2802` — `if (i == index) "●" else "○", 11f,`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:7777` — `view.text = if (selected) " $choice" else "○  $choice"`

#### `‹` (U+2039 SINGLE LEFT-POINTING ANGLE QUOTATION MARK) — 3곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:572` — `/** System Back and the on-screen ‹ header share this path. */`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:7338` — `/** ‹ + centred title header for detail screens (mockup 구성). */`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:7347` — `text("‹", 30f, COLOR_INK, bold = true, center = true).apply {`

#### `◀` (U+25C0 BLACK LEFT-POINTING TRIANGLE) — 3곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1724` — `/** 이력 날짜 이동 바: ◀ 전날 · 날짜(누르면 달력) · 다음날 ▶ · 오늘로 · 전체/날짜별. */`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1753` — `bar.addView(btn("◀ 전날", 1f) { onPick(shift(-1), false) })`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:2126` — `else "이 날짜에는 푼 기록이 없어요. ◀ ▶ 로 날짜를 옮겨 보세요.",`

#### `①` (U+2460 CIRCLED DIGIT ONE) — 3곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:6690` — `"① 점수 비례: 점수만큼 시간. ② 최소 점수: 기준을 넘기면 정해진 시간. " +`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:6698` — `// a saved MIXED_LONGEST falls back to ①. Checking goes through`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:6703` — `RewardCalculator.RewardMode.PER_POINT to "① 점수 비례 시간 (1점당 몇 분)",`

#### `−` (U+2212 MINUS SIGN) — 3곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:7937` — `compactButton("−10분", heightDp = 40) {`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:8123` — `row.addView(compactButton("−", heightDp = 34) {`
- `app/src/main/java/com/kimsh5725/studyreward/domain/ProblemReadingSettings.kt:49` — `.replace("−", " 빼기 ")`

#### `②` (U+2461 CIRCLED DIGIT TWO) — 2곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:6690` — `"① 점수 비례: 점수만큼 시간. ② 최소 점수: 기준을 넘기면 정해진 시간. " +`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:6704` — `RewardCalculator.RewardMode.THRESHOLD to "② 최소 점수 시간 (기준 이상이면 정해진 시간)",`

#### `③` (U+2462 CIRCLED DIGIT THREE) — 2곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:6691` — `"③ 구간별: 점수 구간마다 다른 시간. 하나만 골라요.\n\n" +`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:6705` — `RewardCalculator.RewardMode.SCORE_BANDS to "③ 점수 구간별 시간",`

#### `⬇` (U+2B07 DOWNWARDS BLACK ARROW) — 1곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1155` — `permCard.addView(secondaryButton("⬇ 앱 업데이트 설치 허용하기") {`

#### `•` (U+2022 BULLET) — 1곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:4266` — `text("• $item", 14f, COLOR_MUTED).withBottomMargin(4),`

#### `↕` (U+2195 UP DOWN ARROW) — 1곳

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:8252` — `val scrollRail = text("↕\n스\n크\n롤", 13f, COLOR_MUTED, bold = true, center = true)`

#### `★` (U+2605 BLACK STAR) — 1곳

- `app/src/main/java/com/kimsh5725/studyreward/update/ReleaseNotes.kt:54` — `"[하단 탭] 보상(★)·설정(⚙)·문제풀기(✎) 탭 아이콘이 보이지 않던 것을 되살렸어요.",`

#### `⚙` (U+2699 GEAR) — 1곳

- `app/src/main/java/com/kimsh5725/studyreward/update/ReleaseNotes.kt:54` — `"[하단 탭] 보상(★)·설정(⚙)·문제풀기(✎) 탭 아이콘이 보이지 않던 것을 되살렸어요.",`

#### `✎` (U+270E LOWER RIGHT PENCIL) — 1곳

- `app/src/main/java/com/kimsh5725/studyreward/update/ReleaseNotes.kt:54` — `"[하단 탭] 보상(★)·설정(⚙)·문제풀기(✎) 탭 아이콘이 보이지 않던 것을 되살렸어요.",`

### 3-3. 텍스트 문장부호/화살표 (아이콘 아님 — 참고)

| 기호 | 횟수 | 예시 위치 |
|---|---|---|
| `·` | 194 | `MainActivity.kt:130`, `MainActivity.kt:206`, `MainActivity.kt:262`, `MainActivity.kt:709` |
| `—` | 40 | `MainActivity.kt:451`, `MainActivity.kt:832`, `MainActivity.kt:1562`, `MainActivity.kt:1671` |
| `→` | 15 | `MainActivity.kt:891`, `MainActivity.kt:3949`, `MainActivity.kt:3950`, `MainActivity.kt:5251` |
| `←` | 5 | `MainActivity.kt:710`, `MainActivity.kt:872`, `MainActivity.kt:936`, `MainActivity.kt:1087` |
| `…` | 4 | `MainActivity.kt:616`, `MainActivity.kt:4079`, `MainActivity.kt:6217`, `MainActivity.kt:7190` |
| `↓` | 3 | `MainActivity.kt:7519`, `MainActivity.kt:7531`, `ReleaseNotes.kt:123` |
| `‘` | 3 | `ReleaseNotes.kt:53`, `ReleaseNotes.kt:71`, `ReleaseNotes.kt:76` |
| `’` | 3 | `ReleaseNotes.kt:53`, `ReleaseNotes.kt:71`, `ReleaseNotes.kt:76` |
| `⚠` | 1 | `MainActivity.kt:1570` |
| `≠` | 1 | `MainActivity.kt:3259` |
| `↑` | 1 | `ParentHomeModel.kt:70` |
| `↔` | 1 | `LockOverlay.kt:56` |

## 4. 빈 아이콘 자리 (이모지가 빠진 흔적)

### 4-1. 라벨이 빈 버튼 (`compactButton(""`) — 문제 읽어주기(TTS) 자리

- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:1890` — `compactButton("", heightDp = 40) { speak(question) }.apply {`
- `app/src/main/java/com/kimsh5725/studyreward/MainActivity.kt:5253` — `compactButton("", heightDp = 40) { speak(question) }.apply {`

### 4-2. 공백으로 시작하는 문자열 (이모지가 지워진 라벨 후보)

총 65곳. 주요 항목:

- `MainActivity.kt:727` — ` 아이에요`
- `MainActivity.kt:732` — ` 부모에요`
- `MainActivity.kt:819` — ` 부모 기기와 연결됐어요.`
- `MainActivity.kt:899` — ` 로그인됨`
- `MainActivity.kt:1111` — ` 문제를 풀면 놀 수 있는 시간이 늘어나요.`
- `MainActivity.kt:1114` — ` 부모님 설정은 부모님 PIN을 눌러야 열려요.`
- `MainActivity.kt:1120` — ` 자녀 기기는 부모 홈의 자녀 카드에서 페어링 코드로 연결해요.`
- `MainActivity.kt:1121` — ` 자녀 기기의 부모 설정은 PIN을 눌러야 열려요.`
- `MainActivity.kt:1141` — ` 알림 허용하기`
- `MainActivity.kt:1151` — ` 잠금·사용 시간 권한 켜기`
- `MainActivity.kt:1538` — ` 내일 06:00에 지난번 남은 시간으로 +${planned}분 이월 예정이에요.`
- `MainActivity.kt:1540` — ` 오늘 문제를 끝까지 풀면 내일 06:00에 남은 시간의 `
- `MainActivity.kt:1630` — ` 부모님께 메시지`
- `MainActivity.kt:1661` — ` 문제 풀고 시간 벌기`
- `MainActivity.kt:1870` — ` 도전 문제`
- `MainActivity.kt:2072` — ` 도전 성공!`
- `MainActivity.kt:2140` — ` 도전문제 성공`
- `MainActivity.kt:2142` — ` 도전문제 실패`
- `MainActivity.kt:2366` — ` 오늘의 공부`
- `MainActivity.kt:2442` — ` 용돈도 +${`
- `MainActivity.kt:3012` — ` 보너스 주기`
- `MainActivity.kt:3030` — ` 오늘 문제풀이`
- `MainActivity.kt:3072` — ` 보상 설정 현황`
- `MainActivity.kt:3145` — ` 정상`
- `MainActivity.kt:3146` — ` 지연`
- `MainActivity.kt:3147` — ` 확인 불가`
- `MainActivity.kt:3573` — ` 도전문제`
- `MainActivity.kt:3967` — ` 기기로 바꿀까요? 초기 설정부터 다시 진행해요. `
- `MainActivity.kt:4056` — ` 마지막 동기화 실패: $atText$error`
- `MainActivity.kt:4976` — ` 부모 모드`
- `MainActivity.kt:4978` — ` 업데이트 확인`
- `MainActivity.kt:5062` — ` 보상 규칙`
- `MainActivity.kt:5209` — ` 다시 풀기`
- `MainActivity.kt:5209` — ` 문제 풀기`
- `MainActivity.kt:5431` — ` 제출하기`
- `MainActivity.kt:5779` — ` 용돈 +${`
- `MainActivity.kt:5799` — ` 처음에 맞혔어요`
- `MainActivity.kt:5801` — ` 다시 풀어 맞혔어요`
- `MainActivity.kt:5802` — ` 틀렸어요`
- `MainActivity.kt:5830` — ` 다시 볼 문제 (${reviewFirst.size}개)`
- `MainActivity.kt:5834` — ` 처음에 맞힌 문제 (${correctFirst.size}개)`
- `MainActivity.kt:5855` — ` 도전 문제`
- `MainActivity.kt:5856` — ` 도전 문제 · 성공`
- `MainActivity.kt:5857` — ` 도전 문제 · 실패`
- `MainActivity.kt:5858` — ` 도전 문제 · 도전 중`
- `MainActivity.kt:6090` — ` 태블릿`
- `MainActivity.kt:6090` — ` 폰`
- `MainActivity.kt:8275` — ` 펜`
- `MainActivity.kt:8281` — ` 일부 지우개`
- `GuardSettingsActivity.kt:149` — ` 로그 무결성 검증 실패: 기록이 수정·삭제됐을 수 있어요.`
- `LockActivity.kt:449` — ` 부모님께 메시지 보내기`
- `FamilyAdmin.kt:73` — ` or `
- `Pairing.kt:155` — ` 기기`
- `Pairing.kt:179` — ` 기기`
- `ProblemReadingSettings.kt:44` — ` 곱하기 `
- `ProblemReadingSettings.kt:45` — ` 곱하기 `
- `ProblemReadingSettings.kt:46` — ` 나누기 `
- `ProblemReadingSettings.kt:47` — ` 는 `
- `ProblemReadingSettings.kt:48` — ` 더하기 `
- `ProblemReadingSettings.kt:49` — ` 빼기 `
- `ProblemReadingSettings.kt:50` — ` 빼기 `
- `ProblemReadingSettings.kt:51` — ` 괄호 열고 `
- `ProblemReadingSettings.kt:52` — ` 괄호 닫고 `
- `Question.kt:40` — ` answer `
- `QuizSession.kt:85` — ` vs `

## 5. 설정 행·헤더·섹션 라벨 (아이콘 붙일 자리 확인용)

`settingsRow`·`subHeader`·`sectionLabel` 라벨 45개.

| 라벨 | 위치 |
|---|---|
| 나는 누구예요? | `MainActivity.kt:953` |
| 이미 가족이 있어요 | `MainActivity.kt:1021` |
| 필요한 권한 켜기 | `MainActivity.kt:1128` |
| 설정 | `MainActivity.kt:1681` |
| 부모님 설정 | `MainActivity.kt:1694` |
| 잠금 화면 미리보기 | `MainActivity.kt:1700` |
| 페어링 다시 요청하기 | `MainActivity.kt:1709` |
|  도전 문제 | `MainActivity.kt:1870` |
| 답을 골라요 | `MainActivity.kt:1933` |
| 답을 입력해요 | `MainActivity.kt:1948` |
| 단위칸마다 숫자를 입력해요 | `MainActivity.kt:1962` |
| 문제 이력 | `MainActivity.kt:2113` |
| 오늘 틀린 문제 | `MainActivity.kt:2529` |
| 확인할 일 | `MainActivity.kt:3120` |
| ${child.name} 이력 | `MainActivity.kt:3524` |
| 최근 기록 | `MainActivity.kt:3559` |
| 공통 설정 | `MainActivity.kt:3749` |
| 부모 Google 로그인 | `MainActivity.kt:3773` |
| 가족 만들기 | `MainActivity.kt:3788` |
| 자녀 기기 페어링 | `MainActivity.kt:3796` |
| 배우자(공동 부모) 추가 승인 | `MainActivity.kt:3809` |
| 가입 승인 확인 | `MainActivity.kt:3819` |
| 가족에 가입 요청하기 (배우자) | `MainActivity.kt:3826` |
| + 아이 추가 | `MainActivity.kt:3881` |
| 모양 | `MainActivity.kt:3918` |
| 부모 PIN 변경 | `MainActivity.kt:3944` |
| 개발자 설정 | `MainActivity.kt:3981` |
| 계정 | `MainActivity.kt:3991` |
| 구글 로그아웃 | `MainActivity.kt:3993` |
| 개발자 설정 | `MainActivity.kt:4012` |
| 릴리즈노트 | `MainActivity.kt:4248` |
| 자녀 기기 페어링 | `MainActivity.kt:4525` |
| 문제 풀기 전에 | `MainActivity.kt:5022` |
| 답을 골라요 | `MainActivity.kt:5312` |
| 답을 입력해요 | `MainActivity.kt:5357` |
| 단위칸마다 숫자를 입력해요 | `MainActivity.kt:5367` |
|  다시 볼 문제 (${reviewFirst.size}개) | `MainActivity.kt:5830` |
|  처음에 맞힌 문제 (${correctFirst.size}개) | `MainActivity.kt:5834` |
| 기기·페어링 | `MainActivity.kt:6030` |
| 새 기기 등록 | `MainActivity.kt:6122` |
| ${device.name} · 기기별 설정 | `MainActivity.kt:6206` |
| 허용 앱 | `MainActivity.kt:6207` |
| ${child.name} 보상 설정 | `MainActivity.kt:6420` |
| 공통 · 시간·용돈 모두 적용 | `MainActivity.kt:6876` |
| 문항 출처 태그 (부모 전용) | `MainActivity.kt:6901` |

