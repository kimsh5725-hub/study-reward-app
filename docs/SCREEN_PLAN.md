# 풀고놀이 — 전체 화면 기획서 (SCREEN_PLAN)

> 상태: **구현 기준 문서 (v1.3, 2026-12-23)**
> 구현 상태(2026-12-23): P02 부모 홈 개편·P08 공통 설정·C03 보기 축소·06:00 정산 연결은 v0.8.0, 홈 위젯 W01/W02는 v0.9.0에서 구현. heartbeat 표시는 서버 수신 전까지 이 기기 기준 마지막 확인으로 정직하게 표시하고, 보상 방식은 가족 공통(자녀별 분리는 후속)이다.
> 대상: `@뮤즈` — 이 문서만 보고 Android UI와 데이터 연결을 바로 구현할 수 있게 작성했다.
> 상위 규칙 문서: `docs/DESIGN.md` §9 (풀고놀이 기획). 이 문서와 충돌하는 내용이 있으면 이 문서가 최신이며, `DESIGN.md`를 함께 맞춘다.
> Public 저장소 문서 — 실제 가족 이름·전화번호·주소·이메일·생년월일·학교명·실제 사진은 어디에도 넣지 않는다. 예시 이름은 `민서`(첫째), `서연`(둘째)을 쓰는 가상 인물이다.

---

## 목차

- [0. 이 문서를 읽는 법 (확정 불변 규칙)](#0-이-문서를-읽는-법-확정-불변-규칙)
- [1. 디자인 토큰 · 공통 컴포넌트 · 카피 규칙](#1-디자인-토큰--공통-컴포넌트--카피-규칙)
- [2. 데이터 모델 요약 (필드명 기준표)](#2-데이터-모델-요약-필드명-기준표)
- [3. 화면 목록 · 네비게이션 흐름](#3-화면-목록--네비게이션-흐름)
- [4. 공통 상태 정의 · State Matrix](#4-공통-상태-정의--state-matrix)
- [5. 화면별 상세 기획 (S00~C06)](#5-화면별-상세-기획-s00c06)
  - 부모 모드: [P01](#p01-부모-온보딩--가족-생성합류) · [P02](#p02-부모-홈-자녀-카드-서클-스와이프--3박스--공통-설정) · [P03](#p03-기기-등록관리--페어링-코드-발급) · [P04](#p04-자녀-정책-설정) · [P05](#p05-기기별-허용-앱--제한-앱-관리) · [P06](#p06-사후-audit--리포트--벌점-처리) · [P07](#p07-보너스-지급-시트) · [P08](#p08-공통-설정-계정--동기화--기기페어링--삭제-방지--heartbeatconfig--아이-추가)
  - 시작·자녀: [S00](#s00-스플래시--자동-라우팅) · [S01](#s01-역할-선택) · [C00](#c00-공용-태블릿-프로필-선택--시작-증빙-촬영) · [C01](#c01-자녀-홈) · [C02](#c02-자녀-단말-온보딩) · [C03](#c03-문제-풀이-화면) · [C04](#c04-채점-직전-증빙-촬영--결과해설따라-읽기-보너스) · [C05](#c05-시간-만료-잠금-화면) · [C06](#c06-앱-업데이트-다이얼로그)
  - 위젯 초안: [W01 아이용 홈 위젯](#w01-아이용-홈-위젯-초안) · [W02 부모용 홈 위젯](#w02-부모용-홈-위젯-초안)
- [6. 화면 간 공통 로직 (차감·동시성·Audit·벌점·따라 읽기·잠금)](#6-화면-간-공통-로직)
- [7. 구현 순서 · MVP 1차 / 2차 고도화](#7-구현-순서--mvp-1차--2차-고도화)
- [8. `@뮤즈` 핸드오프 체크리스트](#8-뮤즈-핸드오프-체크리스트)
- [9. 화면별 데이터 의존성 한눈에 보기](#9-화면별-데이터-의존성-한눈에-보기)
- [10. 변경 이력](#10-변경-이력)

---

## 0. 이 문서를 읽는 법 (확정 불변 규칙)

### 0.1 표기 규칙

| 표기 | 의미 |
|---|---|
| `S00`, `S01` | 시작·역할 선택 화면 |
| `P01`~`P08` | 부모 모드 화면 (같은 앱, 어른 게이트 뒤) |
| `W01`, `W02` | 홈 위젯 초안 (아이용·부모용, 다음 묶음 구현 예정) |
| `C00`~`C06` | 자녀 화면 (자녀 홈·문제 풀이·잠금 등) |
| `D00` 등 | 공통 다이얼로그·시트 (부모 PIN 게이트 등) |
| `[버튼명]` | 탭 가능한 버튼·카드·칩. 대괄호 안 글자가 **실제 노출 카피**다 |
| `families/{familyId}/...` | Firestore 문서 경로. 필드명은 소문자 camelCase |
| `families/{familyId}/audit/...` | Firebase Storage(비공개) 경로 |
| `EMPTY · LOADING · ERROR · OFFLINE · PERMISSION_MISSING` | 공통 상태 코드 (§4) |
| `mascot_default.webp` 등 | `app/src/main/res/drawable-nodpi/` 의 WebP 마스코트 (512×512, 투명) |

### 0.2 오늘(2026-12-23) 확정된 불변 규칙 — 화면이 이와 어긋나면 버그

1. **같은 앱 · 부모 모드** — 단일 APK(`com.kimsh5725.studyreward`) 하나에 부모 모드와 자녀 모드가 함께 있다. **별도 부모 앱은 없다.** 부모 영역은 6자리 PIN 게이트(어른 게이트, `D00`) 뒤에 있고, 부모 계정끼리 기기 간 동기화된다.
2. **보너스 시간은 앱 제한 없음** — 보너스(자녀 통합 · 자녀+기기 전용 · 기기 공용)는 **앱별 최대 시간·허용 앱 제한을 적용하지 않고 잔액만 차감**한다. 앱별 최대 시간은 **오늘 기본 시간에만** 적용한다. (P04·P05·P07·C01에 항상 안내 문구 노출)
3. **오답 따라 읽기 랜덤 보너스 기본값 = 1~3분** — 부모 설정(P04)에서 범위·하루 횟수·ON/OFF 변경 가능. 목적은 틀린 문제의 풀이 과정을 다시 읽고 이해하게 하는 것.
4. **다자녀 완전 독립** — `families/{familyId}/children/{childId}` 마다 학년·난이도·요일별 기본 시간·보상 정책(시간/용돈 각각 ①~④, 시간 기본 ①)·일일 상한·잔액·스트릭·배지·용돈 지갑이 따로다.
5. **복수 부모 + 단일 공유 정책** — `families/{familyId}/parents/{parentUid}`로 보호자 N명. 자녀 정책은 **부모별로 나누지 않고 가족당 하나**를 모두가 함께 수정한다. 부모별 잠금은 없다. 수정 시 `updatedBy`, `updatedAt`, 변경 요약을 `policyHistory`에 남긴다.
6. **기기 N:M** — 기기는 `families/{familyId}/devices/{deviceId}` (자녀 밑이 아님). `deviceType: "phone" | "tablet"`은 **등록/수정 화면에서 명시적으로 선택**(개인/공용과 별개 — 태블릿이어도 개인 기기일 수 있다). `childIds: [...]` — 1명이면 개인 기기, 2명 이상이면 공용 기기(자동 판정: `isShared = childIds.size >= 2`).
7. **보너스 3종 스코프 + 좁은 범위 우선 차감**
   - ① `자녀 통합` (child-wide): 그 자녀가 어느 기기에서든 사용
   - ② `자녀+기기 전용` (child+device): 그 자녀가 그 기기에서만 사용
   - ③ `기기 공용` (device): 누구 프로필이든 그 기기에서만 사용. **개인 프로필로 쓸 때 자동 차감 토글**(`device.bonusAutoDrawForPersonal`, 기본 ON)
   - 차감 순서는 §6.1 (기본 시간 → 좁은 보너스부터 → 넓은 보너스).
8. **동시성 제어 3종** (§6.2)
   - 도전미션 활성 세션 잠금: `childId + date + missionId` 서버 선점, **온라인에서만 시작**, `attemptId` 멱등.
   - 1분 사용 델타 원장: `deviceId, seq, deltaSec`을 원자적으로 자녀 통합 잔액에서 차감. **두 기기 동시 사용 = 2배 차감** 경고 배너.
   - 시간 요청: 자녀당 `pending` **1건**, `pending → approved` 조건부 트랜잭션(엄마·아빠 동시 눌러도 1건만 지급).
9. **공용 태블릿 사후 Audit(대리 풀이·사칭 방지)** (§6.4)
   - 공용 기기(`childIds.size >= 2`)에서 프로필 선택 → **큰 아바타 카드**.
   - 전면 저화질 셀카(480px JPEG)를 **(1) 프로필/도전미션 시작 + (2) 채점·보상 확정 직전** 2시점에 촬영.
   - **비공개 Firebase Storage** `families/{familyId}/audit/{sessionId}/{start|end}.jpg` 로 업로드, GCS 수명주기 **7일 자동 삭제**. Public 저장소·로그·푸시 payload(URL 직접 첨부)에 절대 넣지 않는다. 오프라인은 로컬 암호화 큐에 저장 후 연결 시 전송.
   - 부모 Audit 화면은 시작·종료 사진 2장을 **나란히** 보여주고 헤더에 `[프로필명 · 기기명(📱/📲) · 시각]`을 표시.
   - 사칭·대리 풀이 적발 시: `[보상 회수]` + (선택) `[기본 시간 벌점]`. **고정 벌점 값 없음 — 적발 건마다 부모가 실제 차감 대상 자녀와 차감량을 정한다.** 오늘 기본 시간이 부족하면 **다음 날 06:00 기본 지급분에서 이어서 차감**(이월).
10. **하루 리셋 06:00** — 기본 시간 재충전·일일 상한 리셋·도전미션 기회 초기화·이월 벌점 차감이 모두 매일 06:00(기기 로컬)에 일어난다.
11. **티켓 사용 무승인** — 규칙 안에서 얻은 보상 시간은 자동 차감된다. 규칙 밖 추가 시간만 아이 요청 → 부모 승인.
12. **무페어링 테스트 모드 (정식 빌드 포함, Sanghun 결정 2026-12-23)** — S01 역할 선택 직후 6자리 페어링 단계를 **건너뛰고** 샘플 가족(자녀 2명 + 개인 폰 + 공용 태블릿)으로 바로 연결된 상태로 진입하며, 한 기기에서 **부모 ↔ 자녀 프로필을 전환**해 테스트할 수 있다. **정식 빌드에도 포함**하되, 스위치 `DEMO_FREE_SWITCH`는 **부모 인증(`D00`) 뒤 공통 설정(P08)에서만** 켜고 끌 수 있고 S01에는 테스트 진입 버튼을 두지 않는다. 켜져 있는 동안에는 앱 전 화면에 **`테스트 모드 켜짐` 표시**를 띄우고, 자녀 → 부모 모드 전환은 테스트 모드에서도 부모 인증(`D00`)을 거친다. 정식 6자리 페어링 화면(P03·C02 페어링 단계)은 그대로 설계·구현해 두되 `PAIRING_REQUIRED` 플래그로 게이트한다 — 상세는 §3.4.
13. **`source_type` 태그는 부모 모드에서만** — `template` / `external_licensed` / `ai_inspired`(+`rights_status`, `source_note`)는 부모 문항 목록·필터·리포트(P04/P06)에만 보이고, 자녀 화면(C03·C04)에는 절대 표시하지 않는다.
14. **리셋·용돈 정산** — 용돈 정산은 부모·아이 **양쪽 동의**일 때만 전액 정산해 잔액 0, 기록(원장)은 그대로 남는다. 한쪽만으로는 불가.
15. **알림 자체는 잠금·차단 사유가 아니다 — 실제 화면 전환에만 반응** — 비허용 앱 알림이 ‘뜬 것’만으로는 잠그지 않고 무시한다(헤드업 팝업 포함, 의도치 않은 잠금·오탐 금지). 잠금이 풀려 실제 화면(포그라운드)이 허용 외 앱으로 전환된 경우에만 워치독(0~300ms 접근성/포커스 → 1~3초 폴링 → 15초~1분 알람)이 감지해 즉시 재잠금한다. 사용 시간이 만료된 앱의 지나가는 알림은 그대로 두고, 알림 클릭·자동 실행으로 **실제 화면 전환이 일어난 경우에만** 몇 초 뒤 해당 앱을 종료 체감 처리한다(일반 앱: 잠금 화면으로 덮고 홈 복귀 / Device Owner 하드 잠금: `suspend`). 전환 경로(`trigger`)·대상 패키지(`pkg`)·복귀 소요 시간(`recoverMs`)만 로그로 남기고, 알림 수신 자체는 차단·이상 이벤트로 올리지 않는다. **자동 처벌 금지** — 부모 홈 `[이상 의심 N건]` 카드 → 부모가 타임라인 확인 후 결정(§6.8).
16. **뒤로가기 모드 격리 (Back-stack isolation)** — 역할 전환은 **명시적 버튼으로만** 한다(부모 → 자녀는 `[아이 화면 보기]` 미리보기·테스트 모드 바, 자녀 → 부모는 항상 부모 인증 `D00`). 자녀 홈(C01)에서 뒤로가기를 누르면 **앱 종료/런처**로만 가고 역할 선택(S01)·부모 모드(P02/P08)로 절대 점프하지 않는다 — 모드 진입 시 이전 역할 화면을 백스택에서 완전히 제거한다(§3.6).
17. **부모 홈 개편 (서클 스와이프 · 3박스 · `childId` 스코프 불변 · 1-hop)** — 우측 상단 `⚙️ 공통 설정`은 별도 페이지(P08)로 분리하고(계정/Google 로그인·동기화·기기/페어링·테스트 모드·삭제 방지·`HeartbeatConfig`·**`아이 추가`는 여기서만** — 홈 페이저에 아이 추가 카드 없음), 본문은 **자녀 1명 = 카드 1장 원형 무한 가로 스와이프**(`HorizontalPager`, 마지막→첫/첫→마지막 wrap, 2명은 어느 방향이든 번갈아, 1명은 제자리, 인디케이터 점 = 실제 자녀 수, 선택 자녀는 재실행에도 유지)다. 카드 안 **3개 컴팩트 박스**: ① 상단 = 아이 정보 + 잔여 시간 + heartbeat 생존/가드 상태(`정상`/`지연`/`확인 불가` + 마지막 확인 시각) ② 중단 = 오늘 문제풀이 이력 요약 ③ 하단 = 아이별 보상 설정 현황(난이도/보상 규칙/이월 설정 등). **`childId` 스코프 불변**: 아이를 고르면 아래 3박스 + 거기서 열리는 모든 상세 페이지가 오직 그 `childId` 전용(다른 아이 섞임 금지, 상세 페이지 안에 자녀 선택기 금지). **1-hop(1-depth) 이동**: 박스 버튼 → 상세/편집 페이지 1회 이동으로 끝, `버튼 → 페이지 → 버튼 → 다른 페이지` 중첩 금지. 홈의 큰 버튼은 컴팩트하게 축소한다(§5 P02·P08).
18. **앱 삭제 방지 = 기기 관리자(Device Admin)** — Sanghun 선택(2026-12-23): MVP는 **기기 관리자 방식**(Device Owner는 실사용에서 해제 시도가 보일 때만 재검토). 활성화하면 해제 전까지 앱 삭제가 막힌다. 설정·상태 확인 진입점은 `⚙️ 공통 설정`(P08). 기기 관리자 비활성화 시도 시 **경고 화면 + `ADMIN_DISABLED` 로그**. OS 한계 명시: 시스템 설정에서 끝까지 해제하면 그 뒤엔 앱 삭제가 가능하다.
19. **가변 `HeartbeatConfig` (배터리 가벼운 생존 확인)** — `intervalMinutes`를 `⚙️ 공통 설정`(P08)에서 바꾼다: 테스트 프리셋 `5분`/`15분` ↔ 운영 기본 `120분(2시간)`/`180분(3시간)`. 자녀 기기는 **실제 적용한 주기(`appliedIntervalMinutes`)와 적용 시각(`appliedAt`)**을 다음 핑에 실어 보내 부모 홈이 설정 변경과 적용 상태를 구분하게 한다. `확인 불가(UNVERIFIABLE_GAP)` 임계치는 **`intervalMinutes × 2 + 15분`**으로 자동 계산하고, 상태 옆에 **마지막 heartbeat 시각을 항상 표시**(자동 벌점 없음). `ADMIN_DISABLED`·핵심 권한 해제·서비스 재시작 같은 이상 이벤트 즉시 로그는 주기와 무관하게 유지한다(§2.3·§5 P02/P08·§6.8).
20. **문제 풀이 중 시간 차감 전면 중단 (Unlimited quiz time)** — 문제 풀이 화면(C03)에 있는 동안은 **잔여 시간이 남았을 때 자발적으로 풀든, 0분이라 잠긴 상태에서 풀든** 시간 차감을 **완전히 일시정지**하고 **무입력 idle 타임아웃 제한도 두지 않는다**(`"문제를 푸는 시간은 무한으로 허용이고 어떠한 차감도 없어"`). 풀이 완료(C04) 시 획득 보너스는 기존 잔여 시간에 적립되고, 차감은 문제 풀이를 벗어나 다른 앱을 사용할 때부터 다시 시작한다(§6.1·§5 C03/C05).
21. **잔여 시간 익일 이월 옵션 (`CarryoverConfig`, 자녀별)** — 자녀별로 켜기/끄기·비율·점수 조건을 설정한다. **2-버킷 모델**: ① `carriedMinutes`(이월 잔액) — 재감쇠·재반감 없이 조건 못 채운 날에도 그대로 유지 ② `todayRemaining`(오늘 여유분 = 오늘 기본 + 보너스 − 오늘 사용). **사용 순서**: `todayRemaining`을 **먼저** 소진하고, `todayRemaining == 0`이 된 뒤에만 `carriedMinutes`에서 차감한다. **확정 기준**: 이월 비율 기본 **`50%`**(자녀별 조정·끄기 가능), **상한 없음**. **`06:00` 리셋**: **조건 달성한 날** → `carriedMinutes += todayRemaining × ratioPercent` (기존 이월 잔액에 그대로 가산 — 예: 기존 200분 + 오늘 여유분 30분×50%=15분 → 215분). **조건 못 채운 날** → `carriedMinutes`는 그대로 유지하고 `todayRemaining`만 0으로 리셋. **필수 조건**: 그날 **1회(세션) 이상 완료** — `1회 완료` = **부모가 정한 문항 수를 끝까지 풀어 제출한 시점**(중도 이탈 미인정, 점수는 완료 여부와 분리; 문항 수는 부모가 자녀별로 정한다). 선택적 **점수 조건(`minScorePercent`, ON/OFF + 기준 점수)**: 자녀별로 켜고 기준 점수(예: `60점`/`80점`)를 정할 수 있으며, 그날 **최소 1회가 기준 점수 이상**이어야 이월된다 — 여러 회 풀이 시에는 **그날 회차 중 최고 점수(`max(sessionScore)`)가 기준 이상이면 이월**(한 회라도 달성하면 그날 이월 자격 유지, 이후 낮은 점수 회차가 자격을 취소하지 않음). 자녀 화면에는 `오늘 1회 풀고 80점 넘기면 내일로 +N분 이월돼요`(N = `todayRemaining × ratioPercent`, 달성 시 `내일로 +N분 이월 예정`) 안내를 보여준다. **디자인 메모**: 1-버킷(전체 잔여 × 비율) 방식은 기존 이월분까지 반감되는 역전 버그(예: 230×50%=115 < 기존 200)가 있어 **`@뮤즈`가 이를 발견해 Sanghun 확인 카드를 띄웠고, 이 2-버킷 공식이 권장 수정안**이다(§6.1·§5 P04/C01).
22. **홈 위젯 2종 초안(다음 묶음 구현 예정)** — **W01 아이용**(새싹 곰돌이 표정 `여유 😊` / `10분↓ 🏃` + 남은 시간 + 얇은 게이지 + `오늘 3/5` + 단일 버튼 `문제 풀기`; 0분 `시간 요청` 상태 없음 — 0분은 C05 잠금이 런처를 덮음. 공용 태블릿은 개인 잔여 시간 숨김 + `문제 풀기` → 프로필 선택 C00. 잠금 화면에서는 이름·이력 숨김) · **W02 부모용**(`4×2` = 자녀 1명당 한 줄 요약[잔여 시간·오늘 적립·heartbeat 상태] → 탭 시 그 자녀 P02 카드로 직행 + 선택적 `확인 대기 N건` 칩, `2×2` = 선택한 자녀 1명 전용. heartbeat 끊김 시 `확인 불가 · 마지막 확인 HH:MM`을 오래된 숫자보다 위에 표시. 위젯 안에서 보너스 지급·승인 실행 금지 — 항상 앱 열고 부모 인증). 상세는 §5 W01·W02.

### 0.3 화면이 지켜야 하는 말투(요약 — 전체는 §1.5)

- **자녀 화면**: 존댓말·해요체, 다정하고 짧게. 비난·조롱·벌 느낌 금지(`틀렸어요` ✕ → `아쉬워요, 다시 한번 해 볼까요?`). 버튼은 동사로 끝낸다(`~해요`, `~할까요?`).
- **부모 화면**: 간결한 해요체, 정보 밀도 우선. 1줄 설명 + 값 + 버튼.
- **공통**: 금액 `1,200원`, 시간 `35분` / `1시간 30분`. 이모지는 기기 유형 배지(`📱 폰`, `📲 태블릿`)와 상태 아이콘에만 제한적으로.

---

## 1. 디자인 토큰 · 공통 컴포넌트 · 카피 규칙

### 1.1 색 토큰 (단일 팔레트 — 기존 `MainActivity` 값과 정렬)

| 토큰 | 값 | 용도 |
|---|---|---|
| `bg_cream` | `#FFF6EB` | 전 화면 배경 (앱 아이콘 배경과 동일) |
| `surface_card` | `#FFFFFF` | 카드·시트·다이얼로그 |
| `ink` | `#1F2937` | 본문·제목 |
| `ink_muted` | `#6B7280` | 보조 설명·캡션 |
| `border` | `#F3E2D3` | 카드 외곽선(2dp) |
| `coral` | `#FF7A59` | 주 강조색(주 버튼, 선택 상태, 자녀 프로필 기본) |
| `coral_dark` | `#E85D3D` | 3D 립(아래 그림자)·눌림 |
| `coral_soft` | `#FFF0E8` | 선택 배경 |
| `coral_track` | `#FFE3D3` | 진행 바 트랙 |
| `mint` | `#2FBFA5` | 보상·성공·시간 획득·태블릿 배지 |
| `mint_soft` | `#E6F7F3` | 성공 배경 |
| `sky` | `#5B9DFF` / `#E8F1FF` | 도전미션·태블릿 유형 강조 |
| `butter` | `#FFC24B` / `#FFF7DC` | 스트릭·연속일·배지 |
| `lavender` | `#B48CF2` | 프로필 색(선택) |
| `rose` | `#F07AA0` | 프로필 색(선택) |
| `success` | `#15803D` / `#E8F7EE` | 이상 없음·통과 |
| `danger` | `#DC2626` / `#FDECEC` | 회수·벌점·경고 |
| `warn_bg` / `warn_border` / `warn_ink` | `#FFFBEB` / `#FDE68A` / `#92400E` | 안내·주의 배너 |

### 1.2 형태 · 간격 · 타이포

| 항목 | 값 |
|---|---|
| 모서리 | 카드 `24dp`, 버튼 `20dp`, 입력칸 `16dp`, 칩·게이지 `999dp` |
| 외곽선 | 카드 `2dp`, 선택 카드 `2dp`(선택 시 `coral`), 마스코트/일러스트 선 `2~2.5dp` |
| **3D 립 버튼** | 높이 **≥ 52dp**(주 CTA **64dp**), 아래쪽 립 `4~6dp` 짙은 색(`coral_dark`), 눌림 시 `2dp` 내려앉음. 터치 영역 최소 `48dp` |
| 여백 | 화면 좌우 `20dp`, 카드 내부 `16~18dp`, 카드 사이 `12dp` |
| 타이포(자녀) | 문제 본문 `22~26sp` Bold, 보기 `18sp`, 버튼 `18~20sp` Bold, 보조 `14sp` |
| 타이포(부모) | 제목 `20~22sp` Bold, 섹션 `16sp` Bold, 본문 `15sp`, 캡션 `13sp` |
| 진행 바 | 높이 `10dp`, 둥근 끝, 트랙 `coral_track`, 채움 `coral`(또는 `mint`) |
| 원형 게이지 | 지름 `160dp`(C01), 두께 `14dp`, 남은 시간 비율만큼 `coral→mint` |

### 1.3 마스코트 4종 (정확한 파일명 — `app/src/main/res/drawable-nodpi/`)

| 파일 | 표정 | 쓰는 곳 |
|---|---|---|
| `mascot_default.webp` | 기본(손 흔들기) | S00, S01, P01, 빈 상태(EMPTY), C01 기본 |
| `mascot_cheer.webp` | 응원(연필) | C02 권한 체크리스트, C03 풀이 헤더(작게 44dp), 도전미션 카드 |
| `mascot_happy.webp` | 기쁨(만세) | C04 결과(70점 이상·보상 지급·도전 성공·따라 읽기 성공), 요청 승인 |
| `mascot_retry.webp` | 다시 도전(전구) | C04 결과(70점 미만·보상 0), C05 잠금, 오답 다시 풀기, 오류·실패 상태 |

크기: S00 `180dp` · S01 `120dp` · C01 `120dp` · C04 `140dp` · C05 `120dp` · 빈/오류 상태 `96dp` · C03 헤더 `44dp`. 투명 배경이므로 크림 배경 위에 그대로 얹는다(원형 배경·프레임 두지 않음).

### 1.4 자녀 프로필 시각 구분 · 기기 유형 표시 (Muse 요구 ④)

**자녀 프로필 구분 4요소 — 모든 화면에서 동일하게**

1. **프로필 색** (`child.avatarColor`): `coral` `#FF7A59` / `mint` `#2FBFA5` / `sky` `#5B9DFF` / `butter` `#FFC24B` / `lavender` `#B48CF2` / `rose` `#F07AA0`. 등록 시 자동 배정(겹치지 않게 순서대로), P04에서 변경 가능.
2. **아바타 원형 배지**: 이름 첫 글자(예: `민`, `서`)를 프로필 색 위 흰 글씨로 넣은 원형. 크기: 목록 `36dp` / 카드 `48dp` / C00 큰 카드 `96dp`.
3. **이름 배지 칩**: `● 민서` — 색 점(8dp) + 이름, `coral_soft` 배경 / `coral` 글씨, pill(999dp), 높이 `28dp`.
4. **자녀 화면 강조색 치환**: C01·C03·C04의 진행 바·선택 테두리·게이지는 그 자녀의 프로필 색을 주 강조색으로 사용한다(색이 `coral`이면 기본과 동일).

**기기 유형(`device.deviceType`) + 개인/공용 표시**

| 표시 | 칩文案 | 색 |
|---|---|---|
| 폰 | `📱 폰` | `coral_soft` 배경 / `coral` 글씨 |
| 태블릿 | `📲 태블릿` | `mint_soft` 배경 / `mint` 글씨 |
| 개인 (`childIds.size == 1`) | `개인 · 민서` | 흰 배경 / `border` |
| 공용 (`childIds.size >= 2`) | `공용 · 2명` (자녀 수) | `butter` 배경 / `warn_ink` |

기기 카드·리포트·증빙 헤더 어디서나 `기기명 · 📲 태블릿 · 공용(2명)` 형태로 붙인다. C00·C01 헤더에도 기기 유형 칩을 표시한다.

### 1.5 카피 규칙

- **자녀 화면**: 해요체 존댓말. 칭찬은 구체적으로(`정답 8개를 맞혔어요!`). 오답·잠금·실패에서도 비난 금지 — 다음 행동을 제안한다. 느낌표는 한 문장에 하나까지. 이모지는 상태 아이콘과 기기 배지 외에는 쓰지 않는다.
  - 금지 예: `틀렸어요`, `시간 없음`, `실패`, `안 돼요` (단독), `벌점`
  - 허용 예: `아쉬워요, 다시 한번 해 볼까요?`, `오늘 시간을 다 썼어요`, `한 번 더 해 볼까요?`
- **부모 화면**: 간결한 해요체. 제목은 명사형(`자녀 정책`, `증빙 확인`), 설명은 한 줄.
- **숫자 표기**: 시간은 `35분` / `1시간 30분`, 금액은 `1,200원`, 날짜 `12월 23일 (수)`, 시각 `16:42`.
- **부모 전용 표시**: `source_type` 배지(`템플릿` / `외부(허용)` / `AI 참고`)와 `rights_status`는 부모 화면(P04 문항 목록·P06 리포트)에만 표시. 자녀 화면 절대 노출 금지.

### 1.6 공통 컴포넌트 목록

| ID | 컴포넌트 | 설명 |
|---|---|---|
| `TopBar` | 상단 바 | 뒤로 `[←]`, 제목, 오른쪽 액션(최대 2개), 높이 `56dp` |
| `Card` | 기본 카드 | `surface_card`, 외곽선 2dp, 모서리 24dp, 내부 16~18dp |
| `ButtonPrimary` | 주 버튼 | `coral` + 3D 립, 높이 64dp, 흰 글씨 20sp Bold |
| `ButtonSecondary` | 보조 버튼 | 흰 배경 + `border` 2dp, 높이 56dp, `coral` 글씨 |
| `CardButton` | 큰 카드 버튼 | 높이 ≥ 64dp, 왼쪽 아이콘 + 제목 + 부제 |
| `Chip` | 상태 칩 | pill, 높이 28dp, 12~13sp |
| `ChildBadge` | 자녀 프로필 배지 | 색 원형 + 이름 칩 (§1.4) |
| `DeviceChip` | 기기 유형 칩 | `📱 폰` / `📲 태블릿` + 개인/공용 (§1.4) |
| `ProgressBar` | 진행 바 | 10dp, 둥근 끝 |
| `RingGauge` | 원형 남은 시간 게이지 | 160dp, 중앙 큰 숫자 |
| `Banner` | 상태 배너 | 정보(`sky`) · 주의(`warn`) · 성공(`mint`) · 오류(`danger`) · 오프라인(회색) |
| `StateView` | 상태 화면 | 마스코트 96dp + 제목 + 설명 1~2줄 + `[다시 시도]` 등 |
| `PillSheet` | 하단 시트 | 모서리 위 24dp, 드래그 핸들, 제목 + 내용 + 하단 고정 CTA |
| `Keypad` | 자체 숫자 키패드 | 0~9 · `⌫` · (단위칸은 `[다음]`), 키 60dp, 진동 피드백, 너무 빠른 연속 탭 방지(160ms) |
| `MascotWide` | 마스코트 자리 | 지정 dp로 `mascot_*.webp` 표시 |
| `OfflineBanner` | 오프라인 배너 | 화면 최상단 회색 띠 `오프라인 상태예요. 연결되면 다시 맞춰져요.` (탭 시 마지막 동기화 시각) |
| `PhotoSlot` | 증빙 사진 슬롯 | 1:1, 로딩/실패/만료/확대 상태 포함 |
| `AdultGate (D00)` | 부모 PIN 게이트 | 6자리 자체 키패드, `부모님 확인이 필요해요`, 5회 연속 실패 시 30초 지연 |

### 1.7 공통 다이얼로그 `D00` — 어른 게이트 (부모 PIN 6자리)

```
┌──────────────────────────────┐
│         부모님 확인이 필요해요   │
│            ( 6자리 입력 )      │
│          ● ● ○ ○ ○ ○         │
│                              │
│   1  2  3                   │
│   4  5  6                   │
│   7  8  9                   │
│   [지우기] 0  [확인]          │
│                              │
│  PIN을 잊었어요?              │
└──────────────────────────────┘
```

- 진입점: C01 하단 `[부모 모드]`, C05 `[부모님 잠금 해제]`, 부모 모드 첫 실행(PIN 설정 2회 입력).
- 성공: 부모 모드 진입(같은 기기 미리보기 포함) 또는 잠금 해제.
- 실패: 1~4회 `PIN이 맞지 않아요 (n/5)`, **5회 연속 실패 → 30초 뒤 다시 시도**(남은 초 표시, 키패드 비활성). 지연은 기기 로컬에 기록되어 앱 재시작에도 유지.
- **오프라인 검증**: PIN은 아이 기기 Keystore에 저장한 해시로 기기 안에서만 검증한다. 해제 경로에서 Firebase·서버 호출 없음. PIN 재설정은 부모 계정 재로그인(온라인 예외) 후 새 해시 저장.
- PIN을 잊은 자녀 기기: `PIN을 잊었어요?` → `부모님 계정으로 다시 로그인하면 새 PIN을 정할 수 있어요` 안내(온라인 필요).

---

## 2. 데이터 모델 요약 (필드명 기준표)

> Firestore 경로 기준. `@뮤즈`는 이 필드명을 그대로 쓰면 화면 기획과 1:1로 맞는다. 구현 중 이름을 바꾸면 이 문서 §9 표를 같이 고친다. (열거형 값은 소문자 snake_case)

### 2.1 가족 · 부모

```
families/{familyId}
  displayName            "우리 가족"
  createdAt              serverTimestamp
  createdBy              parentUid
  policyVersion          int (자녀 정책 변경마다 +1)
  resetHourLocal         6
  demo                   boolean (무페어링 테스트 모드 여부)
  joinCode               { code: "6자리", expiresAt: ts, createdBy: uid }   // 공동 보호자 합류 코드

families/{familyId}/parents/{parentUid}
  displayName            "엄마" / "아빠" (별명)
  role                   "owner" | "co_parent"
  joinedAt               ts
  lastSeenAt             ts
  fcmToken               string (푸시 — 사진 URL은 절대 넣지 않음)
```

### 2.2 자녀 (정책·잔액·진행)

```
families/{familyId}/children/{childId}
  name                   "민서" (가상 예시)
  grade                  int 1..6
  avatarColor            "coral" | "mint" | "sky" | "butter" | "lavender" | "rose"
  avatarEmoji            string? (선택)
  difficultyLevel        int 1..5            // 레벨 진단 결과, 부모 수정 가능
  levelDiagnosedAt       ts?
  // ── 정책 (부모 공유 단일 원본) ──
  baseTimeMinByWeekday   { mon, tue, wed, thu, fri, sat, sun }   // 분, 0..600
  rewardTime             { mode: "per_point"|"threshold"|"bands"|"mixed",
                           minutesPerPoint, thresholdScore, thresholdMinutes,
                           bands: [{ minScore, minutes }],
                           capPerAttemptMin, capPerDayMin }
  rewardAllowance        { enabled, mode, wonPerPoint, thresholdScore, thresholdWon,
                           bands: [{ minScore, won }], capPerAttemptWon, capPerDayWon }
  dailyChallenge         { enabled, bonusMinutes, bonusWon,
                           capMode: "within_daily_cap" | "separate_from_daily_cap" }  // 기본 separate
  readAloudBonus         { enabled, minMinutes: 1, maxMinutes: 3, dailyMaxCount: 3 }  // 기본 1~3분
  carryoverConfig        { enabled: true, ratioPercent: 50,               // 자녀별 설정 · 기본 50%
                           requireCompletedSession: true,                  // 그날 1회(세션) 이상 완료해야 이월
                           scoreCondition: { enabled: false, minScorePercent: 80 } } // 선택: ON/OFF + 기준 점수
                           // 2-버킷 모델: carriedMinutes(이월 잔액, 유지) += todayRemaining(오늘 여유분) × ratioPercent · 상한 없음 · todayRemaining 먼저 소진
  readingSpeechRate      1.0 (0.5..2.0)
  updatedBy              parentUid
  updatedAt              ts
  // ── 런타임 잔액·오늘 상태 ──
  dateKeyToday           "2026-12-23"
  baseGrantedSec         int   // 오늘 06:00에 지급된 기본 시간
  baseRemainingSec       int   // 오늘 남은 기본 시간 (06:00 리셋)
  childWideBonusSec      int   // 자녀 통합 보너스 잔액 (문제 보상·자녀 통합 보너스·따라 읽기·도전 보너스)
  earnedSecToday         int   // 오늘 적립한 시간 (일일 상한 계산용, 06:00 리셋)
  earnedWonToday         int
  allowanceBalanceWon    int   // 용돈 지갑 잔액
  carryoverPenaltySec    int   // 다음 06:00 기본 시간에서 차감할 이월 벌점
  carryoverSourceNote    string?
  carriedMinutes         int   // 이월 잔액(버킷 1) — 조건 달성 날 06:00에 '+= 오늘 여유분(todayRemaining) × 비율', 못 채운 날은 그대로 유지(재감쇠 없음)
  todayRemainingSec      int   // (파생) 오늘 여유분(버킷 2) = 오늘 기본 잔여 + 보너스 잔여 − 오늘 사용. 먼저 소진되고 0이 된 뒤에만 carriedMinutes 차감. 06:00 리셋에 0
  carryoverEligibleToday boolean // 오늘 1회 완료 + (점수 조건 설정 시) 기준 점수 충족 여부 (오늘 06:00 이월 자격 판정용)
  completedSessionsToday int   // 오늘 완료한 세션 수 (1회 완료 = 부모가 정한 문항 수를 끝까지 풀어 제출)
  bestSessionScoreToday  int?  // 오늘 완료 세션 최고 점수 — 점수 조건은 max(sessionScore) >= minScorePercent (한 회라도 달성하면 유지)
  streakDays             int
  lastStudyDateKey       string?
  exp                    int
  level                  int
  badges                 [ badgeId ]
  activeRequestId        string?          // pending 시간 요청 1건
  requestCountToday      int
  requestDateKey         string
  readAloudCountToday    int
  readAloudDateKey       string
  challengeState         { dateKey, attemptId, status: "none"|"in_progress"|"succeeded"|"failed",
                           deviceId, questionId }

families/{familyId}/children/{childId}/policyHistory/{entryId}
  updatedBy, updatedByName, updatedAt, policyVersion,
  summary                "기본 시간 40분 → 50분 (월~금)"
  changedFields          [{ field, before, after }]
```

### 2.3 기기 (가족 단위 N:M)

```
families/{familyId}/devices/{deviceId}
  name                   "민서 폰" / "거실 태블릿"
  deviceType             "phone" | "tablet"      // 등록/수정에서 명시 선택
  childIds               [ childId ]             // 1명=개인, 2명 이상=공용 (파생: isShared)
  pairing                { code: "6자리", expiresAt, state: "pending"|"paired"|"revoked", pairedAt }
  pairedDeviceInfo       { model, osVersion, appVersion }
  permissions            { notifications, usageStats, accessibility, overlay, batteryExempt,
                           lockTestPassed }      // boolean
  allowedAppsLocked      [ packageName ]         // 잠금 중 허용 (기본 전화·문자 자동 탐지)
  allowedApps            [ packageName ]         // 기본 시간 사용(시간 차감) 앱
  restrictedApps         [ packageName ]         // 항상 제한 앱
  perAppMaxMinutes       { packageName: minutes } // 기본 시간에만 적용 (0 = 제한 없음)
  installedApps          [ { packageName, label, updatedAt } ]
  installedAppsSyncedAt  ts?
  childDeviceBonusSec    { childId: seconds }    // 자녀+기기 전용 보너스 잔액
  bonusRemainingSec      int                     // 기기 공용 보너스 잔액
  bonusAutoDrawForPersonal boolean                // 기기 공용 자동 차감 토글 (기본 true)
  activeChildId          childId?                 // 공용 태블릿 현재 활성 프로필
  activeSessionId        sessionId?
  online                 boolean
  lastSeenAt             ts
  auditUnseenCount       int
  heartbeat              { intervalMinutes: 120,        // 가변 HeartbeatConfig · 운영 기본 120분(테스트 5/15분)
                           appliedIntervalMinutes: int?, appliedAt: ts?,  // 자녀 기기가 실제 적용한 주기·적용 시각
                           lastHeartbeatAt: ts?, seq: long,
                           guardOk: boolean, adminActive: boolean, permissionsOk: boolean, serviceRunning: boolean }
  uninstallProtection    { deviceAdminActive: boolean,  // 기기 관리자(Device Admin) 방식 — 삭제 방지
                           lastDisabledAttemptAt: ts?, adminDisabledCount: int }
  updatedBy, updatedAt
```

### 2.4 세션 · 증빙(Audit) · 도전미션 잠금 · 요청 · 원장

```
families/{familyId}/sessions/{sessionId}
  childId, deviceId, deviceType
  type                   "quiz" | "challenge" | "diagnosis"
  dateKey                "2026-12-23"
  missionId              string? (challenge일 때)
  attemptId              string  // 멱등키 (중복 제출·재전송 차단)
  state                  "active" | "grading" | "done" | "abandoned"
  startedAt, endedAt
  questions              [ { questionId, kind: "choice"|"short"|"unit_split", prompt, choices?,
                             answer, unitFields?, solutionSteps, source_type (부모 전용),
                             userAnswer, retried: boolean, correct: boolean, scoreWeight, timeMs,
                             readAloudBonusMin? } ]
  result                 { score, correctCount, totalCount, retriedCount,
                           earnedMin, earnedWon, capTrimmed: boolean,
                           ruleSnapshot: { rewardTime, rewardAllowance, dailyChallenge, readAloudBonus } }
  audit                  { required: boolean,            // 공용 기기 true
                           start: { storagePath, capturedAt, uploadState: "local"|"queued"|"uploaded"|"failed" },
                           end:   { storagePath, capturedAt, uploadState: ... },
                           status: "pending_upload" | "uploaded" | "reviewed_ok" | "revoked",
                           reviewedBy: uid?, reviewedAt: ts?, reviewNote: string?,
                           revokedMinutes: int?, revokedWon: int? }

families/{familyId}/challenges/{dateKey}      // 도전미션 선점 문서 (문서 ID = dateKey)
  missionId, childId, attemptId, deviceId, questionId
  state                  "in_progress" | "succeeded" | "failed"
  leaseExpiresAt         ts        // 짧은 선점 만료(~10분) 후 같은 문제·진행 이어받기 가능
  startedAt, endedAt

families/{familyId}/timeRequests/{requestId}
  childId, minutes: 10 | 20 | 30, message, status: "pending"|"approved"|"rejected"|"expired"|"cancelled"
  createdAt, decidedBy, decidedAt, ledgerEntryId

families/{familyId}/usageLedger/{dateKey}               // 일별 집계
  byChild: { childId: sec }, byDevice: { deviceId: sec },
  byApp: { childId: { packageName: sec } }

families/{familyId}/usageLedger/{dateKey}/deltas/{deviceId}_{seq}
  deviceId, seq, childId, deltaSec, windowStart, windowEnd, offline: boolean, applied: boolean

families/{familyId}/ledger/{entryId}
  childId, deviceId?
  kind                   "base_grant"|"earn"|"bonus_child"|"bonus_child_device"|"bonus_device"|
                         "read_aloud"|"challenge_bonus"|"spend"|"revoke"|"penalty"|"carryover"|
                         "allowance_earn"|"allowance_settle"
  minutes?, won?, reason, sessionId?, requestId?, createdBy, createdAt

families/{familyId}/allowanceSettlements/{settlementId}
  childId, amountWon, status: "parent_agreed"|"completed"|"cancelled"|"expired"
  parentUid, parentAgreedAt, childAgreedAt, completedAt

families/{familyId}/lockLogs/{dateKey}/events/{eventId}      // 잠금·정책 외 이벤트 (기기 append-only → 연결 시 전송)
  deviceId, childId?, sessionId?
  seq, ts (기기 시각), serverTs (서버 수신), prevHash, hash   // seq 단조 증가 · 해시 체인으로 변조·누락 탐지
  type                   "LOCK_ON"|"LOCK_OFF"|"BLOCKED_APP"|"GUARD_ESCAPED"|"SETTINGS_ATTEMPT"|
                         "PERM_REVOKED"|"CLOCK_JUMP"|"HEARTBEAT"|"UNVERIFIABLE_GAP"|"ADMIN_DISABLED"
  pkg?                   허용 외 앱 패키지 (BLOCKED_APP·GUARD_ESCAPED)
  trigger?               "notification_click"|"auto_launch"|"other"   // 실제 화면 전환 경로
  recoverMs?             이탈→복귀/종료 소요 ms (GUARD_ESCAPED)
  detail?                권한명·설정 화면 등 부가 정보
  // 알림 수신 자체는 이벤트로 기록하지 않는다 — 실제 화면 전환이 일어난 경우에만 남긴다(§6.8).
```

### 2.5 비공개 Storage (Audit 증빙)

```
Storage (비공개, 가족 부모 UID만 읽기):
  families/{familyId}/audit/{sessionId}/start.jpg     // 480px 전면 JPEG (~25KB)
  families/{familyId}/audit/{sessionId}/end.jpg
  GCS 버킷 수명주기 규칙: age 7일 → Delete (자동 삭제)
  · 푸시 payload·로그·Public 저장소에 경로/URL/사진을 절대 넣지 않는다.
  · 부모 앱은 인증 후 Storage SDK로 내려받아 표시한다.
```

### 2.6 로컬 저장(기기) — 오프라인용

```
SharedPreferences/EncryptedFile (자녀 기기):
  parentPinHash (Keystore) · deviceId · familyId · lastSnapshot(잔액·정책 JSON)
  pendingUsageDeltas[] (seq, deltaSec, windowStart, windowEnd, childId)   // 1분 델타 큐
  pendingAuditPhotos[] (암호화: sessionId, slot, jpeg, capturedAt)          // 오프라인 증빙 큐
  pendingRewardCommits[] (attemptId, sessionId payload)
  pendingRequests[]       // 오프라인 시간 요청 큐 (연결 시 전송, 대기 1건 규칙은 서버가 최종)
  pinFailCount, pinLockedUntil
  pendingLockEvents[]     // append-only 해시 체인(seq, ts, type, pkg?, trigger?, recoverMs?, prevHash, hash)
  lockEventSeq, lastHeartbeatAt
  appliedHeartbeatIntervalMin, appliedHeartbeatAt   // 자녀 기기가 실제 적용한 가변 HeartbeatConfig 주기·적용 시각
  selectedChildId         // 부모 홈(P02)에서 마지막으로 선택한 자녀(재실행에도 유지)
  local.lastSelectedChildId, local.deviceAdminActive
```

---

---

## 3. 화면 목록 · 네비게이션 흐름

### 3.1 화면 인벤토리 (전 18화면 + 공통 다이얼로그 + 홈 위젯 2종 초안 §5 W01·W02)

| ID | 화면 | 모드 | 핵심 목적 | 진입 | 이탈(다음) |
|---|---|---|---|---|---|
| **S00** | 스플래시 / 자동 라우팅 | 공통 | 연결 상태에 따라 첫 화면 결정 | 앱 실행 | S01·P01·P02·C00·C01·C05 |
| **S01** | 역할 선택 | 공통 | 부모/아이 선택 (테스트 모드 켜짐 시 샘플 가족 진입) | S00(미연결) | P01(부모) · C02(자녀) · 테스트 모드 시 샘플 가족(P02/C01) |
| **P01** | 부모 온보딩 / 가족 생성·합류 | 부모 | PIN 설정, 가족 생성·합류, 자녀 추가 | S01·첫 부모 진입 | P02 · P03(기기 추가) |
| **P02** | 부모 홈 (자녀 카드 서클 스와이프 + 3박스) | 부모 | 선택 자녀 1명 = 카드 1장 원형 무한 좌우 스와이프. 3개 컴팩트 박스(① 아이 정보·잔여 시간·heartbeat 생존/가드 상태 ② 오늘 문제풀이 이력 요약 ③ 아이별 보상 설정 현황)의 버튼으로 상세 1-hop 이동. `childId` 스코프 불변. 확인할 일(요청 승인·Audit·이상 의심) | P01·S00·D00 | P03·P04·P05·P06·P07·P08(⚙️ 공통 설정) · P02→P07/P06/P04 상세 1-hop · 미리보기 → C01 |
| **P03** | 기기 등록·관리 & 페어링 코드 | 부모 | 기기 유형·이름·연결 자녀 선택, 6자리 코드 발급, 해제 | P02·P08 | P05(허용 앱) · 코드 화면 |
| **P04** | 자녀 정책 설정 | 부모 | 단일 공유 정책 편집 + 변경 이력 + 잔여 시간 이월 옵션 | P02(하단 박스 `[설정 변경]`) | 저장 후 P02/유지 |
| **P05** | 기기별 허용 앱 · 제한 앱 관리 | 부모 | 잠금 중 허용 앱 / 일반 허용·제한 앱 / 앱별 최대 시간 | P03·P08 | 저장 후 이전 화면 |
| **P06** | 사후 Audit · 리포트 & 벌점 처리 | 부모 | 학습 리포트, 증빙 사진 비교, 회수·벌점·이월, 용돈 정산 동의, 기기 타임라인 | P02(중단 박스 `[이력 보기]`·확인할 일) | 뒤로 P02 |
| **P07** | 보너스 지급 시트 | 부모 | 스코프 3종 선택해 시간 보너스 지급 | P02 상단 박스 `[보너스]` | 지급 후 P02 |
| **P08** | 공통 설정 (⚙️) | 부모 | Google 계정/로그인, 동기화 상태, 기기/페어링, 테스트 모드, 삭제 방지(기기 관리자), `HeartbeatConfig` 주기, **`아이 추가` 전용**, 부모 PIN·가족 이름·업데이트 확인 | P02 우측 상단 `⚙️` | P03 · 뒤로 P02 |
| **C00** | 공용 태블릿 프로필 선택 + 시작 증빙 촬영 | 자녀(공용) | 큰 아바타 선택 → 시작 셀카 1장 → C01 | S00·C01(전환) | C01 |
| **C01** | 자녀 홈 | 자녀 | 남은 시간 게이지, 문제 풀기/도전미션/시간 요청, 스트릭, 이월 예정 안내 | S00·C00·C02·C04·미리보기 | C03 · C05 · C02 · C00(전환) · P02(부모 인증 D00/미리보기 종료) |
| **C02** | 자녀 단말 온보딩 | 자녀(신규) | 코드 입력 + 권한 5단계 + 1분 잠금 테스트 + 레벨 진단 | S01(아이) · P01 코드 | C01 |
| **C03** | 문제 풀이 (한 화면 1문항) | 자녀 | 1문항씩 풀이, TTS, 오답 다시 풀기 50% | C01·C05 | C04 · C01(종료) |
| **C04** | 채점 직전 증빙 촬영 → 결과·해설·따라 읽기 보너스 | 자녀 | 증빙 촬영, 결과 3카드, 해설·따라 읽기 보너스 | C03 마지막 문제 | C01 · C05(0분) |
| **C05** | 시간 만료 잠금 화면 | 자녀 | 0분 도달, 허용 앱 바로가기, 문제 풀기, 시간 요청, 부모 PIN 해제, 잠금 유지(워치독) | 시간 0 도달·C01 진입 시 0분 | C03 · 요청 시트 · C01(해제) |
| **C06** | 앱 업데이트 다이얼로그 | 공통 | 새 Release 안내·다운로드·설치 | 앱 시작 시 자동·S01·P08 `[업데이트 확인]` | 닫기 · 설치 화면 |
| **D00** | 부모 PIN 6자리 게이트 (공통 다이얼로그) | 공통 | 자녀→부모 전환, 잠금 해제, 첫 PIN 설정 | C01 `[부모 모드]`, C05 `[부모님 잠금 해제]`, P01 | 성공 시 대상 화면 |
| **D01** | 시간 요청 시트 (C01/C05에서) | 자녀 | 10/20/30분 + 한 줄 메시지 | C01 `[시간 요청]`, C05 `[부모님께 시간 요청]` | 요청 전송 후 C05/C01 |
| **D02** | 벌점·회수 확인 시트 (P06 내) | 부모 | 대상 자녀·차감량·이월 미리보기 | P06 `[기본 시간 벌점]` | 확정 후 P06 |
| **D03** | 용돈 정산 동의 시트/화면 | 부모·자녀 | 양쪽 동의로 전액 정산 | P06 `[정산 요청]`, C01 용돈 카드 | 완료 후 각 홈 |
| **W01** | 아이용 홈 위젯 (초안) | 자녀 | 새싹 곰돌이 표정 + 남은 시간 + 얇은 게이지 + `오늘 3/5` + `문제 풀기` 1버튼 | 런처 위젯 추가 (`4×1`/`2×2`) | 앱 C03/C00(공용) |
| **W02** | 부모용 홈 위젯 (초안) | 부모 | 자녀별 한 줄 요약(잔여 시간·오늘 적립·heartbeat 상태) + `확인 대기 N건` 칩 | 런처 위젯 추가 (`4×2`/`2×2`) | 앱 P02(그 자녀 카드 선택) · 부모 인증 |

> 홈 위젯 2종은 **초안**이며 다음 묶음에서 구현한다 — 상세 §5 W01·W02. 화면 ID 규칙: **P02 = 부모 홈**(진행 중 채팅에서 'P01 부모 홈'으로 통칭된 화면), P01 = 부모 온보딩.

### 3.2 전체 네비게이션 흐름도

```
                                   [앱 실행]
                                       │
                                       ▼
                                 ┌───────────┐
                                 │    S00    │  스플래시 · 자동 라우팅
                                 └─────┬─────┘
        ┌──────────────┬───────────────┼────────────────┬─────────────────┐
        │ 미연결/로그아웃│ 부모 세션 있음  │ 개인 자녀(폰) 연결│ 공용 태블릿 연결   │
        ▼              ▼               ▼                ▼
   ┌─────────┐    ┌─────────┐    ┌─────────┐      ┌─────────┐
   │  S01    │    │ P01(가족 │    │  C01    │      │  C00    │ 프로필 선택
   │ 역할선택 │    │ 없으면)  │    │ 자녀 홈  │      │ +시작증빙│
   └──┬───┬──┘    │ 아니면P02│    └────┬────┘      └────┬────┘
      │   │       └────┬────┘         │ 0분이면 C05    │ 선택 즉시 촬영
 ┌────┘   └────┐       │              │                ▼
 │부모예요       │아이예요│             │           ┌─────────┐
 ▼              ▼       ▼              │           │  C01    │
┌──────────┐  ┌──────────────┐         │           └────┬────┘
│ P01      │  │ C02 온보딩     │         │                │
│ PIN설정→  │  │ (코드·권한5·   │         │                │
│ 가족생성/ │  │  잠금테스트·   │         │                │
│ 합류→자녀 │  │  레벨진단)     │         │                │
│ 추가      │  └──────┬───────┘         │                │
└────┬─────┘         └─────────────────┴────────────────┘
     │                                    ▼
     ▼                            ┌────────────────────────────┐
┌──────────┐   ⚙️P08 공통설정     │           C01 자녀 홈        │
│   P02    │────────────────────▶│  남은시간 게이지·동시사용배너   │
│부모 홈(3박스)│  아이 추가·계정·기기  │  [문제 풀기]                 │
│ 서클 스와이프│◀─── 코드 발급 ────┐  │  [오늘의 도전미션 +2단계]      │
└──┬──┬──┬──┘                  │  │  [시간 요청]  스트릭·도장판    │
   │  │  │                     │  │  [부모 모드](어른게이트 D00)   │
   │  │  │  ┌──────────────────┴┐ └───┬───────────┬──────────┬───┘
   │  │  └─▶│ P03 기기 등록·관리   │     │문제 풀기    │시간 요청  │0분 도달 / 부모 PIN
   │  │     │ 📱폰/📲태블릿 선택   │     ▼           ▼          ▼
   │  │     │ 연결 자녀 체크(1..N) │ ┌─────────┐ ┌───────┐ ┌─────────┐
   │  │     │ 6자리 코드 발급      │ │  C03    │ │  D01  │ │  C05    │
   │  │     └──────────┬────────┘ │ 문제풀이 │ │시간요청│ │ 잠금화면 │
   │  │                ▼          │ 1화면1문항│ │10/20/30│ │허용앱·요청│
   │  │     ┌─────────────────┐   └────┬────┘ └───┬───┘ │문제풀기·PIN│
   │  │     │ P05 허용앱·제한앱 │        │ 마지막 문항│   └──┬───┬──┘
   │  │     └─────────────────┘        ▼           │      │   │
   │  │                           ┌─────────┐      │   C03│   │D00 성공→bonus 입력→C01
   │  ├──▶ P04 자녀 정책 설정     │  C04    │      │      │
   │  │   (단일공유정책+변경이력)    │증빙촬영→  │      ▼      │
   │  │                           │결과·해설· │   승인/거절 ◀── 부모 P02 요청 카드
   │  │                           │따라읽기보너스│
   │  │                           └────┬────┘
   │  │                                └──▶ C01 / C05
   │  ├──▶ P06 사후 Audit·리포트·벌점
   │  │   (증빙2장 비교·회수·벌점·용돈정산)
   │  ├──▶ P07 보너스 지급 시트 (3종 스코프 · 상단 박스 `[보너스]`)
   │  ├──▶ P08 ⚙️ 공통 설정 (계정·동기화·기기/페어링·테스트 모드·삭제 방지·HeartbeatConfig·아이 추가 전용)
   │  │
   │  └──▶ [아이 화면 보기] 부모 미리보기 ──▶ C01 (상단 고정 바 · 부작용 차단)
   │                                        [부모 모드로 돌아가기] ──▶ P02
   │
   └── 박스 버튼 → 상세 1-hop (상세 페이지 안에 다른 페이지로 가는 버튼·자녀 선택기 금지, childId 스코프 불변)

공용 태블릿 C01 헤더 [프로필 바꾸기] ──▶ C00 (전환 시 새 시작 증빙 촬영)
홈 위젯(초안) W01 아이용 ──▶ C03 `문제 풀기`(공용은 C00)  /  W02 부모용 ──▶ P02 그 자녀 카드 선택(부모 인증)
```

### 3.3 자동 라우팅 규칙 (S00)

| 우선순위 | 조건 | 목적지 |
|---|---|---|
| 1 | 부모 모드 세션 있음 && 가족 없음 | **P01** |
| 2 | 부모 모드 세션 있음 && 가족 있음 | **P02** |
| 3 | 자녀 기기 연결됨 && 공용 기기(`childIds.size >= 2`) | **C00** |
| 4 | 자녀 기기 연결됨 && 개인 기기(`childIds.size == 1`) && 남은 시간 > 0 | **C01** |
| 5 | 자녀 기기 연결됨 && 개인 기기 && 남은 시간 == 0 | **C05** |
| 6 | 연결 정보 없음(첫 실행·초기화) | **S01** |
| 7 | 테스트 모드(`demo == true`) | 마지막 테스트 역할 유지, 없으면 **S01** |

- 라우팅 데이터는 로컬 스냅샷 우선으로 판단하고, 서버 갱신은 뒤에서 이어서 한다(최대 대기 `1.5초`).
- 업데이트 확인(C06)은 라우팅 이후 백그라운드로 조용히 수행한다.

### 3.4 무페어링 테스트 모드 (정식 빌드 포함 — 설정에서 부모 인증 후 토글)

> Sanghun 지시(2026-12-23): *"일단 당분간은 페어링 과정 없이 자녀 부모 선택하면 페어링된 채로 전환해가면서 테스트 가능하게 해줘."*
> Sanghun 결정(2026-12-23): *"정식 빌드에도 두되 부모 인증 뒤 설정에서만 켜기"* — 켜져 있으면 화면에 테스트 모드임을 표시하고, 자녀가 임의로 부모 모드에 들어가는 경로는 막는다.

**동작**

1. **S01에서 `[부모예요]` 또는 `[아이예요]`를 누르자마자** 6자리 코드·페어링·권한 온보딩을 **건너뛰고** 샘플 로컬 가족으로 연결된 상태로 진입한다(테스트 모드가 켜져 있을 때).
   - `[부모예요]` → 샘플 가족의 **P02 부모 홈** 바로 진입 (부모 PIN은 테스트라 `000000` 안내 배지 또는 게이트 생략, 상단 `테스트 모드 켜짐` 표시).
   - `[아이예요]` → 샘플 가족의 **C00(공용 태블릿 시나리오) 또는 C01(개인 폰 시나리오)** 선택 없이 데모 프로필로 바로 진입. 헤더 `[역할 전환]`으로 부모/자녀·프로필을 오간다.
2. **샘플 데이터**(가상 인물, Public 저장소에 안전)
   - 가족 `demo-family` · 보호자 `엄마`, `아빠`(공유 정책 1개)
   - 자녀 `민서`(초2, 난이도 3, 프로필 색 coral), `서연`(초1, 난이도 1, 프로필 색 mint)
   - 기기 `민서 폰`(📱 phone, childIds=[민서]) · `거실 태블릿`(📲 tablet, childIds=[민서, 서연] → 공용)
   - 샘플 문제팩(기존 `pack-sample.json`), 샘플 세션·증빙 placeholder 이미지(실제 인물 사진 금지 — 중성적 실루엣/마스코트), 샘플 원장
3. **자유 전환**
   - 테스트 모드가 켜져 있는 동안 모든 화면 상단에 고정 `테스트 모드 바`: `테스트 모드 켜짐 · [부모 ↔ 자녀] · [프로필: 민서 ▾]`.
   - 부모 → 자녀 전환은 자유롭게. 자녀 → 부모 모드 전환은 테스트 모드에서도 **부모 인증(`D00`)을 거친다** — 자녀가 임의로 부모 모드에 들어갈 수 없다.
4. **데이터 저장**: 테스트 모드의 모든 쓰기는 로컬 샘플 저장소(메모리/SharedPreferences)에만 남기고 실제 Firestore/Storage에 쓰지 않는다(증빙 사진 업로드도 로컬 가짜 슬롯).

**노출·토글 규칙 (정식 빌드 포함)**

- 상수/플래그: `PAIRING_REQUIRED` (기본값 **true**), `DEMO_FREE_SWITCH` (기본값 **false**).
- **`DEMO_FREE_SWITCH`는 정식(release) 빌드에도 포함**한다. 토글은 **부모 인증(`D00`) 뒤의 공통 설정 페이지(P08 — P02 우측 상단 `⚙️`)** 안에만 두고, S01 화면에는 테스트 진입 버튼을 두지 않는다.
- `DEMO_FREE_SWITCH = true`(테스트 모드 켜짐)이면 S01의 부모/아이 카드가 샘플 가족으로 바로 진입하고, 앱 전 화면 상단에 `테스트 모드 켜짐` 표시를 띄운다. `false`(기본값)면 정식 흐름으로 동작한다.
- `PAIRING_REQUIRED = true`로 전환하는 순간 P03(6자리 코드 발급)·C02(6자리 코드 입력) 화면과 권한 5단계가 그대로 정식 흐름으로 동작한다(이 문서에서 동일하게 설계됨 — 삭제하지 않는다).
- 테스트 모드가 꺼져 있으면 S01에는 `[6자리 코드로 연결하기]` 정식 연결 경로만 노출한다.

### 3.5 정식 부모 미리보기 (`부모 미리보기` — 정식 빌드 포함)

> Sanghun 확정(2026-12-23): 정식 배포에서도 부모가 P02 상단 박스의 `[아이 화면 보기]`를 눌러 그 자녀의 C01을 볼 수 있다.

- **진입**: P02 상단 박스의 `[아이 화면 보기]` 버튼 (또는 자녀 카드 길게 누르기 메뉴).
- **상단 고정 바(항상 표시)**: `미리보기 중 (민서 ▾) · [부모 모드로 돌아가기]` — `sky` 배경, 높이 `44dp`, 스크롤해도 고정.
  - **자녀 빠른 전환**: `(민서 ▾)` 드롭다운으로 가족의 다른 자녀로 바로 전환(서연 등) — 프로필 색·이름이 바뀌고 그 자녀의 C01이 열린다.
- **부작용 차단(기본값 — 필수)**: 미리보기에서는 `previewMode = true`로 다음을 모두 막는다(사용자가 나중에 따로 고르지 않는 한 기본은 "부작용 없음").
  - 증빙(Audit) 셀카 촬영·업로드 없음 (C00 촬영 생략, 세션 `audit.required = false`, 기록 없음)
  - 도전미션 서버 선점 없음 (`challenges/{dateKey}` 쓰기 금지, 시작 버튼 비활성 + `미리보기에서는 도전미션을 시작할 수 없어요`)
  - 실제 보상 적립·차감·사용 델타 원장 기록 없음 (잔액 변동 없음, C03/C04는 체험용으로 표시만)
  - 시간 요청 전송 불가 (`미리보기에서는 요청을 보낼 수 없어요`)
  - 잠금 화면(C05) 진입 시 실제 잠금 아님을 표시(`미리보기`)하고 `[부모 모드로 돌아가기]`만 활성
- **미리보기에서 할 수 있는 것**
  - **문제 직접 풀어 보기(테스트 풀이)**: C03·C04를 그대로 체험할 수 있고, 채점 결과·해설·오답 표시까지 실제와 동일하게(단, 원장·잔액 변동 없음). 아이가 "이 문제 이상해"라고 할 때 부모가 바로 재현·확인하는 용도.
  - **문항 디버그 정보(미리보기 전용 표시)**: C03 문제 카드 하단 접힌 줄에 `QID: pack-math-g2-01-003 · 출처: 템플릿` (문제 `id` + `source_type` 태그 + `rights_status`) — **부모 미리보기에서만** 표시되고 자녀 실제 화면에는 절대 보이지 않는다.
  - **`[문제 신고/검토]` 버튼**: 미리보기 C03·C04에만 노출. 탭 → 문항 검토 시트(`문항 ID · 출처 · 정답 · 풀이 단계 · 지금까지 신고 수`) + `[이 문항 신고 접수]`/`[비활성화 요청]` → `families/{familyId}/questionReports`에 기록(부모 전용).
- **종료**: `[부모 모드로 돌아가기]` 탭 → P02 (부모 PIN 재입력 불필요 — 부모가 이미 인증된 세션).
- **반대 방향(Child → Parent)은 정식 빌드에서 항상 부모 PIN 게이트(D00)로만** — 미리보기 바가 없거나 자녀 화면에서 `[부모 모드]`를 눌러도 D00 없이 절대 넘어가지 않는다.
- **데이터**: `previewMode`는 화면 상태 플래그(영속 아님). 미리보기 세션은 `sessions`에 저장하지 않는다.

### 3.6 뒤로 가기(Back) 규칙

| 화면 | 뒤로 가기 동작 |
|---|---|
| S00 | (없음) |
| S01 | 앱 종료(2회 눌러 종료 안내) |
| P01 | S01로 (입력값 확인 다이얼로그 — 온보딩 중에만. 가족 생성 완료 후 백스택 제거) |
| P02 | 앱 종료(런처로). 부모 모드 백스택은 P02에서 끝 |
| P08/P03/P04/P05/P06/P07 | P02(또는 직전 부모 화면). 미저장 변경이 있으면 `저장하지 않고 나갈까요?`. P02 복귀 시 선택 `childId` 유지 |
| C00 | 공용 태블릿: 앱 종료 (프로필 미선택) |
| C01 | 공용 태블릿 → C00(프로필 바꾸기 확인) / 개인: 앱 종료(런처). 미리보기 → P02. **역할 선택(S01)·부모 모드로 절대 점프하지 않음** |
| C02 | S01 |
| C03 | 확인 다이얼로그 `그만 풀까요? 지금까지 푼 문제는 저장되지 않아요.` → C01 |
| C04 | C01 (결과는 이미 확정) |
| C05 | 없다(잠금 화면). 뒤로 가기 무시 |
| C06 | 다이얼로그 닫기 |

**뒤로가기 모드 격리 (Back-stack isolation) — 확정 v1.3**

1. **역할 전환은 명시적 버튼으로만**: 자녀 → 부모는 항상 `[부모 모드]`/`[부모님 잠금 해제]` → `D00` 부모 PIN 인증을 거친다(미리보기의 `[부모 모드로 돌아가기]`는 이미 인증된 부모 세션). 부모 → 자녀는 `[아이 화면 보기]`(미리보기, §3.5) 또는 테스트 모드 바의 `[부모 ↔ 자녀]` 버튼으로만. **Back 키·제스처로는 모드가 바뀌지 않는다.**
2. **백스택 절단**: 모드/역할 화면에 진입할 때 이전 역할 화면을 백스택에서 완전히 제거한다(`popUpTo(뒤로가기 시작점, inclusive = true)` / 별도 Task로 시작). 자녀 홈(C01)에서 뒤로가기 → **앱 종료/런처**(개인 기기) 또는 **C00**(공용 태블릿)으로만 가고 역할 선택(S01)·부모 모드(P02/P08)로 점프하지 않는다. 부모 홈(P02)에서 뒤로가기 → 앱 종료.
3. **테스트 모드에서도 동일** — 상단 테스트 모드 바의 명시적 버튼으로만 전환하고, 자녀 → 부모 전환은 `D00`을 거친다.
4. 화면 좌상단 `[←]`도 Back 키와 같은 규칙을 따른다.

---

## 4. 공통 상태 정의 · State Matrix

### 4.1 상태 코드

| 코드 | 뜻 | 공통 표현 |
|---|---|---|
| `LOADING` | 데이터 로드 중 | 카드 스켈레톤(회색 둥근 블록) 또는 상단 얇은 진행 바. 1.5초 이상이면 `불러오는 중이에요…` |
| `EMPTY` | 표시할 데이터 없음 | `mascot_default` 96dp + 제목 + 설명 + `[~하기]` 주 버튼 |
| `ERROR` | 로드/저장 실패 | `mascot_retry` 96dp + `잠시 문제가 생겼어요` + `[다시 시도]` |
| `OFFLINE` | 네트워크 없음 | 최상단 `OfflineBanner` + 로컬 스냅샷으로 화면 표시. 서버가 필요한 버튼은 비활성 + 짧은 안내 |
| `PERMISSION_MISSING` | 권한/연결 부족 | 해당 카드에 `warn` 배너 + `[설정 열기]`/`[권한 허용]`/`[코드 다시 보기]` |
| `CAP_REACHED` | 오늘 보상 상한 도달 | `butter` 배너 `오늘은 보상 시간을 다 받았어요` + 연습 모드 전환 |
| `PREVIEW` | 부모 미리보기 | 상단 고정 바 `미리보기 중 (민서) · [부모 모드로 돌아가기]` + 부작용 차단 |

### 4.2 오프라인 동작 요약

| 기능 | 오프라인 가능? | 동작 |
|---|---|---|
| 자녀 홈·남은 시간 표시 | 가능 (마지막 동기화 기준) | 로컬 차감 계속, 1분 델타 큐에 적립 → 연결 시 서버 원장에 합산 |
| 문제 풀이(C03) 일반 문제 | 가능 | 문제팩은 assets/로컬 캐시. 결과·보상은 `pendingRewardCommits`에 저장 후 연결 시 멱등 확정 |
| 도전미션 | **불가** (온라인 전용) | `인터넷에 연결되면 도전미션을 시작할 수 있어요` |
| 채점 직전 증빙 촬영(공용) | 가능 | 촬영은 필수, 사진은 암호화 로컬 큐 → 연결 시 업로드. 보상 확정은 업로드/큐 등록이 있어야 진행 |
| 시간 요청 전송 | 큐잉 | `연결되면 부모님께 전달돼요` 로컬 큐 → 연결 시 전송(대기 1건은 서버가 최종 판정) |
| 부모 PIN 해제·보너스 입력 | 가능 | 기기 내 Keystore 해시 검증, 로컬 원장 기록 후 연결 시 동기화 |
| 부모 모드 저장·승인·보너스 지급·벌점·정산 | 불가 | `인터넷에 연결되면 할 수 있어요` 버튼 비활성 |
| 증빙 사진 보기(부모) | 불가 | `증빙 사진은 연결되면 볼 수 있어요` |
| 업데이트 확인(C06) | 불가 | 조용히 실패(수동 확인 시 토스트) |

### 4.3 푸시·알림 규칙

- 자녀 기기 상시 알림: 잠금 중 `풀고놀이 · 오늘 시간 끝 · 문제를 풀면 더 쓸 수 있어요`, 사용 중엔 남은 시간 요약(5분 단위 갱신) + `보호 중` 표시.
- 부모 푸시: `시간 요청 도착`, `증빙 확인 필요`(사진 URL을 payload에 직접 넣지 않고 `sessionId`만), `오답 따라 읽기 보너스 부모 확인 요청` 등. 탭하면 인증 후 해당 화면(P02/P06)으로.
- **비허용 앱 알림은 뜬 것만으로 잠그지 않는다** — 헤드업 팝업 등은 잠금 화면을 가리지 않게 조용히 숨기고 무시한다. 잠금 중에는 알림 클릭·자동 실행 등으로 **실제 화면이 허용 외 앱으로 전환된 경우에만** 워치독이 감지해 즉시 재잠금한다. 사용 시간이 만료된 앱의 지나가는 알림은 그대로 두고, 실제 화면 전환이 일어난 경우에만 몇 초 뒤 종료 체감 처리한다(§6.8).
- 알림 권한이 없으면(PERMISSION_MISSING) 배너로 안내.

---

## 5. 화면별 상세 기획 (S00~C06)

> 각 화면: **개요 → 필요 데이터 → 와이어프레임 → 구성 요소·카피 → 상태 매트릭스 → 예외·엣지** 순서.
> 공통 토큰·컴포넌트는 §1, 공통 상태 코드는 §4, 공통 로직은 §6을 따른다.

---

### S00 스플래시 / 자동 라우팅

**개요** — 앱 실행 직후 1.5초 이내에 연결 상태·역할을 판단해 첫 화면으로 보낸다. 업데이트 확인은 뒤에서 조용히 수행.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 로컬 연결 상태 | `local.deviceId`, `local.familyId`, `local.role` (`parent`/`child`/`none`), `local.demo` | 라우팅 분기 |
| 가족 존재 | `families/{familyId}` 존재 여부, `parents/{parentUid}.role`, `policyVersion` | P01 vs P02 |
| 자녀 잔액 스냅샷 | `child.baseRemainingSec`, `child.childWideBonusSec`, `device.childDeviceBonusSec[childId]`, `device.bonusRemainingSec`, `device.bonusAutoDrawForPersonal` | 0분 여부(C05) 판단 |
| 기기 구성 | `device.deviceType`, `device.childIds` (`size>=2` → 공용), `device.activeChildId` | 개인 C01 vs 공용 C00 |
| 앱 버전 | `BuildConfig.VERSION_NAME`, `VERSION_CODE` | 하단 표기, C06 확인 |

**와이어프레임**

```
┌──────────────────────────────┐
│                              │
│                              │
│        ( mascot_default )    │
│              180dp           │
│                              │
│            풀 고 놀 이         │
│      문제 풀고 놀이 시간 찾기    │
│                              │
│         ●  ○  ○              │
│       불러오는 중이에요…        │
│                              │
│                              │
│       v0.5.0 (0.5.0+5)       │
└──────────────────────────────┘
```

**구성 요소**

| # | 요소 | 내용/카피 | 동작 |
|---|---|---|---|
| 1 | 배경 | `bg_cream` `#FFF6EB` 전체 화면 | — |
| 2 | 마스코트 | `mascot_default.webp` 180dp, 중앙 | — |
| 3 | 앱 이름 | `풀고놀이` 32sp Bold `ink` | — |
| 4 | 부제 | `문제 풀고 놀이 시간 찾기` 15sp `ink_muted` | — |
| 5 | 로딩 | 점 3개 애니메이션 + `불러오는 중이에요…` | 최대 1.5초 후 라우팅 |
| 6 | 버전 | `v{versionName} ({versionName}+{versionCode})` 12sp `ink_muted` | 3회 연속 탭 → 부모 진단 정보(개발 빌드) |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `LOADING` | 앱 시작~로컬 스냅샷 로드 전 | 기본 레이아웃 + 로딩 점 | 1.5초 타임아웃 시 캐시 기준으로 라우팅 |
| `OFFLINE` | 네트워크 없음 | 로딩 문구 `오프라인 상태예요. 저장된 정보로 시작할게요` | 로컬 스냅샷으로 라우팅, 다음 화면 상단 배너 |
| `ERROR` | 로컬 스냅샷 파싱 실패 | `저장된 정보를 읽지 못했어요` + `[처음부터 시작]` | S01 |
| 라우팅 | §3.3 표 우선순위 | 자동 이동 | 페이드 전환 200ms |
| 업데이트 | 새 Release 있음 | 라우팅 후 C06 표시 | 백그라운드 확인, 실패 시 조용히 무시 |

**예외·엣지** — 세션 만료(부모 로그아웃) → S01. 테스트 모드(`demo=true`) → 마지막 역할 유지. 가족 문서가 삭제된 경우 → 로컬 정리 후 S01.

---

### S01 역할 선택

**개요** — 처음 실행이거나 연결 정보가 없을 때 부모/아이 중 하나를 고른다. 테스트 모드(`DEMO_FREE_SWITCH=true`, 설정에서 부모 인증 후 켬)가 켜져 있으면 각 카드가 무페어링 샘플 가족으로 바로 진입한다(§3.4). S01에는 별도 테스트 진입 버튼이 없다.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 플래그 | `DEMO_FREE_SWITCH` (정식 빌드 포함 · 설정에서 부모 인증 후 토글, 기본 false), `PAIRING_REQUIRED` | 테스트 모드 켜짐 시 카드 탭 → 샘플 가족 바로 진입 여부 |
| 부모 PIN 존재 | `local.parentPinHash` 설정 여부 | 부모 카드 탭 시 P01(PIN 설정) vs D00(PIN 입력) |
| 초대 코드 대기 | `families/{familyId}/devices/*/pairing.state == "pending"` (자녀 기기 기준 있으면) | 아이 카드 부제 |

**와이어프레임**

```
┌──────────────────────────────┐
│        ( mascot_default )    │
│              120dp           │
│            풀고놀이            │
│  아이가 문제를 풀면 놀이 시간이   │
│           생겨요!             │
│                              │
│ ┌────────────┐ ┌────────────┐ │
│ │   (👨‍👩‍👧)     │ │   (🧒)      │ │
│ │  부모예요    │ │  아이예요     │ │
│ │ 아이를 등록하고│ │ 문제를 풀고   │ │
│ │ 규칙을 정해요 │ │ 시간을 벌어요 │ │
│ └────────────┘ └────────────┘ │
│                              │
│  처음이면 부모님이 먼저 시작해    │
│  주세요.                      │
│                              │
│                              │
│                              │
│  아이 기기에 코드가 있나요?      │
│  [ 6자리 코드로 연결하기 ]       │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 마스코트 | `mascot_default.webp` 120dp | — |
| 2 | 타이틀 | `풀고놀이` 30sp Bold | — |
| 3 | 부제 | `아이가 문제를 풀면 놀이 시간이 생겨요!` | — |
| 4 | 부모 카드 | 제목 `부모예요` / 부제 `아이를 등록하고 규칙을 정해요` | 크림 카드(외곽선 2dp, 3D 립, 높이 ≥ 140dp, 왼쪽 coral 강조). 탭 → PIN 있으면 D00 → P02, 없으면 P01(PIN 설정 2회) |
| 5 | 아이 카드 | 제목 `아이예요` / 부제 `문제를 풀고 시간을 벌어요` | 같은 크기, 민트 강조. 탭 → 테스트 모드(`DEMO_FREE_SWITCH=true`)면 샘플 가족 진입, 아니면 `PAIRING_REQUIRED`면 C02 |
| 6 | 하단 안내 | `처음이면 부모님이 먼저 시작해 주세요.` 13sp `ink_muted` | — |
| 7 | 테스트 모드 (버튼 없음) | — | S01에는 테스트 진입 버튼을 두지 않는다. 테스트 모드는 **공통 설정 페이지(P08, 부모 인증 `D00` 뒤)의 `테스트 모드` 토글**로만 켠다. `DEMO_FREE_SWITCH=true`면 4·5번 카드가 샘플 가족으로 바로 진입하고 상단 `테스트 모드 켜짐` 표시 (§3.4). 정식 빌드에서도 동일 |
| 8 | 코드 연결 | `아이 기기에 코드가 있나요?` + `[6자리 코드로 연결하기]` | C02(코드 입력). 테스트 모드(`DEMO_FREE_SWITCH=true`)면 숨김 |
| 9 | 업데이트 확인(선택) | 우하단 작은 글씨 `업데이트 확인` | 수동 C06 확인 |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| 기본 | 연결 정보 없음 | 위 레이아웃 | — |
| `DEMO_FREE_SWITCH=true` (테스트 모드 켜짐) | 공통 설정(P08)에서 부모 인증(`D00`) 후 켠 상태 | 상단 `테스트 모드 켜짐` 표시, 4·5번 카드 = 샘플 가족 진입 | 즉시 샘플 가족으로 연결 → P02/C01 |
| 부모 PIN 잠금 중 | `local.pinLockedUntil > now` | 부모 카드 탭 시 D00에 `30초 뒤 다시 시도` | 키패드 비활성 |
| 코드 만료 | 초대 코드 만료 | `코드가 만료됐어요. 부모님께 새 코드를 받아 주세요` | C02 입력 화면에서 처리 |

**예외·엣지** — 이미 연결된 기기에서 S01로 오는 경우는 "연결 해제" 후에만 가능. 두 버튼 더블탭 방지(300ms 잠금).

---

### P01 부모 온보딩 / 가족 생성·합류

**개요** — 부모 첫 진입. ① 부모 PIN 6자리 설정 → ② 새 가족 만들기 또는 공동 보호자 합류 → ③ 자녀 추가(반복) → ④ 기기 추가 진입.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 부모 PIN(로컬) | `local.parentPinHash` | 6자리 설정(2회 입력 일치) |
| 가족 문서 | `families/{familyId}` (`displayName`, `createdBy`, `policyVersion`) | 새 가족 생성 |
| 부모 문서 | `families/{familyId}/parents/{parentUid}` (`displayName`, `role: owner/co_parent`, `joinedAt`) | 보호자 등록 |
| 합류 코드 | `family.joinCode.code`, `family.joinCode.expiresAt` | 공동 보호자 합류 |
| 자녀 문서 | `families/{familyId}/children/{childId}` (`name`, `grade`, `avatarColor`, `difficultyLevel`) | 자녀 카드 추가 |
| 기기 초안 | `families/{familyId}/devices/{deviceId}` (`name`, `deviceType`, `childIds`, `pairing.code`) | P03 진입 |

**와이어프레임 (③ 자녀 추가 단계)**

```
┌──────────────────────────────┐
│ [←]  우리 가족 만들기    1/3   │
│ ──────●───────               │
│                              │
│  우리 가족 이름                 │
│  ┌────────────────────────┐  │
│  │ 우리 가족               │  │
│  └────────────────────────┘  │
│                              │
│  보호자 이름 (별명)             │
│  ┌────────────────────────┐  │
│  │ 엄마                   │  │
│  └────────────────────────┘  │
│                              │
│  ○ 새 가족으로 시작            │
│  ○ 6자리 코드로 기존 가족에 합류  │
│                              │
│  ──────────────────────────  │
│  등록된 자녀 (1명)             │
│  ┌────────────────────────┐  │
│  │ (민)  민서 · 초2 · 난이도 3 │  │
│  │      [✏️][🗑]           │  │
│  └────────────────────────┘  │
│  [ + 자녀 추가 ]             │
│                              │
│  [ 다음: 기기 연결하기 ]        │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 단계/요소 | 카피 | 동작 |
|---|---|---|---|
| 1 | PIN 설정 (단계 0) | `부모님만 쓸 6자리 PIN을 정해 주세요` / `한 번 더 입력해 주세요` | 6자리 keypad, 2회 일치 시 `local.parentPinHash` 저장(Keystore). 불일치 `PIN이 서로 달라요. 다시 정해 주세요` |
| 2 | 모드 선택 | 라디오 `○ 새 가족으로 시작` / `○ 6자리 코드로 기존 가족에 합류` | 합류 선택 시 코드 6칸 입력 → `family.joinCode` 검증 → 가족 이름·기존 자녀 표시 → `[합류하기]` → parents에 `co_parent` 추가 |
| 3 | 가족 이름 | `우리 가족 이름` (기본값 `우리 가족`, 최대 20자) | `families.displayName` |
| 4 | 보호자 이름 | `보호자 이름 (별명)` (예: `엄마`, `아빠`) | `parents/{uid}.displayName` |
| 5 | 자녀 카드 목록 | `등록된 자녀 (n명)` — `ChildBadge` + `이름 · 초{grade} · 난이도 {n}` + `[✏️]`(수정) `[🗑]`(삭제 확인) | children 문서 |
| 6 | 자녀 추가 시트 | 제목 `자녀 추가` — 이름(별명) / 학년 `초1~초6` 칩 / 프로필 색 6칩(자동 배정, 변경 가능) / 난이도 `1~5` (기본: 학년 기반 추천) | `[추가]` → 자녀 카드 목록에 추가, 반복 가능 |
| 7 | 다음 | `[다음: 기기 연결하기]` | P03(기기 등록) 또는 `[나중에 추가할게요]` → P02 |
| 8 | 공동 보호자 합류 안내 | `가족 정책은 부모 누구나 함께 수정할 수 있어요` | — |
| 9 | 테스트 모드 표시 | 테스트 모드 켜짐(`DEMO_FREE_SWITCH=true`) 동안 상단 고정 `테스트 모드 켜짐` | — |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `LOADING` | 가족 생성 요청 중 | `[만드는 중…]` 버튼 비활성 | 완료 후 자녀 추가 단계 |
| `ERROR` | 네트워크 실패 | `가족을 만들지 못했어요` + `[다시 시도]` | 입력값 유지 |
| `OFFLINE` | 오프라인 | 배너 `인터넷에 연결되면 가족을 만들 수 있어요` | 저장 버튼 비활성 |
| `EMPTY` | 자녀 0명 | `아직 등록된 자녀가 없어요` + `[+ 자녀 추가]` | 다음 버튼 비활성 |
| 합류 코드 만료/오입력 | `joinCode` 불일치·만료 | `코드를 다시 확인해 주세요 (남은 시간 mm:ss)` | 재입력 |

**예외·엣지** — 합류한 보호자가 이미 만든 정책을 그대로 받는다(변경 이력 포함). 학년은 정수 1~6만. 자녀 이름 중복 허용하되 구분 배지 색은 자동으로 다르게 배정.

---

### P02 부모 홈 (자녀 카드 서클 스와이프 · 3박스 · 공통 설정)

> 전면 개편 (Sanghun 확정 2026-12-23, v1.3) — 채팅에서 'P01 부모 홈'으로 통칭된 화면이 이 화면(P02)이다. P01은 부모 온보딩.
> 핵심 원칙: ① 우측 상단 `⚙️`는 공통 설정 전용 페이지(P08) ② 자녀 1명 = 카드 1장 **원형 무한 가로 스와이프** ③ 카드 안 **3개 컴팩트 박스** ④ **`childId` 스코프 불변** ⑤ 홈 → 상세 **1-hop(1-depth)** 이동 ⑥ 홈의 큰 버튼은 컴팩트하게 축소.

**개요** — 부모 모드의 중심 화면. 우측 상단 `⚙️ 공통 설정`은 별도 페이지(P08)로 빠지고(계정/Google 로그인·동기화 상태·기기/페어링·테스트 모드·삭제 방지·`HeartbeatConfig` 주기·**`아이 추가` 전용** — 홈 페이저에 아이 추가 카드 없음), 본문은 자녀별 카드를 좌우로 넘기는 페이저다. 카드 1장 안에 ① 상단(아이 정보 + 잔여 시간 + heartbeat 생존/가드 상태) ② 중단(오늘 문제풀이 이력 요약) ③ 하단(아이별 보상 설정 현황)의 3개 박스가 있고, 각 박스의 작은 버튼은 해당 상세/편집 페이지로 한 번에 이동한다. 선택한 아이의 3박스와 거기서 열리는 모든 상세 페이지는 오직 그 `childId`만 보여주고 그 아이 것만 바꾼다. 시간 요청 승인·Audit·기기 이상 의심 같은 확인할 일은 홈 하단의 컴팩트 `확인할 일` 섹션에 유지한다.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 보호자 | `parents/{parentUid}.displayName`, `lastSeenAt` | 헤더 인사 |
| 자녀 목록 | `children/{childId}` (`name`, `grade`, `avatarColor`, `difficultyLevel`) | 카드 순서·프로필 |
| 선택 자녀 | `local.lastSelectedChildId` (없으면 첫 자녀) | 재실행에도 선택 유지 |
| 오늘 현황 | `child.baseRemainingSec`, `child.childWideBonusSec`, `child.earnedSecToday`, `child.earnedWonToday`, `child.allowanceBalanceWon`, `child.streakDays`, `child.carryoverPenaltySec`, `child.dateKeyToday` | 상단 박스 잔여 시간·보상 요약 |
| 기기·heartbeat 상태 | `devices/{deviceId}` (`name`, `deviceType`, `childIds`, `online`, `heartbeat.intervalMinutes`, `heartbeat.appliedIntervalMinutes`, `heartbeat.appliedAt`, `heartbeat.lastHeartbeatAt`, `heartbeat.guardOk`, `heartbeat.adminActive`, `heartbeat.permissionsOk`, `heartbeat.serviceRunning`, `uninstallProtection.lastDisabledAttemptAt`) | 상단 박스 생존/가드 상태(`정상`/`지연`/`확인 불가` + 마지막 확인 시각) |
| 오늘 문제풀이 이력 | `sessions` 오늘(`dateKey == child.dateKeyToday`, `state == "done"`) 집계: 완료 횟수(세션 수), 푼 문제 수, 정답 수, 획득 분(`result.earnedMin`), 오늘 점수 | 중단 박스 요약 |
| 보상 설정 현황 | `child.rewardTime` (`mode`, `capPerAttemptMin`, `capPerDayMin`), `child.rewardAllowance.enabled`, `child.dailyChallenge.enabled`, `child.readAloudBonus`, `child.carryoverConfig` (`enabled`, `ratioPercent`, `scoreCondition`), `child.carriedMinutes`, `child.updatedBy/updatedAt`, `family.policyVersion` | 하단 박스 요약(난이도/보상 규칙/이월 설정 등) |
| 시간 요청 큐 | `timeRequests` where `status=="pending"` (자녀당 최대 1), `child.activeRequestId` | 확인할 일 카드 |
| 미확인 Audit | `sessions` where `audit.status=="uploaded" && audit.reviewedBy==null`, `device.auditUnseenCount` | 확인할 일 카드 |
| 기기 이상 의심 | `lockLogs` 이상 의심 집계(§6.8 룰, 알림 수신 자체는 제외) | 확인할 일 `[이상 의심 N건]` 카드 |

**와이어프레임**

```
┌──────────────────────────────┐
│ 안녕하세요, 엄마님  12/23 (수) ⚙️│
│                              │
│  ◀  ┌────────────────────┐  ▶ │
│     │ (민) 민서 · 초2  ● coral │ │
│     │ 📱 민서 폰 · 📲 거실 태블릿│ │
│     │ ── ① 아이 정보·잔여 시간 ──│ │
│     │ 남은 시간 65분     [보너스]│ │
│     │ 🟢 정상 · 마지막 확인 14:32│ │
│     │           [아이 화면 보기]│ │
│     ├────────────────────┤ │
│     │ ── ② 오늘 문제풀이 이력 ──│ │
│     │ 2회 · 12문제 · 정답 9 · +16분│ │
│     │              [이력 보기]│ │
│     ├────────────────────┤ │
│     │ ── ③ 보상 설정 현황 ──   │ │
│     │ 난이도 3 · 1점당 2분      │ │
│     │ 이월 50% · 점수 80↑ · 상한 없음│ │
│     │              [설정 변경]│ │
│     └────────────────────┘   │
│           ● ○                │
│                              │
│  확인할 일 (1건)               │
│  🙋 서연 · 20분 요청 [거절][승인] │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 헤더 | `안녕하세요, {보호자명}님` + `12월 23일 (수)` + 우측 상단 `⚙️ 공통 설정` | `⚙️` → **P08 공통 설정 페이지**(계정/Google 로그인, 동기화 상태, 기기/페어링, 테스트 모드 `DEMO_FREE_SWITCH`[부모 인증 `D00` 뒤], 삭제 방지, `HeartbeatConfig` 주기, `아이 추가` 전용, 부모 PIN 변경, 가족 이름, 합류 코드 보기, 업데이트 확인, 연결 해제) |
| 2 | 자녀 카드 페이저 | 자녀 1명 = 카드 1장 · **원형 무한 가로 스와이프** (`HorizontalPager`) | 마지막 → 첫(오른쪽 넘김), 첫 → 마지막(왼쪽 넘김) wrap. 2명이면 어느 방향이든 두 아이가 번갈아. 1명이면 넘겨도 제자리. 인디케이터 점 = **실제 자녀 수**. 인디케이터 점 탭으로도 해당 카드로 이동 |
| 3 | 선택 자녀 유지 | — | 선택된 `childId`를 `local.lastSelectedChildId`에 저장 → 앱 재실행·뒤로가기 복귀에도 같은 아이 카드로 열림. 삭제된 자녀면 첫 아이로 보정 |
| 4 | ① 상단 박스 — 아이 정보 + 잔여 시간 + heartbeat | `(민) 민서 · 초2` + 기기 칩(`📱 민서 폰`, `📲 거실 태블릿 · 공용`) + `남은 시간 65분`(자녀 본인 시간 = 기본+통합 보너스+지난번 남은 시간 합산; 기기 임시 열림은 별도 표시 — 2026-12-23 결정) + 생존/가드 상태 `🟢 정상` / `🟡 지연` / `🔴 확인 불가` + `마지막 확인 HH:MM` + `[보너스]` `[아이 화면 보기]` | 잔여 = 기본 잔여 + 통합 보너스(자녀+기기 보너스·정적 풀·원장 잔액) + 지난번 남은 시간. 기기 임시 열림(기기 공용 보너스)은 자녀 시간이 아니므로 합산하지 않고 별도 표시한다(Sanghun 결정 2026-12-23). `[보너스]` → P07(그 자녀 고정). `[아이 화면 보기]` → C01 미리보기(§3.5). heartbeat 상태: 마지막 확인이 `intervalMinutes`(+5분 여유) 안 = `정상`, 그보다 오래됐지만 임계치 미만 = `지연`, `intervalMinutes × 2 + 15분` 이상 공백 = `확인 불가(UNVERIFIABLE_GAP)`. **항상 마지막 확인 시각을 함께 표시하고 자동 벌점 없음**. `guardOk == false`·`adminActive == false`·`permissionsOk == false`면 경고 칩(`가드 꺼짐`/`삭제 방지 꺼짐`/`권한 부족`) |
| 5 | ② 중단 박스 — 오늘 문제풀이 이력 요약 | `오늘 {n}회 · {m}문제 · 정답 {c} · +{k}분` (예: `오늘 2회 · 12문제 · 정답 9 · +16분`) + `[이력 보기]` | 오늘 완료 세션(`sessions` `dateKeyToday`, `state=="done"`) 집계. 이력 없음: `오늘 푼 문제가 아직 없어요` + `[이력 보기]` → P06 이력/리포트(그 자녀 고정, 1-hop) |
| 6 | ③ 하단 박스 — 아이별 보상 설정 현황 | 난이도 `난이도 3` · 시간 보상 요약 `1점당 2분 · 1회 60분 · 하루 120분` + `이월 50% · 점수 80↑ · 상한 없음`(이월 꺼짐: `이월 꺼짐`) + `[설정 변경]` | `rewardTime.mode`를 사람이 읽는 한 줄로 요약, `carryoverConfig`(비율·점수 조건 ON/OFF+기준·상한 없음) 표시. `[설정 변경]` → P04(그 자녀 고정, 1-hop) |
| 7 | `childId` 스코프 불변 | — | 아이를 고른 순간 아래 3박스 전부 + 여기서 열리는 **모든 상세 페이지(P07/P06/P04)가 오직 그 `childId` 전용**. 다른 아이 데이터 섞임 금지, 상세 페이지 안에 자녀 선택기·다른 아이로 넘기는 버튼 금지. 다른 아이는 홈으로 돌아와 카드를 넘겨서만 고른다 |
| 8 | 1-hop(1-depth) 이동 | — | 각 박스의 버튼은 상세/편집 페이지로 **한 번에 1회** 이동하고 끝. `버튼 → 페이지 → 버튼 → 다른 페이지` 중첩 금지 — 상세 페이지 안에서 필요한 설정은 그 페이지 안에서 전부 처리한다. 박스 버튼은 오른쪽 끝 작은 칩·컴팩트 버튼(높이 36~40dp)으로 두고 화면을 차지하는 큰 버튼은 만들지 않는다 |
| 9 | 시간 요청 카드 | `🙋 서연 · 20분 요청` + `“{message}”` + `[거절]` `[승인]` | 홈 하단 `확인할 일` 섹션. 승인: 조건부 트랜잭션 `pending→approved` → `childWideBonusSec += 20분` + ledger `bonus_child` + 푸시. 이미 처리됨 → 카드 사라짐 + `이미 처리된 요청이에요` |
| 10 | Audit 미확인 카드 | `📸 민서 · 거실 태블릿 증빙 2장` + `16:42 · [확인하기]` | P06 증빙 탭(그 자녀 고정)으로 |
| 11 | 이상 의심 카드 | `⚠ {자녀} · 기기 이상 의심 {N}건` + `[타임라인 확인]` | `N>0`일 때만. 알림 수신 자체는 올리지 않음(§6.8). **자동 처벌 금지** — P06 타임라인 확인 후 부모 결정 |
| 12 | 확인할 일 없음 | `지금 처리할 요청은 없어요` (작은 글씨) | pending 0건 |
| 13 | 상태 칩 | `사용 중`(mint) / `잠김`(coral) / `오늘 상한 도달`(butter) / `기기 연결 필요`(warn) / `이월 벌점 5분`(danger) / `하트비트 지연`(butter) / `확인 불가`(danger) | 해당 시 1~2개 |
| 14 | 기기 권한 경고 | `거실 태블릿: 접근성 권한이 꺼져 있어요` + `[안내 보기]` | `device.permissions.*` false && `online` |
| 15 | 오프라인 배너 | `오프라인 상태예요. 승인·지급은 연결되면 할 수 있어요` | 승인·거절·지급·미리보기 외 읽기는 캐시 |
| 16 | 테스트 모드 바 | (테스트 모드 켜짐일 때) `테스트 모드 켜짐 · [부모 ↔ 자녀]` | `DEMO_FREE_SWITCH=true` 동안 앱 전 화면 상단 고정. 자녀 → 부모 전환은 `D00` |
| 17 | heartbeat 적용 불일치 안내 | `설정 주기 120분 · 기기 적용 5분 · 적용 18:20` | `heartbeat.intervalMinutes != heartbeat.appliedIntervalMinutes`일 때 상단 박스 아래 한 줄. 설정만 바뀌고 기기가 옛 주기로 도는 상태를 구분 |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `EMPTY` | 자녀 0명 | `mascot_default` + `아직 등록된 자녀가 없어요` + `[⚙️ 공통 설정에서 아이 추가]` | P08 공통 설정으로 이동 — **홈 페이저에 아이 추가 카드 없음** |
| `LOADING` | 첫 로드 | 카드 1장 스켈레톤 + 점 인디케이터 | — |
| `ERROR` | 로드 실패 | `자녀 정보를 불러오지 못했어요` + `[다시 시도]` | — |
| `OFFLINE` | 네트워크 없음 | 상단 오프라인 배너, 승인/거절/지급 비활성 | 읽기는 마지막 스냅샷 |
| 자녀 1명 | `children.size == 1` | 점 1개, 좌우 넘겨도 같은 카드 | — |
| 자녀 2명 | `children.size == 2` | 점 2개, 어느 방향으로 넘겨도 두 아이 번갈아 | — |
| 자녀 3명+ | `children.size >= 3` | 마지막 → 첫 / 첫 → 마지막 순환 | — |
| heartbeat 지연 | 마지막 확인 > `intervalMinutes`(+5분) ~ < `intervalMinutes × 2 + 15분` | `🟡 지연 · 마지막 확인 HH:MM` | 자동 벌점 없음 |
| heartbeat 확인 불가 | 공백 ≥ `intervalMinutes × 2 + 15분` (또는 `seq` 누락) | `🔴 확인 불가 · 마지막 확인 HH:MM` 우선 표시 + `UNVERIFIABLE_GAP` | 자동 처벌 금지, 부모 확인 |
| 적용 주기 불일치 | `intervalMinutes != appliedIntervalMinutes` | `설정 주기 O분 · 기기 적용 O분 · 적용 HH:MM` 한 줄 | — |
| 요청 0건 | pending 없음 | `지금 처리할 요청은 없어요` | — |
| 동시 승인 충돌 | 다른 부모가 먼저 처리 | `이미 처리된 요청이에요` 토스트 | 카드 제거 |
| `PREVIEW` | 미리보기 중 | — | P02로 복귀 시 바 사라짐(같은 선택 자녀 유지) |

**예외·엣지** — 페이저에서 아이를 넘기면 선택 `childId`가 즉시 바뀌고 `local.lastSelectedChildId`에 저장된다. 상세 페이지(P04/P06/P07)에서 뒤로 돌아오면 **그 아이 카드**가 선택된 채로 돌아온다. P08 공통 설정에서 아이를 추가하면 페이저에 새 카드가 생긴다(선택은 유지). 자녀 삭제 시 선택이 삭제된 아이면 첫 아이로 보정. 승인 시 분 선택 변경 불가(요청한 10/20/30 그대로). 거절 시 사유 선택(`오늘은 어려워요` / `문제를 풀면 시간을 얻을 수 있어요`) → 아이 화면 안내 문구에 사용. 승인 결과는 즉시 아이 기기에 구독 반영.

---


### P03 기기 등록·관리 & 페어링 코드 발급

> **정식 배포 전환 시 활성화** — 이 화면과 6자리 코드 페어링은 `PAIRING_REQUIRED` 플래그로 게이트한다. 테스트 모드는 정식 빌드에도 포함되지만 **공통 설정(P08, 부모 인증 `D00` 뒤)에서만 켜는 스위치(`DEMO_FREE_SWITCH`, 기본 false)**이고, 꺼져 있으면 정식 흐름으로 이 화면이 실제 페어링 경로다. 테스트 모드가 켜져 있는 동안에는 상단 `테스트 모드 켜짐` 표시가 뜬다(§3.4).

**개요** — 가족 단위 기기 목록과 등록 시트. `📱 폰 / 📲 태블릿` 명시 선택, 이름, 연결 자녀 체크(1명=개인, 2명+=공용), 6자리 코드 발급. 기기별 허용 앱(P05)·권한 상태·해제.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 기기 목록 | `devices/{deviceId}` (`name`, `deviceType`, `childIds`, `pairing.state`, `online`, `lastSeenAt`, `permissions`, `auditUnseenCount`, `pairedDeviceInfo`) | 목록 카드 |
| 자녀 목록 | `children/{childId}` (`name`, `avatarColor`) | 체크박스 |
| 페어링 코드 | `device.pairing` (`code`, `expiresAt`, `state`, `pairedAt`) | 6자리 코드 카드 |
| 허용 앱 요약 | `device.allowedAppsLocked`, `device.allowedApps`, `device.restrictedApps` | 상세 요약 |

**와이어프레임**

```
┌──────────────────────────────┐
│ [←]  기기 관리           [+ 추가]│
│                              │
│ ┌──────────────────────────┐ │
│ │ 민서 폰   📱 폰 · 개인      │ │
│ │ 연결: (민) 민서             │ │
│ │ 상태: 연결됨 · 방금 전       │ │
│ │ 권한 5/5 ✓ · 허용 앱 3개     │ │
│ │ [허용 앱] [수정] [해제]      │ │
│ └──────────────────────────┘ │
│ ┌──────────────────────────┐ │
│ │ 거실 태블릿 📲 태블릿 · 공용  │ │
│ │ 연결: (민)민서 (서)서연      │ │
│ │ 상태: 연결 대기 (코드 4:32 남음)│ │
│ │ 권한 3/5 · 증빙 자동(공용)    │ │
│ │ [코드 다시 보기] [수정] [해제] │ │
│ └──────────────────────────┘ │
│                              │
│        ── 새 기기 등록 ──     │
│  [ 📱 폰 ]    [ 📲 태블릿 ]    │
│  기기 이름 [거실 태블릿     ]    │
│  연결할 자녀 (2명 선택 → 공용)   │
│  [✓] (민) 민서  [✓] (서) 서연  │
│  ⓘ 2명 이상 연결하면 공용 기기로    │
│     사후 증빙 촬영이 켜져요      │
│  [ 6자리 코드 발급 ]           │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 기기 카드 | `{name}` + `DeviceChip`(`📱 폰`/`📲 태블릿`, `개인`/`공용`) + 연결 자녀 `ChildBadge` + 상태(`연결됨`/`연결 대기`/`권한 3/5`/`오프라인`) | 카드 탭 → 상세 |
| 2 | 코드 남은 시간 | `연결 대기 · 코드 4:32 남음` | 5분 카운트다운. 만료 시 `[코드 다시 발급]` |
| 3 | 기기 액션 | `[허용 앱]` `[코드 다시 보기]` `[수정]` `[해제]` | P05 / 코드 카드 재표시 / 수정 시트 / 해제 확인 |
| 4 | 해제 확인 | `이 기기의 연결을 해제할까요? 학습 기록과 잔액은 남아요.` `[취소]` `[해제]` | `pairing.state="revoked"`, 기기에서 잠금 해제 |
| 5 | 등록 — 유형 선택 | `기기 종류를 골라 주세요` — `📱 폰` / `📲 태블릿` 큰 카드 2개 | **필수**. 화면 크기로 기본 추천만 하고 최종 선택은 사람이 (`deviceType`) |
| 6 | 등록 — 이름 | `기기 이름` (예: `민서 폰`, `거실 태블릿`, 최대 16자) | `device.name` |
| 7 | 등록 — 연결 자녀 | `연결할 자녀` 체크박스 목록 (`ChildBadge` + 이름) | 1명 = `개인 기기`, 2명 이상 = `공용 기기` 라이브 안내. 0명이면 발급 버튼 비활성 |
| 8 | 공용 안내 | `ⓘ 2명 이상 연결하면 공용 기기로 사후 증빙 촬영이 켜져요` | `isShared = childIds.size>=2`, `audit.required=true` 자동 |
| 9 | 코드 발급 | `[6자리 코드 발급]` → 큰 6자리 `4 8 2 9 1 3` + `5:00` + `[코드 복사]` `[다시 발급]` | `pairing = {code, expiresAt(now+5분), state:"pending"}` |
| 10 | 코드 안내 | `아이 기기에서 풀고놀이를 열고 이 6자리 코드를 넣어 주세요` | — |
| 11 | 권한 상태 상세 | 5칸 `알림 / 사용 정보 / 접근성 / 오버레이 / 배터리` ✓·✗ | ✗ 항목에 `[아이 기기에서 설정]` 도움말 |
| 12 | 수정 시트 | 이름·유형·연결 자녀 변경. 개인↔공용 전환 시 `공용 기기로 바꾸면 사후 증빙이 켜져요` 확인 | `updatedBy`, `updatedAt` |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `EMPTY` | 기기 0대 | `mascot_default` + `아직 등록한 기기가 없어요` + `[+ 기기 추가]` | 등록 시트 |
| 코드 만료 | `expiresAt < now` | 코드 카드 `코드가 만료됐어요` + `[다시 발급]` | 새 코드 |
| `PERMISSION_MISSING` | `permissions` 중 false | 기기 카드에 `권한 3/5` + `[안내 보기]` | 권한 안내 시트 |
| `OFFLINE` | 오프라인 | `연결되면 기기를 등록할 수 있어요` | 등록 비활성 |
| 코드 중복 사용 | 이미 paired된 코드 입력 | 아이 기기에서 `이미 연결된 코드예요` | — |
| 커스텀 코드X | — | 코드는 항상 6자리 숫자, 5분 유효, 1회용 | — |

**예외·엣지** — 연결 자녀가 0명이면 코드 발급 불가. 이미 공용(2명)인 기기에서 자녀를 1명으로 줄이면 공용 사후 증빙 해제 안내(후속 세션부터). 기기 해제 시 `activeChildId`/`activeSessionId` 정리.

---

### P04 자녀 정책 설정 (단일 공유 정책 + 변경 이력)

**개요** — 자녀 1명의 **가족 단일 공유 정책**을 편집한다. 부모 누구나 수정할 수 있고, 수정할 때마다 `updatedBy·updatedAt·요약`이 `policyHistory`에 남는다. P02 하단 박스 `[설정 변경]`에서 1-hop으로 열리며, 그 `childId` 전용 화면이다(다른 자녀 선택기 없음).

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 자녀 기본 | `child.name`, `grade`, `avatarColor`, `difficultyLevel`, `levelDiagnosedAt` | 기본 정보 |
| 기본 시간 | `child.baseTimeMinByWeekday.{mon..sun}` | 요일별 설정 |
| 시간 보상 | `child.rewardTime` (`mode`, `minutesPerPoint`, `thresholdScore`, `thresholdMinutes`, `bands[]`, `capPerAttemptMin`, `capPerDayMin`) | ①~④ 라디오 |
| 용돈 보상 | `child.rewardAllowance` (`enabled`, `mode`, `wonPerPoint`, `thresholdScore`, `thresholdWon`, `bands[]`, `capPerAttemptWon`, `capPerDayWon`) | 용돈 설정 |
| 도전미션 | `child.dailyChallenge` (`enabled`, `bonusMinutes`, `bonusWon`, `capMode`) | 도전 설정 |
| 따라 읽기 보너스 | `child.readAloudBonus` (`enabled`, `minMinutes`=1, `maxMinutes`=3, `dailyMaxCount`=3) | 따라 읽기 설정 |
| 잔여 시간 이월 | `child.carryoverConfig` (`enabled`, `ratioPercent`=50, `requireCompletedSession`=true, `scoreCondition` {`enabled`, `minScorePercent`=80}), `child.carriedMinutes`, `child.todayRemainingSec` | 06:00 이월 옵션(2-버킷: `carriedMinutes += todayRemaining × 비율` · 상한 없음) |
| 읽어주기 속도 | `child.readingSpeechRate` | TTS 속도 |
| 메타 | `child.updatedBy`, `child.updatedAt`, `family.policyVersion` | 최근 수정 표시 |
| 변경 이력 | `children/{childId}/policyHistory/{entryId}` (`updatedByName`, `updatedAt`, `summary`, `changedFields[]`) | 타임라인 |
| 문항 출처(부모 전용) | 문제팩 `source_type`, `rights_status` | 출처 요약(자녀 화면 비노출) |

**와이어프레임**

```
┌──────────────────────────────┐
│ [←]  민서 정책        [저장됨 ✓]│
│ (민) 민서 · 초2 · 난이도 3     │
│ 부모 누구나 수정 · 엄마가 10분 전 수정│
│                              │
│ ── 기본 정보 ──               │
│  이름 [민서]   학년 [초2 ▾]    │
│  프로필 색 ● ● ● ● ● ●        │
│  난이도 [1][2][●3][4][5]      │
│  [다시 진단 안내 보내기]        │
│                              │
│ ── 요일별 기본 시간 ──          │
│  월  [−] 40분 [+]   화  [−] 40분 [+]│
│  수  [−] 40분 [+]   목  [−] 40분 [+]│
│  금  [−] 50분 [+]   토  [−] 60분 [+]│
│  일  [−] 60분 [+]   [같이 ▾]      │
│  [모두 같은 시간으로]           │
│  ⓘ 06:00에 새로 채워져요. 보너스   │
│    시간은 앱 제한 없이 써요.      │
│                              │
│ ── 잔여 시간 이월 ── [켜짐 ●]  │
│  비율: ○0% ○30% ●50% ○100% [직접]│
│  점수 조건: [○ OFF] [● ON] [80]점↑│
│  ⓘ 그날 1회 완료(부모가 정한 문항 수를│
│    끝까지 풀어 제출)한 날에만 이월돼요│
│  ⓘ 오늘 여유분(todayRemaining) × 비율 │
│    이월 잔액에 가산 · 상한 없음    │
│  미리보기: 오늘 1회 풀고 80점 넘기면 │
│           내일로 +N분 이월돼요     │
│                              │
│ ── 시간 보상 방식 ──           │
│  ● ① 1점당 [2]분              │
│  ○ ② [70]점 이상이면 [60]분   │
│  ○ ③ 구간별: 90↑[60] 70↑[30] │
│  ○ ④ 혼합 (가장 긴 값 하나만)  │
│  ⓘ 선택한 방식만 적용돼요.       │
│ 1회 최대 [60]분 · 하루 최대 [120]분│
│                              │
│ ── 용돈 보상 ──  [켜짐 ●]      │
│  ○① 1점당 [40]원 …            │
│                              │
│ ── 도전미션 ── [켜짐 ●]        │
│  보너스 시간 [20]분 / 용돈 [500]원│
│  상한: ○포함 ●별도(기본)        │
│                              │
│ ── 오답 따라 읽기 보너스 ── [켜짐]│
│  범위 [1]~[3]분 (기본 1~3분) / 하루 [3]회│
│                              │
│ ── 문제 읽어주기 속도 ──        │
│  [──●────] 1.0x               │
│                              │
│ ── 변경 이력 ──               │
│  엄마 · 10분 전 · 기본 40→50분 │
│  아빠 · 어제 · 보상 ① 1점당 1→2분│
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 헤더 | `{이름} 정책` + `부모 누구나 수정할 수 있어요` + `{updatedByName}님이 {n}분 전 수정` | 저장 자동(변경 시 500ms 디바운스) — `저장됨 ✓` 칩 |
| 2 | 기본 정보 | 이름(수정), 학년 칩 `초1~초6`, 프로필 색 6칩, 난이도 `1~5` | 저장 시 `policyHistory` 요약 기록 |
| 3 | 요일별 기본 시간 | 7행 `월~일` — `[−] {n}분 [+]` (시간 1시간 단위·분 10분 단위 선택기, 0~600분) + `[모두 같은 시간으로]` | `baseTimeMinByWeekday`. 안내: `기본 시간은 매일 06:00에 새로 채워져요. 이월 옵션을 켜면 조건을 만족한 날에 한해 남은 시간 일부가 다음 날로 넘어가요.` |
| 4 | **보너스 안내 배너** | `보너스 시간은 앱 제한 없이 자유롭게 써요. 앱별 최대 시간은 오늘 기본 시간에만 적용돼요.` | `Banner(info)` — 항상 표시 |
| 5 | 시간 보상 방식 | 라디오 카드 4개 — ① `1점당 [N]분` ② `[70]점 이상이면 [60]분` ③ 구간 표 `[점수]↑ [분]`(추가/삭제) ④ `혼합 (가장 긴 값 하나만)` | `rewardTime.mode`(기본 `per_point`). **모든 방식 값 보존**, 변경은 다음 채점부터. 미입력 시 `1점당 분을 입력하기 전에는 보상이 0분이에요` |
| 6 | 시간 상한 | `1회 최대 [N]분 · 하루 최대 [N]분` | `capPerAttemptMin`, `capPerDayMin` |
| 7 | 용돈 보상 | 토글 `켜짐/꺼짐` + ①~④ 독립 라디오 + 금액 + `1회 최대 / 하루 최대` | `rewardAllowance.opt` — 시간 방식과 독립(시간 ①, 용돈 ③ 가능) |
| 8 | 도전미션 | 토글 + `+2단계 문제 1개 · 하루 1번` + `보너스 시간 [N]분` `보너스 용돈 [N]원` + `상한 포함/별도`(기본 **별도**) | `dailyChallenge` — 입력 안 한 축은 지급 없음 |
| 9 | 오답 따라 읽기 보너스 | 토글 + `틀린 문제 풀이를 소리 내어 따라 읽으면 랜덤 보너스` + `범위 [1]~[3]분 (기본 1~3분)` + `하루 [3]회` | `readAloudBonus` — 범위 1~10분, 하루 1~10회 |
| 10 | 읽어주기 속도 | 슬라이더 `0.5x ~ 2.0x` (`1.0x` 기본) | `readingSpeechRate` — `점수·보상에 영향 없어요` |
| 11 | 변경 이력 | 타임라인 최근 20건: `{이름} · {상대시각} · {summary}` | `policyHistory` 실시간 구독. 더 보기 → 전체 목록 |
| 12 | 출처 요약(부모 전용) | 접힌 줄 `문항 출처: 템플릿 86% · 외부(허용) 10% · AI 참고 4%` | `source_type` 통계 — 부모 화면에만 |
| 13 | **잔여 시간 이월 (`CarryoverConfig`)** | 토글 `켜짐/꺼짐` + 비율 `0% / 30% / 50% / 100% / 직접 입력`(기본 **50%**) + 점수 조건 `OFF/ON` + 기준 점수(예: `80점↑`) + 미리보기 `오늘 1회 풀고 80점 넘기면 내일로 +N분 이월돼요` + 안내 `그날 1회 완료(부모가 정한 문항 수를 끝까지 풀어 제출)한 날에만 이월돼요. 오늘 여유분(todayRemaining) × 비율을 이월 잔액(carriedMinutes)에 가산 · 상한 없음` | `carryoverConfig` — 자녀별. **2-버킷 모델**: `carriedMinutes`(이월 잔액, 재감쇠·재반감 없음)와 `todayRemaining`(오늘 여유분 = 오늘 기본+보너스−오늘 사용). 사용은 `todayRemaining` 먼저, 0이 된 뒤에만 `carriedMinutes` 차감. `06:00` 리셋에서 **그날 1회(세션) 이상 완료** + (점수 조건 ON이면) 그날 최고 점수 `max(sessionScore)`가 `minScorePercent` 이상이면 **`carriedMinutes += todayRemaining × 비율`**(한 회라도 달성하면 자격 유지), **미충족 날은 `carriedMinutes` 유지 + `todayRemaining`만 0으로 리셋** |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| 저장 중 | 변경 직후 | `저장하는 중…` | 500ms 디바운스 후 저장 |
| 저장 완료 | 성공 | `저장됨 ✓` | `updatedBy/updatedAt/policyVersion+1/history push` 트랜잭션 |
| 저장 실패 | 오프라인/오류 | `저장하지 못했어요. 연결되면 다시 시도할게요` + `[다시 시도]` | 로컬 값 유지 |
| 동시 수정 충돌 | `policyVersion`이 내 로드값보다 큼 | `다른 부모가 방금 수정했어요. 새 값 불러오기` + `[불러오기]` | 덮어쓰지 않고 최신 적용 |
| 값 미입력 | 보상 0 | `이 방식의 값을 입력하면 보상이 시작돼요` | 저장은 허용 |
| 상한 < 1회 | `capPerDay < capPerAttempt` | `하루 상한이 1회 상한보다 작아요` 경고 | 저장 허용 |

**예외·엣지** — 도전미션 상한 `별도` 기본. 따라 읽기 범위/횟수는 숫자만. 요일별 시간 선택기는 1시간 단위 + 10분 단위를 칩으로(`0분`, `10분`, …, `1시간`, `1시간 10분` …). 변경 이력 요약은 서버가 아닌 앱에서 자동 생성(변경 전/후 필드 차이를 사람이 읽는 한 줄). 이월 설정도 다른 정책과 같은 공유 정책·`policyHistory`에 기록한다. 이월은 `06:00` 리셋 때 계산되는데 `1회 완료` 기준은 **부모가 정한 문항 수를 끝까지 풀어 제출한 시점**(중도 이탈 미인정)이며 점수는 완료 여부와 분리한다. 이월은 2-버킷 모델이다 — `carriedMinutes`(이월 잔액, 재감쇠 없음)와 `todayRemaining`(오늘 여유분). 조건 달성 날은 `carriedMinutes += todayRemaining × 비율`(상한 없음), 조건 못 채운 날(여행·미풀이)은 기존 `carriedMinutes`는 그대로 유지하고 `todayRemaining`만 0으로 리셋한다. 사용은 `todayRemaining`을 먼저 소진하고 0이 된 뒤에만 `carriedMinutes`에서 차감한다.

---

### P05 기기별 허용 앱 · 제한 앱 관리

**개요** — 기기 1대의 앱 규칙. **기기별 완전 독립**. ① 잠금 중 허용 앱(시간 차감 없음), ② 일반 허용/제한 앱(기본 시간 사용, 앱별 최대 시간). 보너스 시간에는 앱 제한이 없다는 사실을 항상 표시한다.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 기기 정보 | `device.name`, `device.deviceType`, `device.childIds` | 헤더 |
| 설치 앱 목록 | `device.installedApps[]` (`packageName`, `label`), `device.installedAppsSyncedAt` | 검색·토글 목록 |
| 잠금 중 허용 | `device.allowedAppsLocked[]` | 섹션 ① |
| 일반 허용/제한 | `device.allowedApps[]`, `device.restrictedApps[]` | 섹션 ② |
| 앱별 최대 시간 | `device.perAppMaxMinutes.{packageName}` | 기본 시간에만 적용 |
| 기본앱 탐지 | 기기 기본 전화·문자 패키지명 (아이 기기가 올림) | 기본 ON |
| 동기화 | `device.online`, `device.lastSeenAt` | 목록 신선도 |

**와이어프레임**

```
┌──────────────────────────────┐
│ [←]  거실 태블릿 앱 설정       │
│ 📲 태블릿 · 공용(2명) · 연결: 민서,서연│
│ ┌──────────────────────────┐ │
│ │ ⓘ 보너스 시간은 앱 제한이 없어요. │ │
│ │   잔액만 차감돼요. 기본 시간에만    │ │
│ │   앱별 최대 시간이 적용돼요.        │ │
│ └──────────────────────────┘ │
│                              │
│ [🔎 앱 검색                 ] │
│                              │
│ ── ① 잠금 중 허용 앱 ──         │
│  (시간 차감 없음 · 잠금 화면에 바로가기)│
│  📞 전화       [기본]     [●ON]│
│  ✉️ 문자       [기본]     [●ON]│
│  🎵 음악       [설치됨]   [○OFF]│
│                              │
│ ── ② 기본 시간 사용 앱 ──       │
│  (기본 시간에만 적용 · 제한 앱은 항상 잠김)│
│  ▶️ 유튜브 · 최대 [30]분  [허용●]│
│  🎮 게임A · 최대 [20]분   [허용●]│
│  🛒 스토어              [제한○]│
│                              │
│  앱 목록 동기화: 3분 전 · [↻]  │
│                              │
│           [ 저장하기 ]         │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 헤더 | `{기기명} 앱 설정` + `DeviceChip` + `연결: 민서, 서연` | — |
| 2 | **보너스 배너** | `보너스 시간은 앱 제한이 없어요. 잔액만 차감돼요. 기본 시간에만 앱별 최대 시간이 적용돼요.` | `Banner(info)` 항상 표시 |
| 3 | 검색 | `[🔎 앱 검색]` | 이름·패키지명 검색 |
| 4 | 섹션 ① | `① 잠금 중 허용 앱` / `시간 차감 없음 · 잠금 화면에 바로가기` | 토글 `●ON/OFF`. 기본 ON: 기본 전화·문자 앱(아이 기기가 올린 패키지명 자동 탐지) |
| 5 | 우회 경고 | `이 앱에서 다른 앱을 열면 시간을 우회할 수 있어요. 정말 허용할까요?` `[취소]` `[허용]` | 브라우저·스토어·게임 등 우회 가능 앱을 ①로 켜는 순간 경고 |
| 6 | 섹션 ② | `② 기본 시간 사용 앱` / `기본 시간에만 적용 · 제한 앱은 항상 잠김` | 앱 행: 아이콘 + 이름 + `최대 [N]분`(10분 단위, 0=제한 없음) + `허용●/제한○` 세그먼트 |
| 7 | 항상 제한 안내 | `제한 앱은 시간이 남아도 잠겨 있어요` | `restrictedApps` |
| 8 | 동기화 시각 | `앱 목록 동기화: 3분 전` + `[↻]` | `installedAppsSyncedAt`, 오프라인 비활성 |
| 9 | 저장 | `[저장하기]` | `device.updatedBy/updatedAt` |
| 10 | 빈 검색 | `앱을 찾지 못했어요` | — |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `LOADING` | 앱 목록 로드 중 | 스켈레톤 6행 | — |
| `EMPTY` | `installedApps` 없음(기기 미연결) | `mascot_retry` + `기기에 연결되면 앱 목록을 가져올 수 있어요` | 저장 비활성 |
| `PERMISSION_MISSING` | 기기 UsageStats 권한 ✗ | `warn` 배너 `기기에서 권한을 먼저 허용해 주세요` + `[안내 보기]` | — |
| `OFFLINE` | 목록이 오래됐음 (`syncedAt > 24h` 또는 offline) | `앱 목록이 오래됐어요. 기기가 연결되면 새로 고쳐요` | 저장은 가능 |
| 저장 실패 | 오류 | `저장하지 못했어요` + `[다시 시도]` | — |

**예외·엣지** — 앱마다 상태는 세 가지 중 하나에만 속한다: ① 잠금 중 허용(차감 없음), ② 기본 시간 사용(허용), ③ 제한(항상 잠김/미목록). ①에 넣으면 ②에서 자동 제외. 앱별 최대 시간은 **오늘 기본 시간의 사용량**에만 계산(보너스 사용분 제외). 기본 전화·문자 앱을 감지 못하면 `기본 앱을 찾지 못했어요. 직접 골라 주세요`.

---

### P06 사후 Audit · 리포트 & 벌점 처리

**개요** — 자녀별 학습 리포트, 세션 증빙(시작·종료 사진 2장 비교), 사칭 시 `[보상 회수]`·`[기본 시간 벌점]`(고정값 없음·대상 자녀 선택·이월 미리보기), 용돈 정산 동의, 자녀 기기 잠금·정책 외 이벤트 타임라인(알림 수신 자체는 표시하지 않고 실제 화면 전환·확인 불가 구간만 보여준다).

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 자녀 선택 | `child.name`, `avatarColor` | 탭/칩 |
| 세션 목록 | `sessions/{sessionId}` (`type`, `dateKey`, `startedAt`, `endedAt`, `result`, `questions[]`) | 리포트·증빙 |
| 증빙 | `session.audit` (`required`, `start`, `end`, `status`, `reviewedBy`, `reviewedAt`, `revokedMinutes`, `revokedWon`) | 사진 2장·배지 |
| 증빙 사진 | Storage `families/{familyId}/audit/{sessionId}/start.jpg`, `end.jpg` (비공개, 7일 후 삭제) | 사진 표시 |
| 기기·프로필 정보 | `device.name`, `device.deviceType`, `session.deviceType`, `session.childId` | 헤더 `[프로필명 · 기기명(📱/📲) · 시각]` |
| 잔액·원장 | `child.baseRemainingSec`, `child.childWideBonusSec`, `child.allowanceBalanceWon`, `ledger` | 회수·벌점·정산 |
| 이월 벌점 | `child.carryoverPenaltySec` | 이월 미리보기 |
| 정산 | `allowanceSettlements/{id}` (`status`, `amountWon`, `parentAgreedAt`, `childAgreedAt`) | 용돈 정산 |
| 출처(부모 전용) | `session.questions[].source_type` | `source_type` 통계 |
| 잠금·정책 이벤트 | `lockLogs/{dateKey}/events` (`type`, `pkg`, `trigger`, `recoverMs`, `ts`, `serverTs`, `seq`, `hash`) | 기기 타임라인·이상 의심(§6.8 로그 이벤트 표) |
| 확인 불가 구간 | `seq` 누락, `HEARTBEAT` `intervalMinutes × 2 + 15분`+ 공백, `PERM_REVOKED` 직후 단절 | `확인 불가 구간 (강제종료·삭제 의심)` |
| 이상 의심 | `lockLogs` 이벤트 집계(§6.8 룰) | P02 `[이상 의심 N건]` 카드에서 진입 · 자동 처벌 없음 |

**와이어프레임 (증빙 탭)**

```
┌──────────────────────────────┐
│ [←]  리포트 · 증빙   [(민)민서 ▾]│
│ [학습 리포트] [증빙(Audit)] [용돈]│
│                              │
│ ┌──────────────────────────┐ │
│ │ (민) 민서 · 거실 태블릿 📲 · 16:42│ │
│ │ [새 증빙]                   │ │
│ │  시작              채점 직전 │
│ │ ┌────────┐       ┌────────┐ │
│ │ │  사진1   │       │  사진2   │ │
│ │ │ 16:42   │       │ 16:57   │ │
│ │ └────────┘       └────────┘ │
│ │  점수 85점 · +16분 · +320원  │ │
│ │  [이상 없음] [보상 회수]      │ │
│ │  [기본 시간 벌점]             │ │
│ └──────────────────────────┘ │
│                              │
│  ⓘ 증빙 사진은 7일 뒤 자동 삭제돼요 │
│    (가족만 보고, 푸시에는 안 보냄) │
└──────────────────────────────┘
```

**와이어프레임 (벌점 시트 D02)**

```
┌──────────────────────────────┐
│         기본 시간 벌점          │
│  세션: 민서 · 거실 태블릿 16:42 │
│                              │
│ 1. 실제 사용한 자녀             │
│   ○ 민서   ● 서연 (다른 자녀)   │
│                              │
│ 2. 차감할 시간 (기본 시간에서)   │
│   [−]  20분  [+]  (10분 단위)   │
│                              │
│ 3. 차감 미리보기                │
│   오늘 기본 시간 40분 중 20분 차감 → 20분│
│   (오늘 기본이 부족하면 다음 날 06:00에  │
│     이어서 차감돼요)            │
│   → 이번 차감 후 이월: 0분       │
│                              │
│ 4. 사유 메모 (선택)             │
│   [동생 프로필로 사용        ]   │
│                              │
│  [취소]        [벌점 확정]      │
└──────────────────────────────┘
```

**와이어프레임 (기기 타임라인 탭)**

```
┌──────────────────────────────┐
│ [←]  기기 타임라인   [(민)민서 ▾]│
│ [학습 리포트] [증빙] [용돈] [기기 로그]│
│                              │
│ ┌──────────────────────────┐ │
│ │ ⚠ 이상 의심 2건             │ │
│ │ ① 알림 클릭 후 게임 전환 · 1.2초│ │
│ │ ② 16:51 10분 로그 공백      │ │
│ │ [타임라인 확인] [정상 처리]   │ │
│ └──────────────────────────┘ │
│  16:42  LOCK_ON              │
│  16:43  GUARD_ESCAPED · 게임   │
│          notification_click     │
│          recoverMs 1,180        │
│  16:51  확인 불가 구간 (10분)   │
│                              │
│  알림 수신 자체는 표시하지 않아요 │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 자녀 선택 | `(민) 민서 ▾` 칩 | 다른 자녀로 전환 |
| 2 | 탭 | `학습 리포트` / `증빙(Audit)` / `용돈` | — |
| 3 | 리포트 요약 카드 | `푼 문제`, `정답률`, `획득 시간`, `용돈`, `평균 풀이 시간` (오늘/주/월 세그먼트) | `sessions` 집계 |
| 4 | 추천 난이도 | `다음 추천 난이도: 4단계` + `[난이도 적용]` | `child.difficultyLevel` 업데이트(정책 이력 기록) |
| 5 | 취약 유형 | 단원·유형 별 오답 집중도 바 | `questions`·`topic` 집계 |
| 6 | 출처 통계(부모 전용) | `템플릿 / 외부(허용) / AI 참고` 비율 + `rights_status` 필터 | 자녀 화면 비노출 |
| 7 | 증빙 카드 헤더 | `[프로필명 · 기기명(📱/📲) · 시각]` 예: `민서 · 거실 태블릿 📲 · 16:42` | `session.childId`, `device.name`, `device.deviceType`, `startedAt` |
| 8 | 사진 2장 | 왼쪽 `시작` / 오른쪽 `채점 직전` + 각 시각 캐솝션. 탭 → 전체화면 확대 | Storage SDK(인증 후). 로딩 placeholder, 실패 `사진을 불러오지 못했어요 [다시 시도]` |
| 9 | 상태 배지 | `새 증빙`(`audit.reviewedBy == null && status == "uploaded"`), `확인됨`, `보상 회수됨`, `사진 없음(7일 경과)` | `audit.status` |
| 10 | 결과 요약 | `점수 85점 · +16분 · +320원` | `session.result` |
| 11 | `[이상 없음]` | 확인 처리 | `audit.status="reviewed_ok"`, `reviewedBy`, `reviewedAt` |
| 12 | `[보상 회수]` | 확인 다이얼로그: `이 세션의 보상을 회수할까요? 시간 16분 · 용돈 320원` `[취소]` `[회수]` | `audit.status="revoked"`, ledger `revoke`, `childWideBonusSec/allowanceBalanceWon` 차감(음수 불가), `revokedMinutes`, `revokedWon` |
| 13 | `[보상 회수 + 벌점]` (조합) | 회수 확정 후 D02 이어서 | — |
| 14 | `[기본 시간 벌점]` → D02 | 위 D02 시트 | 아래 항목 |
| 15 | D02 — 대상 자녀 | `실제 사용한 자녀` 라디오 — 가족의 모든 자녀. 기본 `session.childId`, 다른 자녀 선택 가능 | `penaltyTargetChildId` |
| 16 | D02 — 차감량 | `[−] 20분 [+]` 10분 단위, **고정 기본값 없음**(0분 = 벌점 없음) | `penaltyMinutes` |
| 17 | D02 — 미리보기 | `오늘 기본 시간 40분 중 20분 차감 → 20분` / 부족 시 `오늘 10분 차감 후 15분은 내일 06:00에 이어서 차감` | `carryoverPenaltySec` 계산 |
| 18 | D02 — 확정 | `[벌점 확정]` → D02 닫기, 카드에 `보상 회수됨 · 벌점 20분` | ledger `penalty` + (부족분) `carryover` 기록, 사유 메모 저장 |
| 19 | 이월 벌점 현황 | `내일 이월 벌점: 15분` | `child.carryoverPenaltySec` |
| 20 | 용돈 탭 | 잔액 `1,200원`, 적립·정산 원장 목록, `[정산 요청]` 버튼 | D03 정산 동의 |
| 21 | 기기 타임라인 탭 | `기기 로그` (4번째 탭) | `lockLogs/{dateKey}/events` 일자별·실시간. 이벤트 표는 §6.8 |
| 22 | 이상 의심 카드 | `⚠ 이상 의심 {N}건` + `[타임라인 확인]` `[정상 처리]` | 집계 룰 §6.8. **자동 처벌 금지** — 부모가 타임라인 확인 후 `[보상 회수]`·`[기본 시간 벌점]`으로 결정 |
| 23 | 이벤트 행 | `16:42 LOCK_ON` / `16:43 GUARD_ESCAPED · 게임 · notification_click · 1,180ms` | `type`, `pkg`, `trigger`, `recoverMs`, `ts` |
| 24 | 확인 불가 구간 행 | `확인 불가 구간 (강제종료·삭제 의심) · {n}분` | `seq` 누락·`HEARTBEAT` `intervalMinutes × 2 + 15분`+ 공백·`PERM_REVOKED` 직후 단절 — 숨기지 않음 |
| 25 | 알림 수신 | 표시하지 않음 | 알림 수신 자체는 차단·이상 이벤트로 올리지 않는다(§6.8) |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `EMPTY` 증빙 | 아직 공용 세션 없음 | `아직 확인할 증빙이 없어요` | — |
| `EMPTY` 사진 만료 | 7일 경과 후 | `사진이 삭제되었어요 (7일 경과)` | 회수는 기록만 가능 |
| 사진 로딩/실패 | Storage 응답 대기/오류 | placeholder / `다시 시도` | 오프라인은 `증빙 사진은 연결되면 볼 수 있어요` |
| `LOADING` | 리포트 집계 중 | 스켈레톤 | — |
| 이미 처리 | `reviewed_ok` 또는 `revoked` | 해당 버튼 숨김, 배지 표시 | 기록만 |
| `OFFLINE` | 오프라인 | 조회만, 회수·벌점·정산 비활성 | — |
| 정산 대기 | 부모 동의 후 아이 대기 | `아이 동의 기다리는 중` + `[요청 취소]` | D03 |
| 이벤트 없음 | 최근 이벤트 0건 | `기록된 기기 이벤트가 없어요` | — |
| 이상 의심 | §6.8 이상 의심 룰 해당 | `이상 의심 {N}건` 카드 + 해당 행 강조 | 부모가 확인 후 결정(자동 처벌 없음) |
| 확인 불가 구간 | `seq` 누락·10분+ 공백 | `확인 불가 구간 (강제종료·삭제 의심)` | 숨기지 않음 |

**예외·엣지** — 기기 이벤트 타임라인은 append-only 해시 체인을 검증해 변조·누락을 탐지하고, 알림 수신 자체는 기록하지 않는다. 이상 의심은 부모 홈 `[이상 의심 N건]` 카드와 P06 타임라인에서만 확인하며 **자동 처벌하지 않는다**. 회수 시 이미 써버려 잔액이 부족하면 `지금 잔액으로는 다 회수되지 않아요. 남은 N분은 다음 보상에서 차감돼요(임차감 기록)` — 음수 잔액 금지. 벌점은 오늘 기본 시간 잔여가 있으면 먼저 차감, 부족분은 `carryoverPenaltySec`으로 이월(다음 날 06:00에 기본 지급분에서 먼저 차감, 또 부족하면 다음 날로 재이월). 공용이 아닌 개인 기기 세션은 증빙 카드 없음. `보유 증빙은 7일 TTL` 안내 상시.

---

### P07 보너스 지급 시트

**개요** — 부모가 자녀에게 시간 보너스를 지급하는 하단 시트. **처리 범위 3종**을 고르고, 시간·사유를 정해 지급한다.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 대상 자녀 | `child.name`, `avatarColor` | 헤더·미리보기 |
| 기기 목록 | `devices/{deviceId}` (`name`, `deviceType`, `childIds`) — 그 자녀가 연결된 기기 | ②③ 기기 선택 |
| 잔액 | `child.childWideBonusSec`, `device.childDeviceBonusSec[childId]`, `device.bonusRemainingSec` | 미리보기 |
| 자동 차감 토글 | `device.bonusAutoDrawForPersonal` | ③에서 표시 |
| 보호자 | `parentUid`, `parents.name` | 원장 `createdBy` |

**와이어프레임**

```
┌──────────────────────────────┐
│        보너스 지급 — 민서       │
│                              │
│ 어디서 쓸 수 있게 할까요?        │
│ ┌──────────────────────────┐ │
│ │ ● ① 자녀 통합               │ │
│ │   민서가 폰·태블릿 어디서든 써요 │ │
│ │   지금 20분 → 50분           │ │
│ └──────────────────────────┘ │
│ ┌──────────────────────────┐ │
│ │ ○ ② 자녀+기기 전용          │ │
│ │   [거실 태블릿 📲 ▾]에서만 써요│ │
│ │   지금 0분 → 30분            │ │
│ └──────────────────────────┘ │
│ ┌──────────────────────────┐ │
│ │ ○ ③ 기기 공용               │ │
│ │   [거실 태블릿 📲 ▾] 누구든 써요│ │
│ │   ⚠ 개인 프로필로 쓸 때 자동 차감 │
│ │   [● ON]  지금 0분 → 30분     │ │
│ └──────────────────────────┘ │
│                              │
│ 시간  [−]  30분  [+]   [+10][+20][+30]│
│ 사유  [심부름 도와줬어요][숙제 먼저]  │
│       [약속을 잘 지켰어요] [직접 입력] │
│                              │
│ ⓘ 보너스 시간은 앱 제한 없이 써요 │
│                              │
│ [취소]          [30분 지급하기] │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 제목 | `보너스 지급 — {자녀명}` | `PillSheet` |
| 2 | 범위 선택 | 라디오 카드 3개: ① `자녀 통합` — `{이름}가 폰·태블릿 어디서든 써요` ② `자녀+기기 전용` — `[{기기명} {📱/📲} ▾]에서만 써요` ③ `기기 공용` — `[{기기명} {📱/📲} ▾] 누구든 써요` | `scope` 값: `child` / `child_device` / `device` |
| 3 | 기기 선택(②③) | 해당 자녀가 연결된 기기 중 선택 (기본 그 자녀가 최근 쓴 기기) | `deviceId` |
| 4 | 자동 차감 토글(③) | `⚠ 개인 프로필로 쓸 때 자동 차감` `[● ON]` — `켜면 자녀가 자기 프로필로 이 기기를 쓸 때 이 시간부터 차감돼요` | `device.bonusAutoDrawForPersonal` (기본 ON) |
| 5 | 시간 | `[−] 30분 [+]` 10분 단위, 퀵칩 `[+10]` `[+20]` `[+30]` (10~180분) | `minutes` |
| 6 | 사유 | 퀵칩 `심부름 도와줬어요` `숙제 먼저 했어요` `약속을 잘 지켰어요` + `[직접 입력]` | `reason` |
| 7 | 미리보기 | 범위별로 `지금 N분 → M분` | 현재 잔액 기반 |
| 8 | 안내 | `ⓘ 보너스 시간은 앱 제한 없이 써요. 조건을 정한 범위 안에서만 쓰여요.` | — |
| 9 | 지급 | `[{n}분 지급하기]` (3D 립) | 트랜잭션: 범위별 잔액 + minutes, ledger `bonus_child`/`bonus_child_device`/`bonus_device`, `createdBy`, `reason` |
| 10 | 지급 완료 | 시트 닫힘 + 토스트 `민서에게 30분 보너스를 줬어요` | 아이 기기 실시간 반영 |
| 11 | 범위 소진 순서 안내 | (접힌 도움말) `쓸 때는 자녀+기기 전용 → 기기 공용 → 자녀 통합 순으로 먼저 차감돼요` | §6.1 |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `OFFLINE` | 오프라인 | 배너 `인터넷에 연결되면 지급할 수 있어요` | 지급 버튼 비활성 |
| 기기 없음(②③) | 자녀가 연결된 기기 없음 | `이 자녀에 연결된 기기가 없어요` + `[기기 추가]` | ②③ 선택 불가 |
| 지급 실패 | 트랜잭션 실패 | `지급하지 못했어요` + `[다시 시도]` | 시트 유지 |
| 상한 있음? | 보너스는 일일 상한과 별도 | 일일 상한 안내 없음(보너스는 부모 지급이라 상한 차감 없음) | 원장 기록 |

**예외·엣지** — ① 자녀 통합은 모든 기기, ② ③은 고른 기기에서만 쓰인다. ③ 기기 공용은 다른 자녀도 쓸 수 있음(공용 기기일 때 가장 의미 있음). 개인 기기(자녀 1명)에서 ③은 ②와 실질적으로 같지만 잔액 풀은 분리 저장된다. 더블탭 방지(지급은 한 번만).

---

### P08 공통 설정 (계정 · 동기화 · 기기/페어링 · 삭제 방지 · HeartbeatConfig · 아이 추가)

> v1.3 신규 — P02 우측 상단 `⚙️`로 여는 **공통 설정 전용 페이지**. 가족 공통(아이와 무관) 항목만 모은다. 아이별 설정은 두지 않고(그건 P02 하단 박스 → P04), **`아이 추가`의 유일한 진입점**이다(홈 페이저에 아이 추가 카드 없음).

**개요** — 부모 인증 세션 안에서 열리는 페이지. ① Google 계정/로그인·가족 ID 연결 ② 동기화 상태(대기 건수·마지막 동기화·`[지금 동기화]`) ③ 기기·페어링(P03) ④ 테스트 모드(`DEMO_FREE_SWITCH`) ⑤ 앱 삭제 방지(기기 관리자) ⑥ `HeartbeatConfig` 주기 ⑦ `아이 추가` ⑧ 기타(부모 PIN 변경·가족 이름·합류 코드 보기·업데이트 확인·연결 해제).

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 계정 | Firebase Auth `currentUser` (Google provider 여부, `uid`, email), `parents/{parentUid}`, `familyId` | Google 로그인 상태·가족 연결 |
| 동기화 | `local.syncedIds` 크기, 대기 큐 건수(원장·사용 델타·잠금 로그), `local.lastSyncAt` | 동기화 상태 표시 |
| 기기·페어링 | `devices/*` (`name`, `deviceType`, `childIds`, `pairing.state`) | 요약 + P03 진입 |
| 테스트 모드 | `DEMO_FREE_SWITCH`, `local.demo` | 토글 |
| 삭제 방지 | `device.uninstallProtection.deviceAdminActive`, `lastDisabledAttemptAt`, `adminDisabledCount`, `local.deviceAdminActive` | 상태·활성화 |
| heartbeat | `device.heartbeat.intervalMinutes`(설정), `appliedIntervalMinutes`, `appliedAt`, `lastHeartbeatAt`, `guardOk`, `permissionsOk`, `serviceRunning` | 주기 설정·적용 상태·마지막 확인 |
| 자녀 목록 | `children/*` (`name`, `grade`, `avatarColor`, `difficultyLevel`) | `아이 추가` 시트 |

**와이어프레임**

```
┌──────────────────────────────┐
│ [←]  공통 설정                 │
│                              │
│ ── 계정 ──                    │
│  Google 로그인 · kim***@gmail │
│  가족 ID  [연결됨]             │
│                              │
│ ── 동기화 ──                  │
│  대기 3건 · 마지막 18:40       │
│  [지금 동기화]                 │
│                              │
│ ── 기기·페어링 ──              │
│  민서 폰 · 거실 태블릿 [기기 관리]│
│                              │
│ ── 테스트 모드 ──  [○ OFF]     │
│  켜면 상단에 '테스트 모드 켜짐' 표시│
│                              │
│ ── 삭제 방지 (기기 관리자) ──   │
│  ● 켜짐 · 마지막 해제 시도 없음  │
│  [삭제 방지 켜기]               │
│  ⓘ 기기 관리자를 끄면 삭제될 수 있어요│
│                              │
│ ── 생존 확인 주기 (HeartbeatConfig) ──│
│  ○5분 ○15분 ●120분 ○180분 [직접]│
│  기기 적용 120분 · 18:20 · 마지막 14:32│
│  확인 불가 기준 255분 (자동 계산)  │
│                              │
│ ── 아이 ──                    │
│  [+ 아이 추가]                 │
│                              │
│ ── 기타 ──                    │
│  부모 PIN 변경 · 가족 이름      │
│  합류 코드 보기 · 업데이트 확인   │
│  연결 해제                     │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 헤더 | `[←] 공통 설정` | 뒤로 → P02(선택 자녀 유지) |
| 2 | 계정 | `Google 로그인 · {email}` / `로그아웃` / `가족 ID` 연결 상태 | 부모 Google 로그인(가족 생성·합류). 가족 ID 수동 연결은 페어링 완성 전 임시 |
| 3 | 동기화 | `대기 {n}건 · 마지막 {HH:MM}` + `[지금 동기화]` | `syncedIds` 제외 대기 건수, `FirebaseSync` 실행 |
| 4 | 기기·페어링 | `{기기명} · {기기명}` + `[기기 관리]` | → P03 |
| 5 | 테스트 모드 | `테스트 모드` 토글 + `켜면 상단에 '테스트 모드 켜짐' 표시` | `DEMO_FREE_SWITCH` — 부모 인증(`D00`) 뒤 이 페이지에서만 토글(§3.4) |
| 6 | 삭제 방지 (기기 관리자) | `● 켜짐` / `○ 꺼짐` + `[삭제 방지 켜기]` + `ⓘ 기기 관리자를 끄면 앱을 삭제할 수 있어요` | **기기 관리자(Device Admin) 방식** — `DeviceAdminReceiver` 활성화 화면 호출. 상태는 `device.uninstallProtection.deviceAdminActive`. 해제 시도(비활성화) 시: 자녀 기기에서 **경고 화면**(`삭제 방지를 끄면 앱을 지울 수 있어요. 부모님께 알려 주세요`) + `ADMIN_DISABLED` 이벤트 즉시 기록(주기와 무관). **OS 한계 명시**: 시스템 설정에서 끝까지 해제하면 그 뒤엔 앱 삭제가 가능함. Device Owner는 MVP 제외(실사용 해제 시도가 보일 때만 재검토) |
| 7 | `HeartbeatConfig` 주기 | 프리셋 `5분` `15분` `120분` `180분` + `[직접 입력]` / `기기 적용 {n}분 · 적용 {HH:MM} · 마지막 확인 {HH:MM}` / `확인 불가 기준 {intervalMinutes×2+15}분 (자동 계산)` | `intervalMinutes`(테스트 `5`/`15` ↔ 운영 기본 `120`/`180`, 기본 `120`). 저장 후 자녀 기기가 다음 핑에 `appliedIntervalMinutes`·`appliedAt`을 보고하기 전까지는 `적용 대기` 표시. 상태(`정상`/`지연`/`확인 불가`)는 `intervalMinutes × 2 + 15분` 자동 임계치 기준, 마지막 확인 시각 상시 표시, 자동 벌점 없음. `ADMIN_DISABLED`·핵심 권한 해제·서비스 재시작 이벤트는 주기와 무관하게 즉시 기록 |
| 8 | `아이 추가` (여기서만) | `[+ 아이 추가]` → `자녀 추가` 시트 | P01 자녀 추가 시트(이름·학년 `초1~초6`·프로필 색 6칩 자동 배정·난이도 1~5) 그대로 재사용. `[추가]` → `children/{childId}` 생성 → P02 페이저에 새 카드. **홈 페이저에 아이 추가 카드 없음 — 아이 추가 진입점은 이 페이지가 유일** |
| 9 | 기타 | `부모 PIN 변경` · `가족 이름` · `합류 코드 보기` · `업데이트 확인` · `연결 해제` | PIN 변경(기존 PIN → 새 PIN 2회), `families.displayName`, `family.joinCode`, C06 수동 확인, 연결 해제 확인 다이얼로그 |
| 10 | 테스트 모드 바 | (켜짐일 때) `테스트 모드 켜짐 · [부모 ↔ 자녀]` | 전 화면 상단 고정 |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| 삭제 방지 꺼짐 | `deviceAdminActive == false` | `○ 꺼짐` + `[삭제 방지 켜기]` | 시스템 기기 관리자 활성화 화면 |
| 삭제 방지 해제 시도 있음 | `lastDisabledAttemptAt != null` | `마지막 해제 시도 {HH:MM}` (danger) + 타임라인에 `ADMIN_DISABLED` | 자동 처벌 없음, 부모 확인 |
| 주기 적용 대기 | `intervalMinutes != appliedIntervalMinutes` | `적용 대기 — 기기 적용 {n}분 · 적용 {HH:MM}` | 다음 핑 수신 시 갱신 |
| heartbeat 확인 불가 | 공백 ≥ `intervalMinutes × 2 + 15분` | `확인 불가 · 마지막 확인 HH:MM` | 자동 벌점 없음 |
| `OFFLINE` | 오프라인 | `오프라인 상태예요. 동기화·계정 변경은 연결되면 할 수 있어요` | 로컬 설정은 저장, 서버 작업 비활성 |
| `LOADING` | 동기화 상태 조회 중 | `동기화 상태 확인 중…` | — |

**예외·엣지** — 이 페이지는 부모 인증 세션 안에서만 열린다(자녀 기기에서 `⚙️`가 보이더라도 `D00` 없이 진입 불가). 삭제 방지(기기 관리자)는 주로 자녀 기기에서 켜는 항목이고, 부모 기기에도 같은 화면이 보인다(상태만 다름). 시스템 설정에서 해제된 것은 앱이 차단할 수 없으므로 **해제 시도 시점에 경고 화면 + `ADMIN_DISABLED` 로그**로 남기고, 실제 해제는 OS가 허용하는 한계를 카피에 명시한다.

---


### C00 공용 태블릿 프로필 선택 + 시작 증빙 촬영

**개요** — 공용 기기(`device.childIds.size >= 2`)의 진입 화면. 둥근 큰 아바타 카드로 누가 쓸지 고르고, **선택 즉시** 전면 카메라로 시작 증빙 셀카 1장을 찍어 부모에게 전송(비공개 Storage)한 뒤 C01로 간다.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 기기 정보 | `device.name`, `device.deviceType` (표시), `device.childIds` (2명+) | 헤더·카드 수 |
| 자녀 프로필 | `children/{childId}` (`name`, `avatarColor`, `grade`, `baseRemainingSec`, `childWideBonusSec`, `earnedSecToday`, `challengeState`, `carryoverPenaltySec`) | 아바타 카드·남은 시간·상태 칩 |
| 기기 전용·공용 잔액 | `device.childDeviceBonusSec[childId]`, `device.bonusRemainingSec` | 카드 하단 남은 시간 상세 |
| 기기 내역 세션 | `device.activeChildId`, `device.activeSessionId` | 전환 시 이전 차감 중지 |
| 증빙 설정 | `audit.required = true` (공용 자동), `session.audit.start` | 촬영 필수 |
| 권한 | `CAMERA` (앱 권한), `audit.status` | 카메라 미허용 시 요청 |

**와이어프레임**

```
┌──────────────────────────────┐
│ 거실 태블릿 📲 · 공용(2명) [부모 모드]│
│                              │
│  ┌─── 시 작 증 빙 촬 영 ───┐    │
│  │      전면 카메라 프리뷰     │    │
│  │      얼굴이 나오게 해 주세요  │    │
│  │   [ 📸 사진 찍고 시작하기 ]  │    │
│  └──────────────────────┘    │
│                              │
│         누가 쓸래요?          │
│ ┌────────────┐ ┌────────────┐ │
│ │   ( 민 )     │ │   ( 서 )     │ │
│ │    민서       │ │    서연       │ │
│ │  남은 65분    │ │  남은 20분    │ │
│ │  [도전 가능]  │ │  [잠김]      │ │
│ └────────────┘ └────────────┘ │
│                              │
│  ⓘ 시작 사진은 부모님 확인용으로  │
│    전송되고 7일 뒤 삭제돼요        │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 헤더 | `{기기명} 📲 · 공용({n}명)` + `[부모 모드]`(D00 게이트) | — |
| 2 | 프로필 카드 | `ChildBadge` 큰 아바타 96dp + 이름(24sp Bold) + `남은 {n}분` + 상태 칩(`도전 가능`/`상한 도달`/`잠김`) | 카드 탭 → 촬영 단계로 전환(카메라 프리뷰) |
| 3 | 촬영 단계 | `얼굴이 나오게 해 주세요` + 전면 프리뷰(원형 마스크 없이 둥근 카드) + `[📸 사진 찍고 시작하기]` | 탭 → 480px JPEG 촬영 → Storage 업로드 → C01 |
| 4 | 촬영 안내 | `ⓘ 시작 사진은 부모님 확인용으로 전송되고 7일 뒤 삭제돼요` | — |
| 5 | 재촬영 | `[다시 찍기]` | 촬영 후 리뷰 단계에서 |
| 6 | 오프라인 안내 | `오프라인 상태예요. 사진은 이 기기에 암호화해 저장하고 연결되면 보내 드려요` | 로컬 암호화 큐(`pendingAuditPhotos`), 진행 가능 |
| 7 | 잔액 상세(탭) | 카드 탭 시 짧은 미리보기: `기본 25 · 보너스 10 · 이 기기 전용 0 · 기기 공용 30` | 기기 공용은 자동 차감 ON일 때만 사용 |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `LOADING` | 자녀 정보 로드 중 | 카드 스켈레톤 2개 | — |
| `ERROR` | 로드 실패 | `프로필을 불러오지 못했어요` + `[다시 시도]` | — |
| `PERMISSION_MISSING` 카메라 | CAMERA 권한 없음 | `사진을 찍어 부모님께 보내야 시작할 수 있어요` + `[카메라 허용]` | 시스템 권한 요청, 거부 시 `설정에서 허용해 주세요` |
| 카메라 사용 불가 | 카메라 점유·하드웨어 오류 | `카메라를 열지 못했어요` + `[다시 시도]` | 시작 불가(보상 확정까지 가면 안 됨) |
| `OFFLINE` | 오프라인 | 상단 오프라인 배너 + 6번 안내 | 촬영 필수, 로컬 큐 → 진행 |
| 업로드 실패 | Storage 오류 | `사진을 보내지 못했어요. 이 기기에 저장해 뒀다가 연결되면 보내요` | 큐에 보관, `uploadState: "queued"`로 진행 |
| 남은 시간 0 | 잠그면 | 카드에 `잠김` 칩 → 선택 시 곷바로 C05(잠금) | 프로필 선택 후 C05 |
| `PREVIEW` | 부모 미리보기 | 촬영 생략(바로 C01), 상단 미리보기 바 | §3.5 |

**예외·엣지** — 선택을 바꾸면 이전 자녀의 기기 활성 차감을 먼저 중지(`device.activeChildId` 교체). 촬영은 선택한 자녀마다 새로 한다(재사용 금지). 사진은 480px 전면 1장, 7일 TTL. 사진 업로드가 실패해도 로컬 큐에 들어가면 진행 가능하나, **촬영 자체를 안 하면 시작 불가**.

---

### C01 자녀 홈

**개요** — 자녀의 기분 화면. 남은 시간 게이지, 동시 사용 배낱, `[문제 풀기]`·`[오늘의 도전미션]`·`[시간 요청]`, 스트릭·도장판·용돈, 부모 모드 진입. 공용 태블릿은 헤더에 `[프로필 바꾸기]`.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 자녀 | `child.name`, `avatarColor`, `grade`, `difficultyLevel` | 헤더·강조색 |
| 남은 시간 | `child.baseRemainingSec`, `child.childWideBonusSec`, 기기: `device.childDeviceBonusSec[childId]`, `device.bonusRemainingSec`, `device.bonusAutoDrawForPersonal` | 게이지·분해 |
| 오늘 상한 | `child.rewardTime.capPerDayMin`, `child.earnedSecToday`, `child.dateKeyToday` | `오늘 상한까지 N분 남음` / `CAP_REACHED` |
| 도전미션 | `child.dailyChallenge` (`enabled`, `bonusMinutes`, `bonusWon`), `child.challengeState` (`dateKey`, `status`, `deviceId`, `questionId`), `challenges/{dateKey}` (`leaseExpiresAt`, `deviceId`) | 도전 카드 상태 |
| 시간 요청 | `child.activeRequestId`, `child.requestCountToday`, `child.requestDateKey`, `timeRequests/{id}` (`status`, `minutes`) | 요청 버튼·대기 |
| 스트릭·배지 | `child.streakDays`, `child.badges[]`, `child.exp`, `child.level`, `child.lastStudyDateKey` | 도장판 |
| 용돈 | `child.allowanceBalanceWon`, `child.rewardAllowance.enabled` | 용돈 카드 |
| 동시 사용 | `device.online`, 다른 기기의 `device.online && activeChildId == childId` (실시간) | 2배 차감 배낱 |
| 기기·역할 | `device.deviceType`, `device.childIds`, `device.name`, `device.permissions.*` | 헤더·가드 |
| 이월 벌점 | `child.carryoverPenaltySec` | 상한/기본 설명 |
| 이월 옵션 | `child.carryoverConfig` (`enabled`, `ratioPercent`, `requireCompletedSession`, `scoreCondition`), `child.carryoverEligibleToday`, `child.completedSessionsToday`, `child.bestSessionScoreToday` | `내일로 +N분 이월 예정` 안내 |
| 읽기 전용 미리보기 | `previewMode` | 부작용 차단 |

**와이어프레임**

```
┌──────────────────────────────┐
│ (민) 민서  📱 민서 폰    [⚙]  │
│                              │
│ ┌──────────────────────────┐ │
│ │       오늘 남은 시간        │ │
│ │        ╭──────╮           │ │
│ │        │ 65분 │           │ │
│ │        ╰──────╯           │ │
│ │   기본 25분 · 보너스 10분   │ │
│ │   이 기기 전용 0분 · 기기 공용 30분│
│ │   매일 06:00에 새로 채워져요  │ │
│ │   내일로 +12분 이월 예정    │ │
│ └──────────────────────────┘ │
│                              │
│ ⚠ 다른 기기에서도 사용 중 · 2배 차감│
│                              │
│    ( mascot_cheer )          │
│      오늘도 해 볼까요?         │
│ ┌──────────────────────────┐ │
│ │ 📝  문제 풀기               │ │
│ │     오늘 상한까지 34분 남았어요│ │
│ └──────────────────────────┘ │
│ ┌──────────────────────────┐ │
│ │ ⭐  오늘의 도전미션 (+2단계)  │ │
│ │     하루 1번 · 성공하면 +20분 │ │
│ └──────────────────────────┘ │
│ ┌──────────────────────────┐ │
│ │ 🙋  부모님께 시간 요청       │ │
│ └──────────────────────────┘ │
│                              │
│ 🔥 연속 3일   도장판 ●●○●○●○  │
│ 용돈 1,200원 · [지난 기록]     │
│                              │
│          [부모 모드]          │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 헤더 | `(민) 민서` + `DeviceChip` (`📱 민서 폰` / `📲 거실 태블릿`) + (공용) `[프로필 바꾸기]` + `[⚙]`(지난 기록·용돈 내역) | 공용 `[프로필 바꾸기]` → 촬영 확인 → C00. 미리보기 바가 있으면 그 아래 |
| 2 | 남은 시간 게이지 | `오늘 남은 시간` + 원형 게이지 중앙 `65분`(기본 25 + 보너스 10 + 이 기기 전용 0 + 기기 공용 30 합산) + `기본 25분 · 보너스 10분` + (기기 전용/공용 있으면) `이 기기 전용 N분 · 기기 공용 N분` + `매일 06:00에 새로 채워져요` | `RingGauge`, 프로필 색. 게이지 총합 = 전체 풀 합산(기기 공용 포함). 1분마다 실시간 감소(사용 중일 때) |
| 3 | 동시 사용 배낱 | `⚠ 다른 기기에서도 사용 중 · 2배 차감` (`danger`/`warn` 배낱) | 같은 자녀가 다른 기기에서도 `online && activeChildId==childId`일 때 |
| 4 | 마스코트 | `mascot_cheer.webp` 120dp + `오늘도 해 볼까요?` | 대기 시 `mascot_default`로 교체 |
| 5 | 문제 풀기 CTA | 제목 `문제 풀기` + 부제 ① 상한 남음: `오늘 상한까지 34분 남았어요` ② 상한 도달: `연습 문제 풀기 (보상 없음)` + `오늘은 보상 시간을 다 받았어요` | ① → C03(일반) ② → C03 연습 모드 |
| 6 | 도전미션 카드 | 제목 `오늘의 도전미션 (+2단계)` + 부제 상태별: 가능 `하루 1번 · 성공하면 +20분` / 다른 기기 진행 `태블릿에서 푸는 중 · 12분 남음` / 완료 `오늘 도전 성공! 내일 또 도전해요` / 실패 `오늘 도전은 끝났어요. 내일 다시 도전해요` / 오프라인 `인터넷에 연결되면 시작할 수 있어요` / 꺼짐: 카드 숨김 | 온라인 선점 → C03 도전 모드. `capMode` 별도라 상한 넘어도 지급 |
| 7 | 시간 요청 | `부모님께 시간 요청` — ① 대기 없음: 활성 ② 대기 중: `부모님 확인 기다리는 중 · 20분` + `[요청 취소]` ③ 하루 한도(3회): `오늘은 요청을 다 보냈어요. 내일 또 해요` ④ 거절 후: `부모님이 오늘은 안 된다고 했어요` 안내 | D01 시트 |
| 8 | 스트릭·도장판 | `🔥 연속 3일` + 이번 주 7칸 도장판(●/○) + 배지 미리보기 | `streakDays`, `badges` |
| 9 | 용돈 | `용돈 1,200원` (탭 → 용돈 내역 시트: 잔액·적립·정산 원장, `[정산 요청]`) | `allowanceBalanceWon` |
| 10 | 부모 모드 | 하단 작은 글씨 `[부모 모드]` | D00 PIN 게이트 → 성공 시 P02 (정식 빌드 필수) |
| 11 | 오프라인 배낱 | `오프라인 상태예요 · 연결되면 다시 맞춰져요` | — |
| 12 | 도장 표시 | `오늘 도장` — 오늘 1문제 이상 풀면 찍힘 | `lastStudyDateKey` |
| 13 | **이월 예정 안내** | ① 아직 미충족: `오늘 1회 풀고 80점 넘기면 내일로 +12분 이월돼요` (점수 조건 OFF면 `오늘 1회 끝내면 내일로 +12분 이월돼요`) ② 충족: `내일로 +12분 이월 예정` ③ 이월 꺼짐: 숨김 | `carryoverConfig.enabled`. N = **오늘 여유분(`todayRemaining`) × `ratioPercent`(기본 50%)** (상한 없음 — 기존 `carriedMinutes`는 재감쇠 없이 유지). `1회 완료` = 부모가 정한 문항 수를 끝까지 풀어 제출한 시점. 점수 조건 ON이면 그날 완료 회차 중 **최고 점수 ≥ `minScorePercent`** 이어야 이월(한 회라도 달성하면 유지). `06:00` 리셋 시 `carriedMinutes += todayRemaining × 비율`. 조건 못 채운 날은 기존 `carriedMinutes` 유지 + `todayRemaining`만 0 리셋 |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| 남은 시간 0 | 모든 풀 합산 0 | −（가드） 자동 이동 | C05 잠금 화면 |
| `CAP_REACHED` | `earnedSecToday >= capPerDayMin` | `butter` 배낱 + CTA가 `연습 문제 풀기 (보상 없음)` | 연습 모드 출제 |
| `LOADING` | 첫 로드 | 게이지 스켈레톤 | — |
| `ERROR` | 로드 실패 | `mascot_retry` + `정보를 불러오지 못했어요` + `[다시 시도]` | — |
| `OFFLINE` | 오프라인 | 오프라인 배낱 | 로컬 잔액으로 표시, 도전 카드 비활성 |
| 도전 진행 중(다른 기기) | `challenges/{dateKey}` lease 유효 && `deviceId != 내 기기` | `태블릿에서 푸는 중 · N분 남음` + `[여기서 이어서 풀기]`(lease 만료 시만 활성) | 선점 만료 후 같은 문제 이어받기 |
| 시간 요청 대기 1건 | `activeRequestId != null` | 요청 버튼 비활성/대기 표시 | `[요청 취소]` 가능 |
| `PREVIEW` | 부모 미리보기 | 상단 바 `미리보기 중 (민서 ▾) · [부모 모드로 돌아가기]` | 도전·요청·차감 무효 |
| 기기 권한 꺼짐 | `device.permissions.usageStats == false` | `warn` 배낱 `사용 시간을 확인할 수 없어요. 부모님께 알려 주세요` | — |

**예외·엣지** — 공용 태블릿에서 프로필 전환 시 기존 자녀 차감 중지 → C00 새 촬영. 잠금 중인데 잠금 해제(부모 PIN 보너스)되면 C01로 복귀. 마지막 1분 미만은 `1분`으로 올림 표시. 도장은 하루 1칸. 앱 재개(포그라운드) 시 잔액·도전 상태 재구독. **C03(문제 풀이)·C04에 있는 동안에는 시간 차감이 없다**(§6.1 — 잔여가 남아 있을 때 자발적으로 풀어도, 0분 잠금 상태에서 풀어도 동일). 부모 모드 진입은 `[부모 모드]` → D00 부모 PIN만이며 뒤로가기로 부모 화면에 가지 않는다(§3.6).

---

### C02 자녀 단말 온보딩

> **정식 배포 전환 시 활성화** — 이 온보딩과 ① 6자리 코드 입력은 `PAIRING_REQUIRED` 플래그로 게이트한다. 테스트 모드는 정식 빌드에도 포함되지만 공통 설정(P08, 부모 인증 `D00` 뒤)에서 켠 경우에만 S01에서 바로 샘플 가족으로 진입한다(§3.4 무페어링 테스트 모드). **테스트 모드가 꺼져 있으면 이 화면이 자녀 기기의 정식 연결 경로다.**

**개요** — 자녀 기기 첫 연결(정식 흐름). ① 6자리 코드 입력 → ② 권한 체크리스트 5단계 → ③ 1분 잠금 테스트 → ④ 첫 레벨 진단 5문항 → C01. 테스트 모드(무페어링)에서는 건너뛴다.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 기기 등록 정보 | `devices/{deviceId}` (`name`, `deviceType`, `childIds`), `device.pairing` (`code`, `expiresAt`, `state`) | 코드 검증·표시 |
| 자녀 표시 | `children/{childId}` (`name`, `avatarColor`, `grade`) | 연결 완료 화면 |
| 권한 상태 | `device.permissions` (`notifications`, `usageStats`, `accessibility`, `overlay`, `batteryExempt`, `lockTestPassed`) | 5단계 ✓ |
| 설치 앱 목록 | `device.installedApps[]` | 부모 P05용 업로드 |
| 진단 문항 | 로컬/서버 문제팩 (난이도 1~5 각 1문항) | 5문항 진단 |
| 진단 결과 | `child.difficultyLevel`, `child.levelDiagnosedAt` | 저장 |
| 기본 앱 탐지 | 기기 기본 전화·문자 패키지명 | `allowedAppsLocked` 기본값 |

**와이어프레임 (① 코드 입력)**

```
┌──────────────────────────────┐
│ [←]                           │
│   ( mascot_default )          │
│   부모님 화면의 6자리 코드를       │
│   넣어 주세요                  │
│                              │
│   [ ] [ ] [ ] [ ] [ ] [ ]    │
│                              │
│    1  2  3                   │
│    4  5  6                   │
│    7  8  9                   │
│   [지우기] 0  [연결하기]         │
│                              │
│   코드는 5분동안만 쓸 수 있어요     │
└──────────────────────────────┘
```

**와이어프레임 (② 권한 5단계)**

```
┌──────────────────────────────┐
│ [←]  기기 준비        1/5     │
│ ──●──────────────────────  │
│   ( mascot_cheer )           │
│                              │
│ ┌──────────────────────────┐ │
│ │ 1  🔔 알림           필요해요  │ │
│ │   남은 시간을 알려주고 잠금 화면을 │ │
│ │   띄우기 위해 필요해요           │ │
│ │   [설정 열기]       ✓ 완료     │ │
│ └──────────────────────────┘ │
│ ┌──────────────────────────┐ │
│ │ 2  📊 사용 정보 접근        │ │
│ │   어떤 앱을 몇 분 씈는지 시간을  │ │
│ │   재기 위해 필요해요.          │ │
│ │   다른 내용은 보지 않아요          │ │
│ └──────────────────────────┘ │
│ … 3 접근성 · 4 오버레이 · 5 배터리  │
│                              │
│   [ 설정 열기 ] → 돌아오면 자동 확인│
└──────────────────────────────┘
```

**와이어프레임 (③ 1분 잠금 테스트)**

```
┌──────────────────────────────┐
│   ( mascot_cheer )           │
│     잠금 테스트 0:58            │
│                              │
│   지금 다른 앱을 열어 보세요        │
│   시간이 되면 잠금 화면이 떠야 해요   │
│                              │
│   [ 잠금 화면 미리 보기 ]          │
│                              │
│   통과하면 아래 배지가 생겨요        │
│   □ 잠금 준비 완료               │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 단계/요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 코드 입력 | `부모님 화면의 6자리 코드를 넣어 주세요` + 6칸 + 자체 `Keypad` + `[연결하기]` | `devices` 쿼리 `pairing.code == 입력 && state == "pending" && expiresAt > now` → 성공 시 `pairing.state="paired"`, `pairedDeviceInfo` 기록 |
| 2 | 잘못된 코드 | `코드를 다시 확인해 주세요` + 남은 시도(5회) | 5회 오류 시 30초 지연 |
| 3 | 만료 | `코드가 만료됐어요. 부모님께 새 코드를 받아 주세요` | 재발급 안내 |
| 4 | 연결 완료 | `{이름}의 기기로 연결됐어요!` + `ChildBadge` + `DeviceChip` 표시 | `[다음: 기기 준비]` |
| 5 | 권한 체크리스트 | `기기 준비 1/5` — 5단계: ① `알림` ② `사용 정보 접근` ③ `접근성 서비스` ④ `다른 앱 위에 그리기` ⑤ `배터리 최적화 제외 · 자동 시작` | 각 줄: 제목 + 설명(벤치마크 5-4 문구) + `[설정 열기]` → 돌아오면 자동 재확인 ✓ |
| 6 | 접근성 문구 | `지금 열린 앱의 이름만 확인해요. 화면 글자·입력·메시지는 읽지 않아요. 안드로이드 접근성 화면에 ‘완전히 제어’라고 보이는 건 모든 접근성 앱에 똑같이 뜨는 안내예요` | — |
| 7 | 배터리 문구 | `(삼성) 설정 → 배터리 → 백그라운드 사용 한도 → 절전 예외 앱에 풀고놀이 추가` | — |
| 8 | 잠금 테스트 | `지금 1분 테스트: 다른 앱을 열어 잠금 화면이 뜨는지 확인해요` + 카운트다운 + `[잠금 화면 미리 보기]` | 1분 내 잠금 화면 표시되면 ✓ → `lockTestPassed=true`, `mascot_happy` + `잠금 준비 완료!` 배지 |
| 9 | 테스트 실패 | `잠금 화면이 아직 안 떴어요. 권한을 다시 확인해 주세요` + 부족 권한 강조 | 재시도 |
| 10 | 레벨 진단 | `민서의 문제 실력을 알아 볼 거예요 · 5문제` → 한 화면 1문항(C03와 동일 컴포넌트, 점수·보상 없음) | 결과 저장 |
| 11 | 진단 결과 | `시작 난이도는 3단계예요` + `mascot_happy` + `[시작하기]` | `child.difficultyLevel`, `levelDiagnosedAt` 저장 → C01 |
| 12 | 삭제 방지 안내(별도) | 연결 완료 후 `기기 관리자(삭제 방지)는 공통 설정 ⚙️에서 켤 수 있어요` | 권한 5단계와 별개 · 기기 관리자 활성화·상태 확인은 **P08 공통 설정**에서만. 해제 시도 시 경고 화면 + `ADMIN_DISABLED` 기록 |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `LOADING` | 코드 검증 중 | `확인하는 중…` | 버튼 비활성 |
| `OFFLINE` | 오프라인 | `인터넷에 연결되면 연결할 수 있어요` | 코드 입력 버튼 비활성 |
| `PERMISSION_MISSING` | 단계별 ✓ 아직 | 해당 줄 강조 + 다음 줄 비활성 | `[설정 열기]` |
| 진단 중 중단 | 앱 종료 | 재진입 시 `이어서 할까요?` (임시 저장) | 이어하기 |

**예외·엣지** — 진단 문제는 보상·오답 다시풀기 없음(점수만 기록). 권한 하나가 거부된 상태로 진행하려 하면 `잠금 테스트` 단계에서 막힌다. 연결 완료 시 기기 개인/공용 분기는 서버 `device.childIds.size`로 C00 vs C01 자동 결정.

---

### C03 문제 풀이 화면 (한 화면 1문항)

**개요** — 한 화면에 문제 1개. 상단 진행 바·문제 번호·TTS 스피커, 큰 문제 카드, 유형별 입력(`choice` 큰 선택 카드 / `short` 숫자 키패드 / `unit_split` 단위칸), 하단 고정 CTA 1개. 오답은 점수 비공개로 다시 풀기(50%) 선택. 마지막 문제 확인 후 C04(증빙 촬영). **C03(문제 풀이 화면)에 있는 동안은 잔여 시간 차감이 완전히 멈춘다** — 잔여가 남아 있을 때 자발적으로 풀어도, 0분이라 잠긴 상태에서 풀어도 동일하며, 무입력 idle 타임아웃 제한 없이 **문제를 푸는 시간은 무한 허용**이다(§6.1).

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 세션 | `session` (`attemptId`, `type: quiz/challenge`, `missionId`, `questions[]`, `state`) | 진행률 |
| 문항 | `question` (`id`, `kind`, `prompt`, `choices[]`, `answer`, `unitFields[]`, `solutionSteps[]`, `gradingPolicy`, `source_type`[부모 미리보기 전용]) | 문제·입력 유형 |
| 진입 모드 | `quizMode` 값: `normal` / `challenge` / `practice` / `diagnosis` / `preview` | 배지·보상 |
| 도전 선점 | `challenges/{dateKey}` (`attemptId`, `deviceId`, `leaseExpiresAt`, `state`) | 도전 진행 |
| 잔액·상한 | `child.earnedSecToday`, `child.rewardTime.capPerDayMin` | `practice` 전환·상한 안내 |
| 읽어주기 | `child.readingSpeechRate` (0.5..2.0) | TTS |
| 임시 저장 | `local.sessionDraft` (`queueIndex`, `answers[]`, `retryFlags[]`) | 이탈 복귀 |
| 증빙 필요 | `device.childIds.size >= 2` → 마지막 문제 확인 후 C04 촬영 필수 | — |
| 차감 일시정지 | 잔여·잠금 여부와 무관하게 C03 체류 중 차감 중단 (§6.1) | UsageMeter·GuardService 미터링 제외 |

**와이어프레임 (unit_split 예시)**

```
┌──────────────────────────────┐
│ [←] ⭐ 도전미션   3/10   [🔊]  │
│ ████████░░░░░░░░             │
│                              │
│ ┌──────────────────────────┐ │
│ │                         │ │
│ │  영희가 어제 저녁 6시에     │ │
│ │  잠을 자서 오늘 아침 9시    │ │
│ │  반에 일어났다. 몇 시간    │ │
│ │  잔 걸까?            [⤢]  │ │
│ └──────────────────────────┘ │
│                              │
│   ┌────┐시간  ┌────┐분       │
│   │ 15 │      │ 30 │        │
│   └────┘      └────┘        │
│   ⓘ 1시간 90분처럼 쓰면 환산   │
│     힌트를 알려 드려요         │
│                              │
│   1  2  3                     │
│   4  5  6                     │
│   7  8  9                     │
│  [⌫]  0  [다음 칸]            │
│                              │
│ [       확인       ]  (고정)  │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 상단 바 | `[←]` + 모드 칩 (`도전미션` / `문제 풀기` / `연습 문제`) + `{i}/{n}` + `[🔊]` | `[←]` → 종료 확인 다이얼로그 `그만 풀까요? 지금까지 푼 문제는 저장되지 않아요.` `[계속 풀기]` `[그만풀기]` |
| 2 | 진행 바 | `ProgressBar` (프로필 색) | `queueIndex / queue.size` |
| 3 | 마스코트 | 헤더 왼쪽 `mascot_cheer.webp` 44dp | — |
| 4 | TTS 스피커 | `[🔊]` (재생/멈춤 토글) | 스피커 탭 시에만 읽음. 자동 읽기 없음. 다음 문제로 가면 중지. 미디어 음량 0이면 `음량을 올려 주세요` 배너. 음성 데이터 없으면 `음성 데이터를 준비해 주세요` + `[설정]`. 수식 기호는 말로 변환(`×`→`곱하기`) |
| 5 | 문제 카드 | 큰 글자 22~26sp Bold, 스크롤, `[⤢]` 확대 | 탭 → 확대 시트(글자 28sp) |
| 6 | `choice` 보기 카드 | 선택지 글자 18sp, 최소 높이 56dp·상하 패딩 10dp·간격 8dp·모서리 16dp(2026-12-23 축소, 터치 최소 48dp 유지), 짧은 보기(3~4개·10자 이하)는 2×2 그리드, 긴/문장형 보기는 1열. 선택 시 `coral` 테두리 2dp + `coral_soft` 배경 | 한 개만 선택. 선택 후 하단 CTA 활성 |
| 7 | `short` 입력 | 답 표시 상자 + 자체 `Keypad` (0~9·`⌫`) | 숫자·단답. 빈 답이면 CTA 비활성 + `답을 쓰고 확인을 눌러 주세요` |
| 8 | `unit_split` 입력 | `[  ]시간 [  ]분` 두 칸(활성 칸 강조) + `Keypad` + `[다음 칸]` | 칸별 정규화 비교. `gradingPolicy` 환산 힌트: `1시간 90분` → `90분은 1시간 30분이에요. 다시 써 볼까요?`(오답 처리하지 않고 고쳐 쓰게). 모든 칸 빈 채로 제출 금지, 한 칸만 비면 0으로 간주. 앞자리 0 허용 |
| 9 | 음성 답안 입력(선택) | 보조 마이크 버튼 `[🎤]` | `SpeechRecognizer` → 숫자·단어 추출해 입력칸에 채움. 인식 실패 `잘 못 들었어요. 다시 말해 볼까요?` |
| 10 | 임시 저장 | 자동 저장 칩 `임시 저장됨` (2초 표시) | 문제 넘김·앱 이탈 시 `local.sessionDraft` |
| 11 | 하단 고정 CTA | `[확인]` 하나 | 답 유무에 따라 활성/비활성 (높이 64dp, 3D 립) |
| 12 | 오답 후 다시 풀기 | 피드백 카드(점수 미공개): `아쉬워요, 다시 한번 해 볼까요?` + `[다시 풀기 (절반 인정)]` `[다음 문제로]` | 다시 풀기 → 같은 문제 재제시(1회만), 맞히면 `scoreWeight = 0.5`. 점수·정답률 수치 비노출 |
| 13 | 도전미션 표시 | 모드 칩 `⭐ 도전미션` + `하루 1번 · +2단계` | 온라인으로만 시작. `challenges/{dateKey}` 생성(상세 §6.2) |
| 14 | 마지막 문제 안내 | 마지막 확인 직후: `채점 전에 사진 한 장을 찍어요` (공용 기기) | C04 촬영 단계로 |
| 15 | 연습 모드 배지 | `연습 문제 · 보상 없음` | `CAP_REACHED`일 때. 시작 전 배너 `오늘은 보상 시간을 다 받았어요. 이번 문제는 연습이에요` |
| 16 | **미리보기 전용** | 하단 접힌 줄 `QID: {id} · 출처: {source_type}` + `[문제 신고/검토]` | `previewMode == true`일 때만. 시트에 정답·풀이·신고 수 |
| 17 | **차감 일시정지 안내** | (진행 바 아래 얇은 칩) `풀이 중에는 시간이 줄지 않아요` | C03에 있는 동안 UsageMeter·GuardService 1분 델타 차감과 `SPEND` 기록을 **완전 중단** — 무입력 idle 타임아웃 없음(문제 푸는 시간 무한 허용, 어떤 차감도 없음). 완료(C04) 시 획득 보너스는 기존 잔여 시간에 적립되고, 다른 앱 사용으로 돌아갈 때부터 재개 |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `LOADING` | 세션 생성/문항 로드 | 문제 카드 스켈레톤 | — |
| `ERROR` | 문항 로드 실패 | `문제를 불러오지 못했어요` + `[다시 시도]` | — |
| `OFFLINE` | 오프라인 | 상단 배너. 일반 문제 진행 가능, 도전미션은 시작 불가 | 결과는 로컬 저장 후 동기화 |
| 빈 답 제출 | 입력 없음 | CTA 비활성 + `답을 쓰고 확인을 눌러 주세요` | — |
| 환산 힌트 | `gradingPolicy.carryHint` | `90분은 1시간 30분이에요. 다시 써 볼까요?` | 제출 막지 않고 재입력 유도 |
| 상한 도달 | 보상 상한 도달 | 배지 `연습 문제 · 보상 없음` | 보상 0 |
| 미리보기 | `previewMode` | 상단 미리보기 바 + 디버그 줄 | 보상·원장 없음, 신고 버튼 |
| 도전 선점 실패 | 다른 기기 진행 | `다른 기기에서 푸는 중이에요` | C01로 |
| 풀이 중 차감 | C03 포그라운드 | `풀이 중에는 시간이 줄지 않아요` 칩 | **차감 완전 정지 · idle timeout 없음** — 잔여>0 자발적 풀이든 0분 잠금 풀이든 동일. 다른 앱 사용으로 돌아갈 때 재개 |

**예외·엣지** — 문제 수는 부모 설정(기본 10문항, 최대 10문항). 매 도전 새 문항 출제(최근 문항·같은 유형 연속 회피). 문제 미리보기·답안 자가 신고(`[채점이 이상해요]`는 C04에). 빠른 연속 탭 방지(160ms). 뒤로 갔다 복귀 시 `이어서 풀까요?` 확인. **문제 풀이 중에는 어떤 시간 차감도 없다** — 오래 걸리거나 중간에 멈춰 있어도 시간 제한으로 끊지 않으며, 무입력 5분·10분 같은 자동 차감 재개를 두지 않는다. 0분 상태에서 C03에 들어온 경우에도 풀이 중에는 C05가 다시 덮지 않고, 완료 후 획득한 시간만큼 잠금이 풀린다.

---

---

### C04 채점 직전 증빙 촬영 → 결과·해설·따라 읽기 보너스

**개요** — ① (공용 기기) 채점 직전 전면 증빙 셀카 1장 촬영 → ② 결과 화면(3종 컬러 카드 + 마스코트) → ③ 틀린 문제 해설 카드 + **`[소리 내어 따라 읽고 랜덤 보너스 받기]`** 마이크 버튼.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 세션·결과 | `session` (`attemptId`, `questions[]`, `result` {`score`, `correctCount`, `totalCount`, `retriedCount`, `earnedMin`, `earnedWon`, `ruleSnapshot`, `capTrimmed`}, `audit`) | 결과 카드 |
| 채점 입력 | `questions[].userAnswer`, `correct`, `retried`, `scoreWeight`, `solutionSteps[]` | 해설 카드 |
| 보상 규칙 스눕샷 | `result.ruleSnapshot.rewardTime`, `rewardAllowance`, `dailyChallenge`, `readAloudBonus` | 결과 표시·계산 근거 |
| 잔액·상한 | `child.childWideBonusSec`, `child.allowanceBalanceWon`, `child.earnedSecToday`, `child.rewardTime.capPerDayMin` | 상한 잔여 |
| 따라 읽기 상태 | `child.readAloudBonus` (`enabled`, `minMinutes`, `maxMinutes`, `dailyMaxCount`), `child.readAloudCountToday`, `child.readAloudDateKey` | 마이크 버튼 상태 |
| 따라 읽기 문항 상태 | `questions[i].readAloudBonusMin`, `readAloudAttempts`, `readAloudState` 값: `idle` / `listening` / `checking` / `success` / `retry` / `fallback` | 버튼 상태 |
| 스트릭·레벨 | `child.streakDays`, `child.exp`, `child.level`, `child.badges[]` | 경험치 바·연속일 |
| 증빙 | `session.audit.required`, `session.audit.end` (`storagePath`, `capturedAt`, `uploadState`), `audit.status` | 촬영·업로드 |
| 자녀 | `child.name`, `avatarColor` | 강조색 |

**와이어프레임 (결과 + 해설)**

```
┌──────────────────────────────┐
│         ( mascot_happy )      │
│           참 잘했어요!          │
│                              │
│ ┌──────┐ ┌──────┐ ┌──────┐   │
│ │  85점 │ │ +16분 │ │ 연속 3 │   │
│ │  점수  │ │획득 시간│ │   🔥  │   │
│ └──────┘ └──────┘ └──────┘   │
│  획득 용돈 +320원 · 오늘 상한   │
│  까지 34분 남았어요             │
│ ┌──────────────────────────┐ │
│ │ 경험치 120/200   Lv.3     │ │
│ │ ▓▓▓▓▓▓░░░░░░              │ │
│ └──────────────────────────┘ │
│                              │
│  틀린 문제 1개                 │
│ ┌──────────────────────────┐ │
│ │ 3번 · 75 - 15 = 60이에요    │ │
│ │ 풀이: 75에서 15를 빼면 60     │ │
│ │ [🔊 해설 듣기]                │ │
│ │ ┌────────────────────┐  │ │
│ │ │ 🎤 소리 내어 따라 읽고 │  │ │
│ │ │    랜덤 보너스 받기   │  │ │
│ │ └────────────────────┘  │ │
│ └──────────────────────────┘ │
│                              │
│ [       확인       ]          │
└──────────────────────────────┘
```

**와이어프레임 (채점 직전 증빙 촬영 — 공용 기기)**

```
┌──────────────────────────────┐
│        채점 전에 사진 한 장         │
│                              │
│  ┌────────────────────────┐  │
│  │      전면 카메라 프리뷰      │  │
│  │      얼굴이 나오게 해 주세요   │  │
│  └────────────────────────┘  │
│                              │
│  [ 📸 사진 찍고 채점하기 ]         │
│  다시 찍기                      │
│  ⓘ 부모님 확인용 · 7일 뒤 삭제    │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 증빙 촬영 (공용 필수) | `채점 전에 사진 한 장을 찍어요` + 전면 프리뷰 + `[📸 사진 찍고 채점하기]` + `다시 찍기` | 480px JPEG → Storage `audit/{sessionId}/end.jpg` → `audit.status="uploaded"`(start도 함께) or 오프라인 → `pending_upload`(암호화 큐) |
| 2 | 촬영 우회 불가 | 촬영 실패/카메라 거부: `사진을 찍어야 채점할 수 있어요` + `[카메라 허용]` | 어장할 수 없다. 부모 우회만 허용(기록) — 2차 |
| 3 | 결과 마스코트 | 70점 이상 `mascot_happy.webp` + `참 잘했어요!` / 70점 미만 `mascot_retry.webp` + `한 번 더 해 볼까요?` | 점수 기준은 예시(결과 톤은 점수 아닌 “다음 행동 제안” 중심) |
| 4 | 결과 카드 3종 | ① 점수(코랄) `85점` ② 획득 시간(민트) `+16분` ③ 연속일(버터) `연속 3일 🔥` | 각 카드 색·아이콘. 0분이면 `+0분` 대신 `이번에는 시간 보상이 없어요` |
| 5 | 보조 요약 | `획득 용돈 +320원 · 오늘 상한까지 34분 남았어요` / 상한 잘림 시 `오늘 상한에 걸려 {n}분만 지급됐어요` | `result.capTrimmed` |
| 6 | 경험치 바 | `경험치 120/200 Lv.3` + 진행 바 + 레벨업 시 `레벨 업! Lv.4` | 일회성 연출 |
| 7 | 도전 성공 카드(해당 시) | `⭐ 도전미션 성공! +20분` + `추가 용돈 +500원` | `dailyChallenge.bonusMinutes/bonusWon` |
| 8 | 틀린 문제 해설 카드 | 문항 번호 + 한 줄 해설 + `[단계별 풀이 보기]` + `[🔊 해설 듣기]` | `solutionSteps`. 맞춘 문제는 접힌 `맞힌 문제 n개` 목록 |
| 9 | **따라 읽기 마이크 버튼** | `[🎤 소리 내어 따라 읽고 랜덤 보너스 받기]` | 아래 상태별 동작 참고 |
| 10 | 따라 읽기 상태 | `idle` 버튼 / `listening` `해설을 소리 내어 읽어 보세요` + 파형 + `[멈추기]` / `checking` `확인 중…` / `success` `+2분! 따라 읽기 보너스` / `retry` `잘 안 들렸어요. 한 번 더 읽어 볼까요?` + 핵심 키워드 힌트 `핵심: 15시간 30분` / `fallback` `부모님께 확인을 부탁해요` + `[부모님께 보여주기]` | 온디바이스 STT 키워드·숫자 매칭. 1문항 1회 인정, 하루 상한 `dailyMaxCount`(기본 3회), 상금은 `min~max` 랜덤(기본 1~3분) |
| 11 | 따라 읽기 상한·끄기 | 꺼짐: 버튼 숨김 / 하루 상한: `오늘 따라 읽기 보너스는 다 받았어요. 내일 또 해 볼까요?` (버튼 비활성) | `readAloudBonus.enabled`, `readAloudCountToday >= dailyMaxCount` |
| 12 | 다시 풀기 표시 | `다시 풀어서 절반만 점수로 챙겼어요` 칩 (해당 문항) | `retried == true` → `scoreWeight` |
| 13 | 확인 CTA | `[확인]` | C01로. 남은 시간 0이면 C05로 |
| 14 | 채점 이상 신고 | `[채점이 이상해요]` (해설 카드 아래 작은 글씨) | `questionReports`에 기록 + `부모님께 알려 드렸어요` |
| 15 | 미리보기 전용 | 하단 `QID · source_type` + `[문제 신고/검토]` | `previewMode`일 때만. 보상·원장 없음 |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `OFFLINE` 보상 미확정 | 결과 저장 전 오프라인 | `결과는 저장했어요. 연결되면 보상을 넣어 드릴게요` | `pendingRewardCommits`에 저장, attemptId 멱등 |
| 중복 제출 | 같은 `attemptId` 재전송 | 기존 결과 그대로 표시 | 이중 적립 없음 |
| 보상 0 | 규칙·상한으로 0 | `이번에는 시간 보상이 없어요` + 다음 행동 제안 | 마스코트 `retry` |
| 마이크 권한 없음 | RECORD_AUDIO 거부 | `마이크를 허용하면 따라 읽기 보너스를 받을 수 있어요` + `[마이크 허용]` | STT 불가 → `fallback` |
| STT 미지원 기기 | `SpeechRecognizer` 없음 | `이 기기에서는 소리 인식을 할 수 없어요` | `[부모님께 보여주기]` 폴백 |
| 따라 읽기 3회 실패 | `readAloudAttempts >= 3` | `부모님께 확인을 부탁해요` | `fallback` → 부모 확인 큐 |
| 증빙 업로드 실패 | Storage 오류 | `사진은 이 기기에 저장했어요. 연결되면 보내 드릴게요` | `uploadState:"queued"`로 진행 |
| `LOADING` | 채점 중 | `채점하는 중…` (3초 이상 시 진행 안내) | — |

**예외·엣지** — 따라 읽기 보너스는 같은 틀린 문제 1회만 인정(일부러 틀려 반복 수확 방지). 보너스는 `childWideBonusSec`에 적립되고 일일 상한(`capPerDayMin`)에 포함된다(예외 규칙은 부모 설정). 텍스트 키워드는 해설의 핵심 식·정답 숫자·단위. 성공 시 짧은 축하 연출 후 버튼이 `받았어요 ✓`로 비활성. `source_type`은 미리보기가 아닐 때 절대 노출 금지.

---

### C05 시간 만료 잠금 화면

**개요** — 남은 시간 0분 도달 시 자동 전환되는 잠금 화면. 허용 앱 바로가기(전화·문자 + 부모 지정), `[문제 풀고 더 쓰기]`, `[부모님께 시간 요청]`(10/20/30분, 대기 1건), `[부모님 잠금 해제]`(6자리 PIN, 오프라인 가능). 잠금 중에는 3단 워치독으로 실제 화면 전환을 감시하고, 알림이 뜬 것만으로는 잠그지 않으며 실제로 허용 외 앱으로 전환된 경우에만 즉시 재잠근다(§6.8).

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 잔액 0 확인 | `child.baseRemainingSec == 0`, `childWideBonusSec == 0`, 기기 잔액 0 | 잠금 판정 |
| 리셋·요약 | `family.resetHourLocal` (6), `child.dateKeyToday`, `child.earnedSecToday`, 오늘 푼 문제 수(`sessions` 오늘), `child.carryoverPenaltySec` | 안내 |
| 상한 | `child.rewardTime.capPerDayMin`, `child.earnedSecToday` | `CAP_REACHED` 시 연습 모드 |
| 허용 앱 | `device.allowedAppsLocked[]`, `installedApps[]` | 바로가기 아이콘 |
| 요청 상태 | `child.activeRequestId`, `child.requestCountToday`, `child.requestDateKey`, `timeRequests/{id}` (`status`, `minutes`) | 요청 버튼 상태 |
| 수락된 보너스 | `child.childWideBonusSec`, 기기 잔액(실시간 구독) | 승인/해제 시 자동 잠금 해제 |
| 오프라인 해제 | `local.parentPinHash`, `pinFailCount`, `pinLockedUntil` | PIN 검증 |
| 우회 가능 앱 | `device.allowedAppsLocked` 중 게임·브라우저 등 | 경고 배지 |
| 잠금 이벤트 | `lockLogs/{dateKey}/events` (`type`, `pkg`, `trigger`, `recoverMs`, `ts`, `seq`), `local.pendingLockEvents` | 재잠금·타임라인 기록(§6.8 로그 이벤트 표) |
| 워치독 상태 | `local.lockActive`, `local.lastSeq`, `local.lastHeartbeatAt` | 3단 워치독·`HEARTBEAT` |

**와이어프레임**

```
┌──────────────────────────────┐
│   ( mascot_retry )           │
│   오늘 시간을 다 썼어요            │
│   내일 06:00에 다시 채워져요       │
│   오늘 푼 문제 10개 · 받은 시간 35분 │
│                              │
│ ┌──────────────────────────┐ │
│ │ 📝  문제 풀고 더 쓰기      │ │
│ │     보상 시간을 더 받을 수 있어요│ │
│ └──────────────────────────┘ │
│ ┌──────────────────────────┐ │
│ │ 🙋  부모님께 시간 요청      │ │
│ └──────────────────────────┘ │
│                              │
│  바로 쓸 수 있는 앱             │
│  (📞 전화) (✉️ 문자) (🎹 피아노) │
│                              │
│  🔒 부모님 잠금 해제            │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작/데이터 |
|---|---|---|---|
| 1 | 마스코트 | `mascot_retry.webp` 120dp | — |
| 2 | 제목 | `오늘 시간을 다 썼어요` + `내일 06:00에 다시 채워져요` + `오늘 푼 문제 {n}개 · 받은 시간 {n}분` | 이월 벌점 있으면 `내일 06:00에 이월 벌점 {n}분이 먼저 차감돼요` |
| 3 | 문제 풀기 | `[📝 문제 풀고 더 쓰기]` | 상한 남음 → C03(일반) / 상한 도달 → `오늘은 보상 시간을 다 받았어요` + `[연습 문제 풀기 (보상 없음)]`. **C03에 들어간 뒤 풀이 중에는 시간 차감이 없고 C05가 다시 덮지 않는다**(§6.1) |
| 4 | 시간 요청 | `[🙋 부모님께 시간 요청]` → D01 시트(10/20/30분 + 한 줄 메시지) | 요청 후: `요청 보냈어요 · 부모님 확인 기다리는 중 · 20분` + `[요청 취소]`. 대기 1건, 하루 3회 |
| 5 | 거절 알림 | `부모님이 오늘은 안 된다고 했어요. 문제를 풀면 시간을 벌 수 있어요` | `timeRequests.status == rejected` |
| 6 | 승인 반영 | `부모님이 20분을 더 줬어요!` + `mascot_happy` 모션 | 잔액 > 0 → 자동 C01 |
| 7 | 허용 앱 바로가기 | `바로 쓸 수 있는 앱` + 원형 아이콘 나(4~6개) + `[더보기]` | ① 전화·문자 기본 ② 부모 지정 앱. 사용 시간 차감 없음. 허용 앱에서 다른 앱으로 이탈 → 즉시 잠금 화면 복귀 |
| 8 | 부모 PIN 해제 | `🔒 부모님 잠금 해제` | D00 PIN 6자리 → 성공 시 보너스 입력 시트(`10분 단위` `[−] N분 [+]` `[해제하고 시작]`) → 로컬 원장 기록 → 오프라인 가능 → 연결 시 동기화 |
| 9 | PIN 실패 지연 | `PIN이 맞지 않아요 (n/5)` → 5회 시 `30초 뒤 다시 시도해 주세요` | `pinFailCount`, `pinLockedUntil` 저장(재시작에도 유지) |
| 10 | 상시 알림 | `풀고놀이 · 오늘 시간 끝 · 문제를 풀면 더 쓸 수 있어요` | 잠금 상태 동안 유지 |
| 11 | 오프라인 | `오프라인 상태예요. 요청은 연결되면 부모님께 전달돼요` | PIN 해제·허용 앱·연습 모드 가능 |
| 12 | 미리보기 | (미리보기) `미리보기 중` + `[부모 모드로 돌아가기]` | 실제 잠금 아님 |
| 13 | 알림 수신 처리 | (화면 변화 없음 — 알림이 뜬 것만으로 잠그지 않음) | 비허용 앱 헤드업은 조용히 숨기고 무시. 알림 클릭·자동 실행으로 **실제 화면이 허용 외 앱으로 전환된 경우에만** 즉시 C05 재표시. `trigger`·`pkg`·`recoverMs` 기록 |
| 14 | 워치독 | (표시 없음) | 잠금 중 3단 감시: **0~300ms** 접근성/포커스 이탈 즉시 재호출 → **1~3초** 폴링(활성 1초·절전 3초) → **15초~1분** `AlarmManager` 알람. 어떤 경로로 풀려도 실제 전환 시 즉시 재잠금 |
| 15 | 만료 앱 알림 | (지나가는 알림은 그대로) | 사용 시간이 만료된 앱 알림도 수신 자체는 방해·자동 잠금 없음. 알림 클릭·자동 실행으로 실제 화면이 그 앱으로 바뀐 경우에만 몇 초 뒤 종료 체감: C05로 덮고 홈 복귀(Device Owner 하드 잠금은 `suspend`) + `trigger`·`pkg`·`recoverMs` 기록 |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| `CAP_REACHED` | 오늘 상한 도달 | `오늘은 보상 시간을 다 받았어요` + 연습 모드 버튼만 | C03 연습 |
| 요청 대기 1건 | `activeRequestId != null` | 요청 버튼 = `부모님 확인을 기다리는 중 · 20분` + `[요청 취소]` | 취소 시 `cancelled` |
| 요청 한도 | `requestCountToday >= 3` | `오늘은 요청을 다 보냈어요. 내일 또 해요` | 버튼 비활성 |
| 승인 즉시 | 잔액 > 0 | 이 승인 문구 + 1.5초 후 C01 자동 전환 | — |
| 부모 PIN 미설정 | `local.parentPinHash` 없음 | `부모님 PIN이 아직 없어요` | `[부모 모드]`로 설정 안내 |
| `OFFLINE` | 오프라인 | 오프라인 배너 | 요청은 로컬 큐(대기 표시), PIN 해제 가능 |
| `PREVIEW` | 미리보기 | `미리보기 중` | 부작용 없음 |
| 잠금 중 알림 수신 | 비허용 앱 알림이 떴을 때 | 화면 변화 없음(헤드업 숨김) | 잠그지 않음 · 이벤트로 올리지 않음 |
| 잠금 이탈 감지 | 실제 포그라운드가 허용 외 앱 | 즉시 C05 재표시 | 워치독 0~300ms → 1~3초 → 15초~1분 · `GUARD_ESCAPED`(`trigger`·`pkg`·`recoverMs`) 기록 |
| 만료 앱 알림 전환 | 알림 클릭·자동 실행으로 실제 전환 | 몇 초 뒤 C05로 덮고 홈 복귀 | `trigger`·`pkg`·`recoverMs` 기록 |

**예외·엣지** — 잠금 중에도 전화·문자·부모 지정 앱은 사용 시간을 차감하지 않는다. 잠금 화면을 뒤로 가기로 벗슴 불가(시스템 back 무시). 알림이 뜬 것 자체로는 잠그지 않고, 어떤 경로든 잠금이 풀려 실제 화면이 허용 외 앱으로 전환된 경우에만 워치독(0~300ms → 1~3초 → 15초~1분)이 감지해 즉시 재잠금한다. 사용 시간이 만료된 앱의 지나가는 알림은 그대로 두고, 알림 클릭·자동 실행으로 실제 전환이 일어난 경우에만 몇 초 뒤 그 앱을 종료 체감(일반 앱: C05로 덮고 홈 복귀 / Device Owner 하드 잠금: `suspend`) 처리한다. 남은 시간이 조금이라도 생기면(해제·승인·사용 연장) 잠금 해제. 앱을 종료했다 다시 열어도 0분이면 C05. **0분 잠금 상태에서 `[문제 풀고 더 쓰기]`로 C03에 들어간 동안에는 시간 차감이 없고 C05가 다시 덮지 않는다**(풀이 시간 무한 허용 — 다른 앱·런처로 이탈하면 즉시 C05 복귀, §6.1). 재부팅 후 자동 복구(2차).

---

### C06 앱 업데이트 다이얼로그

**개요** — 기존 GitHub Releases 기반 자동 업데이트를 토큰 스타일로 정리. 앱 시작 시 조용히 확인하고 새 버전이 있을 때만 보여준다. 수동 확인은 공통 설정(P08)이나 S01에서도 가능.

**필요 데이터**

| 데이터 | 필드 | 용도 |
|---|---|---|
| 현재 버전 | `BuildConfig.VERSION_NAME`, `VERSION_CODE` | 비교 |
| 릴리즈 정보 | `GitHub releases/latest` (`tag_name`, `assets[0].browser_download_url`, `size`) | `AppUpdater.UpdateInfo` |
| 상태 | `AppUpdater.CheckResult` (`Available`, `UpToDate`, `Failed`) | 다이얼로그 분기 |

**와이어프레임**

```
┌──────────────────────────────┐
│        새 버전이 있어요          │
│           ( mascot_happy )    │
│                              │
│  풀고놀이 0.5.0 버전으로         │
│  업데이트할 수 있어요.            │
│  다운로드가 끝나면 설치 화면이 열려요.│
│  [지금 업데이트]    [나중에]      │
└──────────────────────────────┘
```

**구성 요소·카피**

| # | 요소 | 카피 | 동작 |
|---|---|---|---|
| 1 | 제목 | `새 버전이 있어요` | 마스코트 `mascot_happy` 작게 |
| 2 | 본문 | `풀고놀이 {versionName} 버전으로 업데이트할 수 있어요. 다운로드가 끝나면 설치 화면이 열려요.` | — |
| 3 | 버튼 | `[지금 업데이트]` / `[나중에]` | 다운로드 `DownloadManager` → 설치 화면 |
| 4 | 다운로드 중 | `다운로드 중… {n}%` | 진행률 |
| 5 | 오류 | Toast `업데이트를 확인할 수 없어요. 잠시 후 다시 시도해 주세요` | 수동 확인 시에만 |
| 6 | 최신(수동) | Toast `이미 최신 버전이에요.` | — |

**상태 매트릭스**

| 상태 | 조건 | 표시 | 동작 |
|---|---|---|---|
| 자동 확인중 | 앱 시작 | 안 보임 | 새 버전만 표시 |
| `Available` | 새 versionCode | 위 다이얼로그 | — |
| `UpToDate` | 같거나 낮음 | 자동 시 없음 / 수동 시 토스트 | — |
| `Failed` | 네트워크 오류 | 자동 시 없음 / 수동 시 토스트 | — |
| `OFFLINE` | 오프라인 | 자동 스킵 | — |

**예외·엣지** — 설치 확정과 `이 앱의 설치 허용`은 안드로이드 정책상 사용자가 한 번 눌러야 한다(첫 설치 때). 같은 서명 키로 서명된 APK만 업데이트 된다.

---

### W01 아이용 홈 위젯 (초안)

> v1.3 초안 — 다음 묶음에서 구현 예정. Sanghun 지시(2026-12-23): *"위젯도 하나 기획해줘. 아이입장에서 부모입장에서 필요한 위젯이야."* + *"어차피 0분일때는 잠겨서 위젯을 못봐"*

**개요** — 아이가 런처에서 한눈에 남은 시간과 오늘 목표를 보고 `문제 풀기`로 바로 들어가는 가벼운 위젯. 새싹 곰돌이 표정으로 상태를 말해 준다. 디자인 토큰(§1.1)과 마스코트 톤을 그대로 쓴다. 크기: **`4×1` 슬림** / **`2×2` 카드형** (초안).

**표시**

| 요소 | 카피·표시 | 규칙 |
|---|---|---|
| 새싹 곰돌이 표정 | `여유 😊` / `10분↓ 🏃` | 남은 시간 여유 있음 = `여유 😊`, 10분 이하 = `10분↓ 🏃`. **0분 상태 없음** — 0분이 되면 C05 잠금 화면이 런처를 덮어 위젯을 볼 일이 없기 때문(Sanghun 지적) |
| 남은 시간 | `25분` (큰 숫자) | 전체 풀 합산과 동일(기본+보너스+기기 공용 포함, §6.1) |
| 얇은 게이지 | 가로 4~6dp 게이지 | 남은 시간 비율 |
| 오늘 목표 | `오늘 3/5` | 오늘 완료 문항 / 오늘 목표 문항(부모 설정 문항 수 기준) |
| 버튼 1개 | `[문제 풀기]` | 1-hop → C03(그 아이 문제 풀이). 시간 충전·설정·시간 요청 버튼 없음 |

**공용 태블릿·잠금 화면 규칙**

- **공용 태블릿**(`device.childIds.size >= 2`): 개인 잔여 시간을 위젯에 표시하지 않는다(누구 것인지 헷갈림) → `[문제 풀기]` 탭 시 **C00 프로필 선택**으로 보낸다.
- **잠금 화면 위젯**: 이름·이력·오늘 목표를 숨기고 남은 시간만(또는 아예 숨김) — 개인정보 보호.
- 다른 아이 정보는 절대 섞지 않는다(그 기기의 단일 자녀 스코프).

**갱신·상태**

- 갱신: 시간 변동·문제 완료·heartbeat 수신 시 즉시, 그 외 주기 갱신. 배터리 드레인 없는 이벤트/화면 켤 때 기준.
- 오프라인: 마지막 값 + `기준 HH:MM` 표시.
- 위젯 안에서 설정 변경 없음. 탭 = 해당 아이 C03(공용은 C00) 딥링크.
- 0분이면 위젯을 갱신하지 않고 다음 C05 잠금이 덮는다(위젯에 `0분/시간 요청` 상태를 두지 않음).

---

### W02 부모용 홈 위젯 (초안)

> v1.3 초안 — 다음 묶음에서 구현 예정.

**개요** — 부모가 런처에서 아이별 상태(잔여 시간·오늘 적립·heartbeat 생존/가드)를 한눈에 보고, 줄을 누르면 그 아이 P02 카드로 바로 이동한다. 이상 감지(확인 불가) 중심.

**크기·표시**

| 크기 | 표시·동작 |
|---|---|
| **`4×2`** (기본) | 자녀 1명당 한 줄 요약: `이름 · 남은 시간 · 오늘 적립 · heartbeat 상태(🟢 정상 / 🟡 지연 / 🔴 확인 불가)` — 줄 탭 → **P02 그 아이 카드**로 1-hop(선택 childId로 고정). 옵션 칩 `확인 대기 N건`(시간 요청·이상 의심 있을 때만 코랄색) → P02 확인할 일/P06으로 이동 |
| **`2×2`** (1인 전용) | 위젯 추가 시 아이 1명 선택 — 그 아이 전용 요약(남은 시간·오늘 적립·heartbeat 상태) + 탭 시 그 아이 P02 카드 |

**규칙**

- **heartbeat가 끊기면 숫자보다 `확인 불가 · 마지막 확인 HH:MM`을 위에 크게** 표시하고 오래된 숫자는 `기준 HH:MM`으로 흐리게 — 오래된 숫자를 현재값처럼 보여주지 않는다.
- **위젯 안에서 보너스 지급·승인 실행 금지** — 탭하면 항상 앱을 열고 부모 인증(`D00`) 후 그 아이 화면으로 이동한다.
- 자녀별 줄은 그 자녀 `childId` 스코프만 표시(다른 아이 데이터 섞임 금지). 위젯을 여러 개 놓으면 아이별로 각각 둔다.
- 갱신: 시간 변동·문제 완료·heartbeat 수신 시 즉시, 그 외 주기 갱신. 오프라인은 마지막 값 + `기준 HH:MM`.
- 부모 인증 없이 앱이 열리면 D00 게이트를 먼저 거친다.

---


## 6. 화면 간 공통 로직

### 6.1 사용 시간 차감 우선순위(워터폴)

자녀가 제한 대상 앱을 쓰는 동안 1분(60초) 델타마다 아래 순서로 차감한다. 차감은 모두 `families/{familyId}/usageLedger/{dateKey}/deltas/{deviceId}_{seq}` 문서 생성과 한 트랜잭션으로 묶는다.

| 순서 | 차감 풀 | 필드 | 앱 제한 적용 |
|---|---|---|---|
| 1 | 오늘 기본 시간 잔여 | `child.baseRemainingSec` | **여기에만** `device.perAppMaxMinutes`·`device.allowedApps` 적용 |
| 2 | 자녀+기기 전용 보너스 (가장 좁음) | `device.childDeviceBonusSec[childId]` | 없음 (잔액만 차감) |
| 3 | 기기 공용 보너스 | `device.bonusRemainingSec` | 없음. `device.bonusAutoDrawForPersonal == true`일 때만 |
| 4 | 자녀 통합 보너스 (가장 넓음) | `child.childWideBonusSec` | 없음 (잔액만 차감) |
| 5 | 이월 잔액 `carriedMinutes` (지속 유지) | `child.carriedMinutes` | 없음 (잔액만 차감) — **오늘 여유분(`todayRemaining` = 1~4단계)을 먼저 다 쓰고 0이 된 뒤에만** 차감 |
| 6 | 모두 0 | — | 잠금 → C05 |

- **보너스 시간은 앱 제한 없음** — 2~5단계에서는 앱별 최대 시간·허용 앱 목록을 적용하지 않는다. (단, 부모가 P05에서 명시적으로 `restrictedApps`에 넣은 앱은 보너스 시간에도 잠금 — 이는 "항상 제한"으로 부모가 직접 고른 명시적 차단)
- **기본 시간의 앱별 최대 시간**: `usageLedger/{dateKey}.byApp[childId][packageName]`이 `perAppMaxMinutes[packageName]`에 도달하면 그 앱은 잠금(기본 시간이 남아 있어도). 다른 앱은 계속 기본 시간 사용.
- **기기 공용 미자동 차감**(`bonusAutoDrawForPersonal == false`): 개인 프로필 사용 시 4단계를 건너뛰고 5단계로 간다. 기기 공용 잔액은 C01에 `기기 공용 {n}분(자동 차감 꺼짐)`으로 보이고, 부모가 P07 ①→③ 재지급 또는 토글로 켤 수 있다.
- **표시용 잔여 합계**: `baseRemainingSec + childDeviceBonusSec[childId] + (autoDraw ? bonusRemainingSec : 0) + childWideBonusSec + carriedMinutes`. 0이면 C05.
- **06:00 리셋(runDailyReset)**: ⓪ **이월 계산(`CarryoverConfig`, 자녀별, 2-버킷 모델)** — `carriedMinutes`(이월 잔액)는 **재감쇠·재반감 없이 유지되는 버킷**이고, `todayRemaining`(오늘 여유분 = 오늘 기본 + 보너스 − 오늘 사용)은 **매일 리셋되는 버킷**이다. **조건 달성한 날**: `carriedMinutes += floor(todayRemaining × ratioPercent / 100)` (기본 **50%**, **상한 없음** — 예: 기존 `carriedMinutes` 200분 + 오늘 여유분 30분×50%=15분 → 215분). **조건 못 채운 날**: `carriedMinutes`는 **그대로 유지**(소멸·감쇠 없음)하고, **`todayRemaining`만 0으로 리셋**한다(그날 사용으로 `todayRemaining`이 0이 된 뒤 `carriedMinutes`까지 썼다면 남은 `carriedMinutes`만 유지). **사용 순서**: `todayRemaining`(1~4단계: 기본 → 자녀+기기 → 기기 공용 → 자녀 통합)을 먼저 소진하고, 0이 된 뒤에만 `carriedMinutes`(5단계)에서 차감한다. 조건: ① 그날 **1회(세션) 이상 완료** — `1회 완료` = **부모가 정한 문항 수를 끝까지 풀어 제출한 시점**(중도 이탈 미인정, 점수는 완료 여부와 분리) ② `scoreCondition.enabled`면 그날 완료 회차 중 **최고 점수 `max(sessionScore) >= minScorePercent`**(한 회라도 달성하면 그날 자격 유지 — 이후 낮은 점수 회차가 자격을 취소하지 않음). 이월 갱신은 원장 `carryover`로 기록한다. ① `carryoverPenaltySec`부터 차감하고 `baseGrantedSec = max(0, baseTimeMinByWeekday[today]×60 − 이월 벌점)`, 남은 이월 벌점은 유지 ② `baseRemainingSec = baseGrantedSec` ③ `earnedSecToday = earnedWonToday = requestCountToday = readAloudCountToday = 0`, `dateKeyToday = today` ④ `challengeState = {dateKey: today, status: "none"}` (도전 기회 초기화) ⑤ `base_grant` 원장 기록 ⑥ 이월 벌점 부족분은 다시 다음 날로 ⑦ 위 ⓪에 따른 `carriedMinutes` 갱신. **디자인 메모**: 1-버킷(전체 잔여 × 비율) 방식은 기존 이월분까지 반감되는 역전 버그(예: 230×50%=115 < 기존 200 — `@뮤즈` 발견, Sanghun 확인 카드 진행)가 있어 **이 2-버킷 공식이 권장 수정안**이다.

**문제 풀이 화면(C03) 차감 일시정지 (확정 v1.3 — Unlimited quiz time)**

- **잔여 시간이 남아 있을 때 자발적으로 문제를 풀든, 0분이라 잠긴 상태(C05)에서 문제를 풀든** 포그라운드가 C03·C04(문제 풀이)에 있는 동안은 **시간 차감을 완전히 멈춘다** — 1분 델타 미터링·`usageLedger` 델타·`SPEND` 기록 없음(UsageMeter·GuardService 미터링 제외).
- **무입력 idle 타임아웃 없음** — 중간에 멈춰 있거나 오래 걸려도 문제 푸는 시간은 **무한 허용**이고 어떠한 차감도 없다(무입력 5분·10분 같은 자동 차감 재개 금지).
- 완료(C04 확정) 시 획득 보너스는 기존 잔여 시간에 그대로 적립되고, **다른 앱 사용으로 돌아갈 때부터** 차감이 재개된다.
- 0분 상태에서 C03에 있는 동안 C05가 다시 덮지 않는다. C03를 벗어나 다른 앱·런처로 나가면 즉시 C05(잠금)로 복귀한다.
- 미리보기(`previewMode`)의 C03는 원래 차감·원장이 없다(§3.5).

### 6.2 동시성 제어 3종

**(a) 도전미션 활성 세션 잠금 (`challenges/{dateKey}`)**

- 범위: `childId + date + missionId` (문서 ID = `dateKey`, 가족 아래). **온라인에서만 시작**.
- 시작 트랜잭션:
  1. 문서 없음 → 생성: `{missionId, childId, attemptId, deviceId, questionId, state:"in_progress", leaseExpiresAt: now+10분, startedAt}` → 문제 제시(문제를 보여 준 시점에 그날 도전 기록 — 앱을 닫았다 열어 두 번째 기회 금지).
  2. `state == "succeeded"` 또는 `"failed"` → 거부: `오늘 도전은 끝났어요. 내일 다시 도전해요`.
  3. `state == "in_progress" && leaseExpiresAt > now && deviceId != 내 기기` → 거부: `다른 기기에서 푸는 중이에요 (남은 {n}분)`.
  4. `state == "in_progress" && leaseExpiresAt <= now` → 같은 문제·같은 `attemptId`로 이어받기(`deviceId` 교체, lease 연장).
- 답안 제출마다 `leaseExpiresAt = now + 10분`. 완료/성공/실패는 `attemptId` 멱등으로 **1회만** 확정(`sessions/{attemptId}`에서 보상 지급도 1회).
- 성공 보상: `dailyChallenge.bonusMinutes`/`bonusWon` — `capMode == within_daily_cap`이면 그날 남은 상한만큼, `separate_from_daily_cap`(기본)이면 전액.
- 실패도 그날 기회 소진(다음 날 재도전). 오프라인에서는 시작 불가(연습만).

**(b) 1분 사용 델타 원장 (`usageLedger/{dateKey}/deltas/{deviceId}_{seq}`)**

- 각 기기는 제한 대상 앱 사용 중 60초마다 `{deviceId, seq(단조 증가), childId, deltaSec: 60, windowStart, windowEnd, offline:false}`를 생성하고 같은 트랜잭션에서 §6.1 워터폴로 차감한다.
- `seq` 중복은 무시(멱등). `byChild`, `byDevice`, `byApp` 집계는 같은 트랜잭션에서 증가.
- 두 기기 동시 사용 → 각 기기가 따로 델타를 올리므로 **1분에 2분 차감**. 다른 기기의 `online && activeChildId == childId`를 실시간 구독해 C01에 `⚠ 다른 기기에서도 사용 중 · 2배 차감` 배너.
- 오프라인: 로컬 `pendingUsageDeltas`에 쌓고 연결 시 순차 적용. 적용 시 잔액이 부족하면 0으로 클램프하고 남은 델타는 `applied:false, reason:"insufficient"`로 기록 + 부모 P06에 `오프라인 초과 사용 {n}분` 표시(벌점 자동 부과는 없음 — 부모가 판단).
- 잠금 직후 1분 미만 차감은 다음 1분 델타로 합산(마지막 조각).

**(c) 시간 요청 1건 + 조건부 트랜잭션**

- 생성(자녀): `children/{childId}.activeRequestId == null && requestCountToday < 3`일 때만 트랜잭션으로 `timeRequests/{id}`(`status:"pending"`) 생성 + `activeRequestId = id` + `requestCountToday+1`.
- 승인(부모): 트랜잭션으로 `request.status == "pending"` 확인 → `approved`, `childWideBonusSec += minutes`, `ledger` `bonus_child`, `decidedBy/decidedAt`, `activeRequestId = null`. 이미 pending 아니면 `이미 처리된 요청이에요` (엄마·아빠 동시 승인 중복 지급 방지).
- 거절(부모): `pending → rejected`, `reason` 저장, `activeRequestId = null`. 아이 화면에 `부모님이 오늘은 안 된다고 했어요`.
- 취소(자녀): `pending → cancelled`, `activeRequestId = null`. 30분 지나면 `expired`.
- 승인 즉시 반영: 아이 기기 잔액 > 0 구독 → C05 `부모님이 {n}분을 더 줬어요!` → C01.

### 6.3 보상 계산·상한·스냅샷

- 채점 시 `result.ruleSnapshot`에 그 시점 `rewardTime`, `rewardAllowance`, `dailyChallenge`, `readAloudBonus`를 **통째로 복사**해 결과·원장과 함께 저장한다. 나중에 규칙이 바뀌어도 과거 지급 근거를 확인할 수 있다.
- 점수 → 보상: 다시 풀기 50%를 반영한 **최종 점수**로 `RewardCalculator` 계산 → `capPerAttemptMin` → `capPerDayMin`(그날 이미 적립한 `earnedSecToday` 기준으로 남은 상한)까지 잘라 지급. 잘리면 `result.capTrimmed = true`.
- 네 방식 ① 과정 비례 ② 최소 점수 ③ 구간별 ④ 혼합은 **선택한 방식만** 사용(나머지 방식 값 보존). 미입력이면 0분.
- 상한 도달(`earnedSecToday >= capPerDayMin`) → C01 CTA가 `연습 문제 풀기 (보상 없음)`으로 바뀌고, C03 상단에 `연습 문제 · 보상 없음` 배지. **상한에 닿기 전에** 도전 전 사실을 보여준다.
- 적립은 원장(`ledger`)에 `earn` / `challenge_bonus` / `read_aloud`로 남기고 `childWideBonusSec`를 증가. `attemptId` 멱등.
- 도전미션 보너스는 `capMode`에 따라 상한 포함/별도.
- 용돈은 `rewardAllowance` 룰로 같은 흐름, `allowanceBalanceWon`에 적립(`allowance_earn`).

### 6.4 사후 Audit(증빙) & 벌점

**촬영 시점(공용 기기 `childIds.size >= 2` — `audit.required = true`)**

1. **시작**: C00에서 프로필을 선택한 직후 전면 셀카 1장 → 그 프로필의 다음 풀이 세션 `audit.start`에 연결.
2. **도전미션 시작**: C01에서 도전미션을 시작할 때 한 장(같은 `sessionId`/`attemptId`).
3. **채점 직전**: C04에서 채점·보상 커미트 직전 한 장 → `audit.end`.

**저장·보안**

- 480px 전면 JPEG(~25KB), `families/{familyId}/audit/{sessionId}/{start|end}.jpg` **비공개** Storage. GCS 수명주기 `age: 7일 → Delete`.
- Public 저장소·로그·푸시 payload에 사진/URL/경로를 **절대 넣지 않는다**. 푸시는 `sessionId`와 프로필명만. 부모 앱은 인증 후 SDK로 내려받아 표시.
- 오프라인: 촬영 자체는 필수, 사진은 기기 암호화 큐(`pendingAuditPhotos`)에 보관하고 연결 시 업로드(`uploadState: queued → uploaded`).
- `audit.status` 흐름: `pending_upload` → `uploaded` (부모 미확인) → `reviewed_ok` | `revoked`.
- **촬영할 수 없으면 채점·보상 확정으로 넘어가지 못한다.** (카메라 권한/하드웨어 문제 시 재시도. 부모 우회는 2차 기능·기록 남김)

**부모 확인(P06)**

- 세션당 시작·종료 사진 2장 나란히 + `[프로필명 · 기기명(📱/📲) · 시각]`.
- `[이상 없음]` → `reviewed_ok`.
- `[보상 회수]` → `revoked` + 원장 `revoke`: 그 세션에서 지급한 시간·용돈을 회수. 잔액 부족 시 `revokeDebtSec/Won`로 남기고 다음 적립에서 먼저 차감(잔액 음수 불가).
- `[기본 시간 벌점]` → D02 시트: **고정 기본값 없음 — 건마다 부모가 정한다**. `실제 사용한 자녀` 선택(가족 중 누구나, 기본 = 프로필 자녀), 차감량(10분 단위, 0 = 벌점 없음), 사유 메모. 오늘 대상 자녀의 `baseRemainingSec`에서 먼저 차감하고 부족분은 `carryoverPenaltySec`에 더해 **다음 날 06:00 기본 지급분에서 이어서 차감**하고, 또 부족하면 재이월. 결과는 원장 `penalty`(+필요 시 `carryover` 메모)에 남긴다.
- 보상 회수만 하고 벌점은 안 주는 선택도 가능(벌점 0분).

### 6.5 오답 따라 읽기 랜덤 보너스

- 기본값: `readAloudBonus = { enabled: true, minMinutes: 1, maxMinutes: 3, dailyMaxCount: 3 }` — **기본 1~3분**, 부모 설정(P04)에서 범위·횟수·ON/OFF 변경.
- 위치: C04 틀린 문제 해설 카드의 `[🎤 소리 내어 따라 읽고 랜덤 보너스 받기]`.
- 흐름: `idle → listening(최대 15초) → checking → success | retry | fallback`.
- 매칭: 온디바이스 `SpeechRecognizer` 결과를 정규화(숫자·단위·조사 제거)해 해설의 **핵심 토큰**(마지막 풀이 단계·정답 숫자·단위)과 비교. 핵심 토큰의 70% 이상 + 정답 숫자 포함이면 성공.
- 성공: `min..max` 사이 균일 랜덤 정수분(`Random.nextInt(min, max+1)`)을 `childWideBonusSec`에 적립 + 원장 `read_aloud` + `readAloudCountToday+1` + 문항 `readAloudBonusMin` 기록(그 문항은 다시 못 받음).
- 실패: 재시도(문항당 최대 3회, 핵심 키워드 힌트 표시) → 3회 또는 마이크 불가 시 `fallback` `부모님께 확인을 부탁해요` → `[부모님께 보여주기]` → 부모 P02 확인 큐(`readAloudConfirmRequests`) → 부모가 확인하면 수동 지급.
- 상한: 문항당 1회, `dailyMaxCount`(기본 3회) 당일 소진 시 버튼 비활성. 일일 시간 상한(`capPerDayMin`)을 넘지 않는 범위에서 지급.
- 적립 풀: `childWideBonusSec`(자녀 통합). 보너스니까 **앱 제한 없음**.

### 6.6 어른 게이트(D00)·부모 PIN·오프라인 해제

- PIN은 **6자리 고정 숫자**. 설정·변경·입력 모두 숫자 6자리만. Keystore로 보호한 해시를 아이 기기에 저장(평문·메일·문자 저장 금지).
- 진입: C01 `[부모 모드]` / C05 `[부모님 잠금 해제]` / 부모 모드 첫 실행. 정식 빌드에서 **자녀 → 부모 전환은 항상 D00을 거친다**.
- 오프라인 해제: D00 성공 → 보너스 시간 입력 시트(`10분 단위`) → 로컬 원장(`bonus_child`, `offline:true`) 기록 → 해제 → 연결 시 서버에 합산 동기화. 해제 경로에서 Firebase·서버 호출 없음.
- 실패 지연: 5회 연속 실패 → 30초 지연, 이후 3회 실패마다 2배(최대 5분). `pinFailCount`, `pinLockedUntil`을 로컬에 저장해 앱 재시작에도 유지.
- PIN 재설정: 부모 계정 재로그인(온라인 예외) → 새 PIN 2회 입력 → 새 해시 저장. 기존 PIN은 즉시 무효.
- 부모 PIN이 아직 없는 자녀 기기(테스트 모드 외) → `PIN을 잊었어요?` 안내, 부모 계정 재로그인으로 재설정.

### 6.7 용돈 정산 (양쪽 동의)

1. 부모(P06 용돈 탭) 또는 자녀(C01 용돈 내역)가 `[정산 요청]` → `allowanceSettlements/{id}` `{amountWon: 현재 잔액, status:"parent_agreed", parentUid, parentAgreedAt}` 생성 (이 시점부터 잔액은 동결: 새 적립은 `pendingAmount`과 분리해 기록).
2. 반대쪽(자녀)에게 카드 표시: `부모님이 용돈 정산을 요청했어요 · {amountWon}원` `[동의]` `[나중에]` (자녀가 먼저 요청한 경우에는 P02에 표시).
3. 양쪽 동의 → 트랜잭션: `child.allowanceBalanceWon = 0`, `ledger` `allowance_settle`(-amountWon), `status:"completed"`, `completedAt`.
4. 24시간 응답 없음 → `expired`(잔액 그대로). 한쪽만으로는 절대 정산되지 않는다. 적립·정산 원장은 그대로 남는다.

### 6.8 잠금 엔진(소프트 잠금) — 화면 관련 규칙

- `LockEngine`/`LockPolicy` 인터페이스 분리 유지, 1차는 소프트 잠금(UsageStats + 오버레이 + 접근성) 하나.
- 잠금 조건: 모든 풀 0 → C05 오버레이(다른 앱 위에 표시) / 기본 시간 남음 + 앱별 최대 도달 → 그 앱만 잠금.
- 잠금 중 허용 앱(`allowedAppsLocked`)은 차감 없음. 허용 앱에서 다른 앱으로 넘어가면 워치독이 감지해 C05로 복귀(아래).
- 잠금 중 상시 알림 `풀고놀이 · 오늘 시간 끝 · 문제를 풀면 더 쓸 수 있어요`. 사용 중에는 `보호 중 · 남은 {n}분`.
- 권한 꺼짐 감지 → 자녀 C01 배너 + 부모 P02 카드 경고.
- Device Owner 하드 잠금은 2차(Sanghun 결정: MVP는 기기 관리자(Device Admin) 방식 — §5 P08).
- **문제 풀이 화면(C03/C04)은 미터링 제외** — 포그라운드가 C03·C04일 때는 차감·`SPEND` 없음, 0분이어도 C05가 다시 덮지 않는다(§6.1).
- **가변 `HeartbeatConfig`** — `intervalMinutes`(테스트 `5`/`15`분 ↔ 운영 기본 `120`/`180`분, 기본 `120`). 자녀 기기는 실제 적용 주기(`appliedIntervalMinutes`)·적용 시각(`appliedAt`)·가드 상태·기기 관리자/권한 상태를 다음 핑에 실어 보낸다. `확인 불가(UNVERIFIABLE_GAP)` 임계치 = `intervalMinutes × 2 + 15분`, 마지막 확인 시각 상시 표시, 자동 벌점 없음.
- **즉시 이벤트는 주기와 무관** — `ADMIN_DISABLED`(기기 관리자 해제 시도)·핵심 권한 해제(`PERM_REVOKED`)·서비스 재시작은 heartbeat 주기를 기다리지 않고 바로 기록한다.

**알림 수신과 화면 전환 (확정 — DESIGN.md §9.10)**

- **알림이 ‘뜬 것’ 자체로는 잠그지 않는다** — 비허용 앱 알림이 헤드업 팝업으로 떠도 무시하며, 의도치 않은 잠금·오탐을 만들지 않는다. 잠금 중에는 헤드업이 C05를 가리지 않게 조용히 숨긴다.
- **잠금 중(C05) 잠금이 풀려 실제 화면(포그라운드)이 허용 외 앱으로 전환된 경우에만** 워치독이 감지해 즉시 재잠금한다(알림 수신이든 다른 경로든 동일).
  - 3단 워치독: **0~300ms** 접근성 이벤트(`WINDOW_STATE_CHANGED`)·포커스 이탈(`onWindowFocusChanged(false)`/`onPause()`) 즉시 재호출 → **1~3초** `ForegroundService` 폴링(활성 1초·절전 3초) → **15초~1분** `AlarmManager` exact alarm(재부팅 후 복구는 2차).
- **사용 중 사용 시간이 만료된 앱의 알림** — 지나가는 알림(수신 자체)은 그대로 두고 방해·자동 잠금하지 않는다. 알림을 누르거나 자동으로 그 앱이 켜져 **실제 화면 전환이 일어난 경우에만** 몇 초 뒤 그 앱을 종료 체감으로 처리한다 — 일반 앱은 C05 잠금 화면으로 덮고 홈 복귀, Device Owner 하드 잠금(2차)은 `suspend` 가능.
- **알림 수신 자체는 차단·이상 이벤트로 올리지 않는다.** 실제 화면 전환이 일어난 경우에만 `GUARD_ESCAPED`로 남기고 `trigger`(`notification_click` / `auto_launch` / `other`)·`pkg`·`recoverMs`(이탈→복귀/종료 소요 ms)를 기록한다.
- **자동 처벌 금지** — 이상 감지는 부모 홈 `[이상 의심 N건]` 카드로만 올리고, 부모가 P06 기기 타임라인에서 확인한 뒤 결정한다(`[보상 회수]`·`[기본 시간 벌점]`).

**로그 이벤트 표** — 기기 로컬 암호화 큐(`append-only`, `prevHash→hash` 해시 체인, `deviceTs`+`serverTs` 병기)에 쌓아 연결 시 `families/{familyId}/lockLogs/{dateKey}/events/{eventId}`로 전송한다. 부모 P06 `기기 타임라인` 탭이 이 표를 그대로 표시한다.

| `type` | 부모 타임라인 표시 | 기록 시점·필드 |
|---|---|---|
| `LOCK_ON` | `잠금 시작` | 0분 도달·잠금 진입 (`ts`) |
| `LOCK_OFF` | `잠금 해제` | 부모 PIN 해제·승인 반영으로 잠금 해제 (`ts`, `reason`) |
| `BLOCKED_APP` | `허용 외 앱 차단 · {앱}` | 허용 외 앱 포그라운드 감지 (`pkg`) — 알림 수신 자체는 기록하지 않음 |
| `GUARD_ESCAPED` | `잠금 이탈 → 복귀 {recoverMs}ms · {앱}` | 실제 화면 전환 시만 (`pkg`, `trigger`: `notification_click` / `auto_launch` / `other`, `recoverMs`) |
| `SETTINGS_ATTEMPT` | `설정·앱 정보 진입 시도` | 앱 정보·기기 관리자·접근성 설정 화면 진입 (`detail`) |
| `PERM_REVOKED` | `권한 해제됨 · {권한}` | 알림·사용 정보·접근성·오버레이·배터리 권한 꺼짐 (`detail`) |
| `CLOCK_JUMP` | `기기 시각 변경 의심` | 기기 시각 vs 단조 시계 괴리 2분+ (`detail`) |
| `HEARTBEAT` | `기기 정상 · seq {n}` | 가변 `intervalMinutes` 주기(테스트 5/15분 ↔ 운영 기본 120/180분, 기본 120분)·`seq` 단조 증가. 적용 주기(`appliedIntervalMinutes`)·적용 시각(`appliedAt`)·가드/권한 상태를 함께 보고 (공백 판정 근거) |
| `ADMIN_DISABLED` | `기기 관리자 해제 시도 · 삭제 방지 해제` | 기기 관리자 비활성화 시도(경고 화면 표시 시점)에 즉시 기록(주기와 무관) (`ts`) |
| 확인 불가 구간 (`UNVERIFIABLE_GAP`) | `확인 불가 구간 (강제종료·삭제 의심)` | `seq` 누락·`HEARTBEAT` `intervalMinutes × 2 + 15분`+ 공백·`PERM_REVOKED` 직후 단절 — 숨기지 않고 표시 |

- **이상 의심 룰**(자동 처벌 금지 — 부모 홈 `[이상 의심 N건]` 카드): ① 5분 내 `BLOCKED_APP` 5회+ ② `GUARD_ESCAPED` `recoverMs` 3초+ 반복 ③ `CLOCK_JUMP` 2분+ ④ `HEARTBEAT` 공백 `intervalMinutes × 2 + 15분`+ (`확인 불가`와 동일 임계치) ⑤ `SETTINGS_ATTEMPT` 반복 ⑥ `ADMIN_DISABLED`.

### 6.9 문제 출제·문항 품질(화면에 보이는 부분)

- 한 도전(세션) 새 문항 출제, 최근·연속 같은 유형 회피. 문항 수는 부모 설정(기본 10문항, 최대 10).
- 보상 자격 없는 문항(연습 전용)은 세션에 들어가도 `연습 문제 · 보상 없음`.
- `source_type`(`template` / `external_licensed` / `ai_inspired`) + `rights_status`는 **부모 화면과 부모 미리보기에서만** 표시. 자녀 화면(C03/C04)에는 어떤 형태로도 표시하지 않는다.
- 아이가 `[채점이 이상해요]`를 누르면 `questionReports`에 기록하고 부모 P06 문항 칸에 표시. 오채점이 확인되면 부모가 점수·보상을 소급 정정(원장 `adjust`).

---

## 7. 구현 순서 · MVP 1차 / 2차 고도화

### 7.1 7단계 구현 순서 (`@뮤즈` 합의 순서)

| 단계 | 이름 | 포함 화면·기능 | 이 단계에서 끝나야 하는 것 |
|---|---|---|---|
| **1** | 데이터 모델·공통 기반 | S00, S01, D00, 테스트 모드 바(샘플 가족), 공통 토큰·컴포넌트·마스코트 4종 | 필드 구조(§2)·라우팅(§3.3)·샘플 데모 글루(§3.4)·디자인 토큰·상태 컴포넌트 |
| **2** | 부모 온보딩 | P01(PIN·가족 생성/합류·자녀 추가), P03(기기 등록·유형·연결 자녀·6자리 코드), P04 1차(기본 시간·보상 ①~④·상한) | 가족·자녀 N명·기기 N:M·정책 단일 원본·코드 발급 |
| **3** | 자녀 단말 온보딩 | C02(6자리 코드·권한 5단계·1분 잠금 테스트·레벨 진단) | 권한 체크리스트·실제 잠금 테스트 통과·`difficultyLevel` 저장 |
| **4** | 자녀 홈·문제 풀이 | C01, C03(한 화면 1문항·키패드·단위칸·TTS·오답 다시 풀기 50%·도전미션 선점) | 남은 시간 게이지·동시 사용 배너·1화면 1문항 흐름 |
| **5** | 보상 원장 | C04(증빙 촬영→결과 3카드·해설·따라 읽기 보너스), ①~④ 계산 스냅샷·상한·연습 모드·용돈 적립 | `attemptId` 멱등 적립·원장·따라 읽기 1~3분 랜덤 |
| **6** | 잠금·요청 | C05, D01, D00 오프라인 해제, 1분 델타 원장·2배 차감 배너, 시간 요청 1건 트랜잭션 | 0분 잠금·허용 앱·요청 승인/거절·오프라인 PIN 해제 |
| **7** | 부모 홈·사후 처리 | P02, P05, P06(Audit 2장 비교·회수·벌점·이월·용돈 정산), P07(보너스 3종), 부모 미리보기(§3.5), C06 | 확인 큐·Audit 사후 처리·3종 보너스·미리보기·업데이트 |
| **8** | v1.3 후속 묶음(다음 구현 1순위) | P0 뒤로가기 모드 격리(§3.6) · P02 부모 홈 개편(서클 스와이프·3박스·1-hop·`childId` 스코프) · P08 공통 설정(`아이 추가`·삭제 방지 기기 관리자·`HeartbeatConfig`) · 문제 풀이 중 차감 중단 · 잔여 시간 이월 → 그다음 W01·W02 홈 위젯 2종(초안) | 모드 백스택 격리·공통 설정 분리·기기 관리자 삭제 방지·가변 heartbeat·위젯 2종 |

### 7.2 MVP 1차 (이 문서의 전 화면이 1차 범위)

- S00~S01, P01~P08, C00~C06, D00~D03, W01~W02 전부.
- 포함: 다자녀·복수 부모 단일 정책·기기 N:M·`deviceType`·보너스 3종·1분 델타·도전미션 선점·시간 요청 1건·사후 Audit 2시점 촬영/비공개 Storage 7일 TTL/회수·벌점·이월·따라 읽기 1~3분·용돈 정산 양쪽 동의·**무페어링 테스트 모드(§3.4)**·**부모 미리보기(§3.5)**·**뒤로가기 모드 격리(§3.6)**·**부모 홈 개편·공통 설정 P08(§5 P02/P08)**·**기기 관리자 삭제 방지**·**가변 `HeartbeatConfig`**·**문제 풀이 중 차감 전면 중단(§6.1)**·**잔여 시간 이월(`CarryoverConfig`, §6.1)**·**홈 위젯 2종 초안(§5 W01·W02)**.
- 제약: 보안 규칙(Firestore/Storage)도 같은 배포에 맞춤. Public 저장소에 실데이터·사진·키 금지.

### 7.3 2차 고도화 (1차 흐름을 바꾸지 않는 추가 요소)

- **온디바이스 얼굴 매칭 임베딩**(1차은 사후 Audit 사진 비교 → 2차은 자동 플래그·닮은 자매 튜닝은 실기기 검증 후)
- **AI 문장제 서버 출제**(오답 많은 유형 자동 출제, API 키는 서버/부모 기기 경유 — Spark 제약 확인)
- **쿠폰(자유모드)** — 잠금 대체가 아닌 보조
- QR 페어링, 시간대(취침·식사·학원) 잠금, 분할/포플팅 창 감지, 재부팅 자동 복구, Device Owner 하드 잠금(공기계 검증 후), 접근성 재설정 가이드, 주간 리포트 PDF·공유, 부모 요약 알림, 칭찬 한 줄 메시지, 아바타 상점·칭호, 다국어
- 부모 미리보기에서 “실제 보상/차감 적용” 옵션(사용자가 나중에 고를 경우)

---

## 8. `@뮤즈` 핸드오프 체크리스트

> 뮰즈 요구 4가지 — 이 문서에서 어느 절을 보면 되는지

- [ ] **① 화면 목록·이동 흐름** — §3.1 인벤토리, §3.2 흐름도(부모 모드 / 자녀 홈 / 공용 태블릿 프로필 선택 / 잠금 / 문제 풀이 / 채점·해설 따라 읽기 / 리포트), §3.3 자동 라우팅, §3.4 테스트 모드, §3.5 부모 미리보기, §3.6 뒤로 가기
- [ ] **② 화면별 구성 요소 + 실제 한국어 문구** — §5의 각 화면 `구성 요소·카피` 표와 와이어프레임 (대괄호 `[ ]`가 그대로 노출 카피)
- [ ] **③ 빈 상태·오류·오프라인·권한 없음** — §4 공통 상태 + 각 화면 `상태 매트릭스` + §4.2 오프라인 동작 표
- [ ] **④ 자녀 프로필 구분 · 기기 유형 표시** — §1.4 (프로필 색 6종·아바타 원형 배지·`● 이름` 칩·화면 강조색 / `📱 폰`·`📲 태블릿`·`개인`·`공용(N명)` 칩)
- [ ] **⑤ 화면별 필요 데이터** — 각 화면 머리의 `필요 데이터` 표 + §2 필드명 기준표 + §9 의존성 매트릭스
- [ ] **⑥ 확정 규칙 반영** — 같은 앱 부모 모드(§0.2-1), 보너스 시간 앱 제한 없음(P04/P05/P07/C01 + §6.1), 따라 읽기 기본 1~3분(§6.5), 다자녀 독립·복수 부모 단일 정책(§2.2), 기기 N:M·`deviceType`(§2.3), 보너스 3종 좁은 범위 우선(§6.1), 동시성 3종(§6.2), 사후 Audit·벌점 이월(§6.4)
- [ ] **⑦ 무페어링 테스트 모드(정식 빌드 포함)** — S01 직후 페어링 없이 샘플 가족·자녀 2명·개인 폰·공용 태블릿으로 진입, 한 기기에서 부모↔자녀 전환. `DEMO_FREE_SWITCH`는 **부모 인증(`D00`) 뒤 공통 설정(P08)에서만** 켜고 끄며, 켜져 있으면 전 화면에 `테스트 모드 켜짐` 표시. 자녀→부모는 `D00`을 거친다. P03·C02 정식 페어링 화면은 그대로 구현(§3.4)
- [ ] **⑧ 부모 미리보기(정식 빌드 포함)** — P02 상단 박스 `[아이 화면 보기]` → C01, 상단 고정 바 `미리보기 중 (이름 ▾) · [부모 모드로 돌아가기]`, 자녀 빠른 전환, 테스트 풀이·`source_type`·`[문제 신고/검토]` 노출, 증빙·도전 선점·적립·차감·요청 모두 차단. 자녀→부모는 항상 D00(§3.5)
- [ ] **⑨ `source_type` 부모 전용** — 자녀 실제 화면 어떤 경로도 비노출 (미리보기만 예외)
- [ ] **⑩ Public 저장소 안전** — 실제 이름·전화·주소·이메일·생년월일·학교명·지난 사진·키·토큰 금지. 예시는 `민서`/`서연` 가상 인물. `.github/workflows/**` 변경 금지
- [ ] **⑪ 뒤로가기 모드 격리 (§3.6)** — 역할 전환은 명시적 버튼으로만(자녀→부모는 항상 `D00`), C01 Back → 앱 종료/런처(공용은 C00), S01·P02로 점프 금지, 모드 진입 시 이전 역할 화면 백스택 제거
- [ ] **⑫ 부모 홈 개편 + P08 공통 설정 (§5 P02·P08)** — 우측 상단 `⚙️` 공통 설정 별도 페이지(`아이 추가`는 여기서만), 원형 무한 가로 스와이프·인디케이터 점(실제 자녀 수)·선택 자녀 유지, 3박스(상단 정보·잔여·heartbeat / 중단 오늘 이력 / 하단 보상 설정), `childId` 스코프 불변, 1-hop(상세 페이지 안 다른 페이지로 가는 버튼·자녀 선택기 금지), 큰 버튼 컴팩트화
- [ ] **⑬ 앱 삭제 방지(기기 관리자) (§5 P08)** — Device Admin 방식(MVP), P08에 활성화·상태, 해제 시도 시 경고 화면 + `ADMIN_DISABLED` 즉시 로그, OS 한계 명시(완전 해제 시 삭제 가능). Device Owner는 MVP 제외
- [ ] **⑭ 가변 `HeartbeatConfig` (§2.3·§5 P02/P08·§6.8)** — `intervalMinutes` 테스트 `5`/`15`분 ↔ 운영 `120`/`180`분, 자녀 기기 실제 적용 주기·시각 보고, `확인 불가` = `intervalMinutes × 2 + 15분` 자동 계산 + 마지막 확인 시각 상시, 자동 벌점 없음, `ADMIN_DISABLED`·핵심 권한 해제·서비스 재시작은 주기 무관 즉시
- [ ] **⑮ 문제 풀이 중 시간 차감 전면 중단 (§6.1·§5 C03/C05)** — 잔여>0 자발적 풀이든 0분 잠금 상태 풀이든 C03·C04 체류 중 차감 완전 정지, 무입력 idle 타임아웃 없음(무한 허용), 보너스는 완료 시 적립, 다른 앱 사용 시 재개, 0분 상태에서도 풀이 중 C05가 다시 덮지 않음
- [ ] **⑯ 잔여 시간 이월 (`CarryoverConfig`, 자녀별) (§6.1·§5 P04/C01)** — 2-버킷 모델(`carriedMinutes` 이월 잔액 유지 + `todayRemaining` 오늘 여유분 매일 리셋), 기본 비율 50%·상한 없음, **사용은 `todayRemaining` 먼저 → 0이 된 뒤에만 `carriedMinutes` 차감**, 조건 달성 날 `carriedMinutes += todayRemaining × 비율`, 조건 못 채운 날 `carriedMinutes` 유지 + `todayRemaining`만 0, 그날 `1회(세션) 완료`(부모가 정한 문항 수를 끝까지 풀어 제출) + 선택 점수 조건(`max(sessionScore) >= minScorePercent`), C01에 `내일로 +N분 이월 예정` 안내(N = todayRemaining × 비율). 1-버킷 역전 버그(230×50%=115<200) 수정 — `@뮤즈` 발견·Sanghun 확인 카드
- [ ] **⑰ 홈 위젯 2종 초안 (다음 묶음 구현 예정, §5 W01·W02)** — W01 아이용(새싹 곰돌이 표정·남은 시간·얇은 게이지·`오늘 3/5`·`[문제 풀기]` 1버튼, 0분 상태 없음, 공용 태블릿은 시간 숨김 + C00) · W02 부모용(`4×2` 한 줄씩·`2×2` 1인 전용, heartbeat 확인 불가 시 `확인 불가 · 마지막 확인 HH:MM` 우선, 위젯 안 승인·지급 금지)

---

## 9. 화면별 데이터 의존성 한눈에 보기

| 화면 | 읽기(주요 필드) | 쓰기/변경 |
|---|---|---|
| S00 | `local.*`, `families/{id}` 존재, `child.baseRemainingSec/childWideBonusSec`, `device.deviceType/childIds/childDeviceBonusSec/bonusRemainingSec/bonusAutoDrawForPersonal` | 없음(라우팅만) |
| S01 | `DEMO_FREE_SWITCH`(설정에서 토글된 상태), `PAIRING_REQUIRED`, `local.parentPinHash` | 없음(테스트 모드 진입 시 데모 가족 로컬 시드) |
| P01 | `families/{id}`, `family.joinCode`, `parents/{uid}`, `children/{id}` | `parents/{uid}`, `children/{id}` 생성·수정, `local.parentPinHash` |
| P02 | `children/*` 요약·보상 설정(`rewardTime`·`carryoverConfig`·`carriedMinutes`), `devices/*`(heartbeat·uninstallProtection), `sessions` 오늘 집계, `sessions(audit unread)`, `timeRequests(pending)`, `child.carryoverPenaltySec`, `lockLogs` 이상 의심 집계, `local.lastSelectedChildId` | `timeRequests` 승인/거절(트랜잭션), `childWideBonusSec`·`ledger`, `local.lastSelectedChildId` |
| P03 | `devices/*`, `children/*`, `device.pairing` | `devices/{id}` 생성·수정, `pairing` 발급/재발급, `state=revoked` |
| P04 | `children/{id}` 정책 전부(포함 `carryoverConfig`·`carriedMinutes`), `policyHistory`, `family.policyVersion` | `children/{id}` 정책 필드, `policyHistory/{id}`, `policyVersion+1` |
| P05 | `device.installedApps`, `allowedAppsLocked`, `allowedApps`, `restrictedApps`, `perAppMaxMinutes`, `installedAppsSyncedAt` | `device.allowed*`, `restrictedApps`, `perAppMaxMinutes` |
| P06 | `sessions` + `session.result/questions/audit`, Storage 증빙 2장, `ledger`, `child.*`, `allowanceSettlements`, `lockLogs/{dateKey}/events` | `audit.status/reviewedBy`, `ledger` revoke/penalty, `child.childWideBonusSec/allowanceBalanceWon/carryoverPenaltySec`, `allowanceSettlements`, `child.difficultyLevel` |
| P07 | `children/{id}` 잔액, `devices/*`(`childDeviceBonusSec`, `bonusRemainingSec`, `bonusAutoDrawForPersonal`) | `childWideBonusSec` 또는 `childDeviceBonusSec[childId]` 또는 `bonusRemainingSec` + `ledger` bonus_* + `bonusAutoDrawForPersonal` |
| P08 | Auth `currentUser`, `parents/{uid}`, `local.syncedIds/lastSyncAt`, `devices/*`(pairing·heartbeat·uninstallProtection), `DEMO_FREE_SWITCH`, `children/*` | `children/{childId}` 생성(`아이 추가`), `device.uninstallProtection`, `device.heartbeat.intervalMinutes`, `DEMO_FREE_SWITCH`·`local.demo`, 계정/동기화 설정 |
| C00 | `device.childIds/name/deviceType`, `children/*` 요약, `CAMERA` 권한 | `device.activeChildId`, `session.audit.start`(로컬/업로드) |
| C01 | `child.*` 잔액·상한·도전·요청·스트릭·용돈·이월(`carryoverConfig`/`carriedMinutes`/`carryoverEligibleToday`/`completedSessionsToday`/`bestSessionScoreToday`), 기기 잔액, `device.permissions`, 다른 기기 활성 | 없음(진입 시 C05 라우팅), D01 요청 생성, 도전 선점 |
| C02 | `device.pairing`, `device.permissions`, 진단 문항 | `device.pairing.state=paired`, `pairedDeviceInfo`, `permissions.*`, `installedApps`, `allowedAppsLocked` 기본, `child.difficultyLevel/levelDiagnosedAt` |
| C03 | `session.questions[]`, `quizMode`, `challenges/{dateKey}`, `child.readingSpeechRate`, `local.sessionDraft` | `challenges/{dateKey}` 선점/lease, `session.questions[].userAnswer/correct/retried`, `local.sessionDraft` |
| C04 | `session.result` + `ruleSnapshot`, `questions[].solutionSteps`, `readAloudBonus`, `readAloudCountToday`, `child.*` | `session.audit.end` 업로드, `audit.status`, `ledger` earn/challenge/read_aloud, `child.childWideBonusSec/earnedSecToday/earnedWonToday/allowanceBalanceWon/streakDays/exp/level/badges/readAloudCountToday`, `questionReports` |
| C05 | 0분 판정 풀, `allowedAppsLocked`, `activeRequestId`, `requestCountToday`, `earnedSecToday`, `local.parentPinHash`, `local.pendingLockEvents` | `timeRequests` 생성/취소, `ledger` 오프라인 bonus_child, `pinFailCount/pinLockedUntil`, `lockLogs` 이벤트 기록 |
| C06 | GitHub releases/latest, `BuildConfig` | 없음(다운로드·설치) |
| D00 | `local.parentPinHash`, `pinFailCount/pinLockedUntil` | 성공 시 세션 전환, 실패 카운트 |
| D01 | `requestCountToday`, `activeRequestId` | `timeRequests/{id}` pending, `child.activeRequestId`, `requestCountToday+1` |
| D02 | `session.result`, `child.baseRemainingSec`, `carryoverPenaltySec` | `ledger` penalty, `child.baseRemainingSec`/`carryoverPenaltySec`(대상 자녀) |
| D03 | `allowanceBalanceWon`, `allowanceSettlements` | `allowanceSettlements` 상태, `allowanceBalanceWon=0`, `ledger` allowance_settle |
| W01 | `child.baseRemainingSec/childWideBonusSec/carriedMinutes`, 기기 잔액, `device.childIds`(공용 여부) | 없음(탭 → C03 / 공용은 C00) |
| W02 | `children/*` 요약, `devices/*` heartbeat·잔액, `local.lastSelectedChildId` | 탭 시 `local.lastSelectedChildId` 갱신 → P02 그 아이 카드(부모 인증) |

---

## 10. 변경 이력

| 날짜 | 버전 | 내용 |
|---|---|---|
| 2026-12-23 | v1.0 | 최초 작성 — 확정 규칙(같은 앱 부모 모드, 보너스 시간 앱 제한 없음, 따라 읽기 기본 1~3분, 다자녀·복수 부모 공유 정책, 기기 N:M·`deviceType`, 보너스 3종, 동시성 3종, 사후 Audit·벌점 이월, 임시 무페어링 테스트 모드, 부모 미리보기)과 전 화면(S00~C06, P01~P07, D00~D03)·와이어프레임·상태 매트릭스·필요 데이터·구현 순서를 담았다. |
| 2026-12-23 | v1.1 | `@뮤즈` 대조 반영 — 테스트 모드를 정식 빌드 포함·설정(부모 인증 `D00` 뒤)에서만 토글·켜짐 동안 `테스트 모드 켜짐` 표시로 정정(§0.2-12·§3.1·§3.4·S01·P01·P02·P03·C02·§8·§9). C01 게이지 예시 합산을 65분으로 정정(기본 25 + 보너스 10 + 기기 공용 30, C00·P02도 합산에 맞춤). |
| 2026-12-23 | v1.2 | `DESIGN.md §9.10` 기준 반영 — 알림 수신 자체로는 잠그지 않고, 잠금 풀림 후 실제 화면(포그라운드)이 허용 외 앱으로 전환된 경우에만 워치독(0~300ms → 1~3초 → 15초~1분)이 즉시 재잠금. 사용 시간이 만료된 앱의 지나가는 알림은 그대로 두고, 알림 클릭·자동 실행으로 실제 전환 시에만 몇 초 뒤 종료 체감(일반 앱: C05로 덮고 홈 복귀 / 하드 잠금: `suspend`). 실제 전환만 `GUARD_ESCAPED`(`trigger`·`pkg`·`recoverMs`)로 기록하고 알림 수신 자체는 차단·이상 이벤트로 올리지 않으며, 자동 처벌 금지 — 부모 홈 `[이상 의심 N건]` 카드 → P06 타임라인 확인 후 부모 결정. §0.2-15·§2.4 `lockLogs`·§2.6·§3.1·§4.3·§6.8 로그 이벤트 표·C05·P02·P06 기기 타임라인·§9 반영. |
| 2026-12-23 | v1.3 | Sanghun 확정 묶음 반영 — ① **P0 뒤로가기 모드 격리**(역할 전환은 명시적 버튼·자녀→부모는 항상 D00, C01 Back → 앱 종료/런처, 백스택 절단) ② **P02 부모 홈 전면 개편**(⚙️ 공통 설정 P08 분리, 자녀 1명=카드 1장 원형 무한 스와이프·인디케이터 점·선택 유지, 3개 컴팩트 박스[아이 정보·잔여 시간·heartbeat / 오늘 문제풀이 이력 / 보상 설정 현황], `childId` 스코프 불변, 1-hop·큰 버튼 축소, `아이 추가`는 공통 설정에만) ③ **앱 삭제 방지 — 기기 관리자(Device Admin)** 방식(P08 활성화·상태, 해제 시도 경고 화면 + `ADMIN_DISABLED` 즉시 로그, OS 한계 명시, Device Owner는 MVP 제외) ④ **가변 `HeartbeatConfig`**(`intervalMinutes` 테스트 5/15분 ↔ 운영 120/180분, 실제 적용 주기·적용 시각 보고, `확인 불가` = `intervalMinutes × 2 + 15분` 자동 계산·마지막 확인 시각 상시·자동 벌점 없음, 이상 이벤트 즉시 로그는 주기 무관) ⑤ **홈 위젯 2종 초안 W01·W02**(아이용: 곰돌이 표정·남은 시간·얇은 게이지·`오늘 3/5`·`[문제 풀기]` 1버튼, 0분 상태 없음, 공용 태블릿은 시간 숨김→C00, 잠금 화면 이름·이력 숨김 / 부모용: `4×2` 자녀별 한 줄 요약·`확인 대기 N건` 칩, `2×2` 1인 전용, heartbeat 끊김 시 `확인 불가 · 마지막 확인 HH:MM` 우선, 위젯 안 승인·지급 금지) ⑥ **문제 풀이 중 시간 차감 전면 중단**(C03·C04 체류 중 잔여>0 자발적 풀이든 0분 잠금 풀이든 차감 완전 정지·무입력 idle 타임아웃 없음·무한 허용, 완료 시 보너스는 잔여에 적립, 다른 앱 사용 시 재개) ⑦ **잔여 시간 익일 이월 `CarryoverConfig`**(자녀별, **2-버킷 모델** — `carriedMinutes` 이월 잔액은 재감쇠 없이 유지, `todayRemaining` 오늘 여유분=오늘 기본+보너스−오늘 사용은 매일 리셋, **사용은 todayRemaining 먼저 → 0이 된 뒤에만 carriedMinutes 차감**, 기본 비율 50%·상한 없음, 조건 달성 날 `carriedMinutes += todayRemaining × 비율`(예: 기존 200 + 30×50%=15 → 215), 조건 못 채운 날 carriedMinutes 유지 + todayRemaining만 0, 그날 `1회(세션) 완료`(부모가 정한 문항 수를 끝까지 풀어 제출) + 선택 `scoreCondition`(`max(sessionScore) >= minScorePercent`) 충족 시에만, C01 `내일로 +N분 이월 예정` 안내 — 1-버킷 역전 버그(230×50%=115<200)를 `@뮤즈`가 발견해 Sanghun 확인 카드를 띄웠고 이 2-버킷 공식이 권장 수정안). §0.2-16~22·§2.2/2.3/2.4/2.6·§3.1/3.2/3.4/3.5/3.6·§5 P02·P04·P08·C01·C02·C03·C05·W01·W02·§6.1·§6.8·§7·§8·§9 반영. |
