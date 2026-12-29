# 다풀고 초2 2학기 수학 — 심화·도전 레슨 12편 (l4 · l5) + AI 음성(`ko-kr-storyteller-9`)

작성: 피클 서브에이전트 · 2026-12-30 (KST)
`study-reward-app` 저장소에는 **push하지 않았습니다** (로컬 자산·매니페스트까지만 완료, 앱 반영은 뮤즈 인계).

## 1) 레슨 12편 (HTML)

| lessonId | 파일 | 제목 |
|---|---|---|
| g2s2_u1_l4 | `dapulgo-g2s2-u1-l4-countdown-make.html` | 네 자리 수 — 4편: 심화 — 거꾸로 뛰어 세기와 수 만들기 |
| g2s2_u1_l5 | `dapulgo-g2s2-u1-l5-place-puzzle.html` | 네 자리 수 — 5편: 도전 — 자릿값 퍼즐과 수 카드 추론 |
| g2s2_u2_l4 | `dapulgo-g2s2-u2-l4-blank-mul.html` | 곱셈구구 — 4편: 심화 — 빈칸 곱셈과 2단계 문장제 |
| g2s2_u2_l5 | `dapulgo-g2s2-u2-l5-mul-puzzle.html` | 곱셈구구 — 5편: 도전 — 조건 퍼즐과 거꾸로 생각하기 |
| g2s2_u3_l4 | `dapulgo-g2s2-u3-l4-overlap.html` | 길이 재기 — 4편: 심화 — 겹친 길이와 두 단계 길이 계산 |
| g2s2_u3_l5 | `dapulgo-g2s2-u3-l5-estimate-condition.html` | 길이 재기 — 5편: 도전 — 어림 추론과 조건에 맞는 길이 |
| g2s2_u4_l4 | `dapulgo-g2s2-u4-l4-cross-hour.html` | 시각과 시간 — 4편: 심화 — 경계를 넘는 시간과 거꾸로 시작 시각 |
| g2s2_u4_l5 | `dapulgo-g2s2-u4-l5-schedule-calendar.html` | 시각과 시간 — 5편: 도전 — 일정 비교와 달력 날짜 계산 |
| g2s2_u5_l4 | `dapulgo-g2s2-u5-l4-missing-cell.html` | 표와 그래프 — 4편: 심화 — 빠진 칸 역추론과 그래프 변환 |
| g2s2_u5_l5 | `dapulgo-g2s2-u5-l5-wrong-graph.html` | 표와 그래프 — 5편: 도전 — 잘못 그린 그래프와 새 분류 기준 |
| g2s2_u6_l4 | `dapulgo-g2s2-u6-l4-mixed-rule.html` | 규칙 찾기 — 4편: 심화 — 두 규칙이 섞인 수열과 도형 주기 |
| g2s2_u6_l5 | `dapulgo-g2s2-u6-l5-cross-diagonal.html` | 규칙 찾기 — 5편: 도전 — 숨은 대각선·십자 규칙과 규칙 만들기 |

- 기존 18편과 같은 6단계 구성(①개념 애니메이션 ②안내 데모 ③인터랙티브 게임 ④중간 확인 퀴즈 ⑤함정 피하기 카드 3장 ⑥마무리 도전 3문제 + 완료 카드).
- 브리지 규격: `window.DapulgoBridge.speak(text)` · `stopSpeak()` · `onLessonComplete('g2s2_u…')` (Step 6 완료 시 정확히 1회, 인자 1개), 브리지 없으면 `speechSynthesis`(`ko-KR`) 폴백.
- 퀴즈 4문항(`s4` 1 + `s6` 3) × 12편 = 48문항. 보상 카드 문구는 기존과 같은 중립(`보상은 설정에 따라 지급돼요`).
- 헤더에 새싹 곰돌이 SVG 마스코트 추가(귀여운 원형 파스텔 톤 유지).
- 3단계 게임 유형: `choice`(10편), `keypad`(u1_l4·u1_l5 — 카드/숫자키로 조건 맞는 수 만들기), `match`(u2_l4 — 곱셈식↔답 짝 찾기).
- `index-hard-12.json` — 추가 12편 단독 메타(기존 `index.json` 과 같은 스키마, sha256 앞 16자리 포함).
- `index-merged-30.suggested.json` — 기존 18편 + 12편 병합 카탈로그 **제안본**(저장소 미반영).

### 검증 (오류 0건 — `verify_hard_12.py`)
```
{"syntax": 12, "bridge": 12, "quiz": 48, "regex": 12, "reward": 12, "index": 1}
errors: 0 → ALL PASS
```
1. 12편 JS 문법: quickjs `new Function` 컴파일 + headless Chromium 로드(pageerror 0).
2. 브리지 계약: Chromium 에서 12편 전부 6단계 완주 클릭 테스트 —
   `speak` 호출, `stopSpeak` 호출, `onLessonComplete` 가 정확한 lessonId 로 **1회**(인자 1개) 호출,
   완료 화면 `퀴즈 4/4 정답` · `보상은 설정에 따라 지급돼요`, 브리지 없는 페이지에서 `speechSynthesis` `ko-KR` 폴백 확인.
   (오답 클릭 시 `fb show bad`·진행 차단·완료 미호출도 별도 확인)
3. 48문항 정답 독립 재검산: Python 이 따로 계산한 정답 문자열과 `opts[a]` 대조, 보기 중복·범위·해설 필드 확인.
4. 두 자리 수 × 한 자리 수 곱셈: 정규식(`\d{2,}\s*[×xX]\s*\d` 등) + `N 곱하기 M` 전수 스캔 **0건**.
5. 보상 문구 중립(금지어 `코인·포인트·적립` 등 0건), index 스키마(해시 앞 16자리·bytes) 일치, 중복 id 0건.

## 2) AI 음성 (`ko-kr-storyteller-9`, 차분한 여성)

- 12편 `speak` 대사 전수 추출: 등장 357회 → 고유 278개(레슨 대사 273 + 완료문 동적 5변형).
  - 기존 18편 manifest 와 같은 키 7개(완료문 5변형 + 공용 문장 2개)는 기존 MP3 재사용.
  - **신규 271개 MP3 생성 완료** (`mp3/<key>.mp3`, `speech --voice ko-kr-storyteller-9`), 실패 0.
  - 키 규칙: `sha1(trim + 공백 1칸 정규화)[:12]` — 앱 `LessonVoiceKey` 와 동일(전 841개 항목 키-문장 일치 재검산 0건 불일치).
  - 278개 총 재생길이 1,638.1초(약 27.3분), 최단 2.07초·최장 12.62초, 13,299,592 B(신규 업로드 271개 12,955,796 B = 12.36 MB).
- `manifest-hard-12.json` — 추가 12편 단독 manifest(278 entries, 12 lessons).
- `manifest-merged-30.json` — 기존 18편(570 entries, 그대로 보존) + 신규 271 entries = **841 entries · 30 lessons · 35,363,660 B**.

### Firebase Storage 업로드 (실제 수행 · 검증 완료)
- 버킷 `dalto-bridge.firebasestorage.app`, 경로 `dapulgo/lessons/tts/ko-kr-storyteller-9/`.
- 사전 점검(`preflight-report.json`): 공개 manifest 가 로컬 기존 18편 manifest 와 **바이트까지 동일**(sha256 `aca3d5b0fe9bcc8b…`, 255,022 B) · 버킷 571개 객체(기존 MP3 570 + manifest) · **새 키 271개 충돌 0**.
- 업로드한 것:
  1. 신규 MP3 271개 (`<key>.mp3`) — 추가 전용, 실패 0 (`upload-progress-hard-12.json`).
  2. `manifest-18-backup-20261230.json` — 기존 18편 manifest 원본 백업(새 객체, 255,022 B).
  3. `manifest-hard-12-addon-20261230.json` — 12편 단독 manifest 참고본(새 객체, 129,641 B).
  4. `manifest.json` — **병합(30편) 초집합**으로 교체(380,641 B, sha256 `f8fa3153f5cc8a9a…`). 기존 570개 항목·18편 lesson 목록은 원본과 완전히 동일함을 코드로 검증 후 게시.
- 공개(토큰 없는) URL 검증(`publish-report-hard-12.json`):
  - manifest GET 200 · 로컬 병합본과 바이트 동일 · 30 lessons / 841 entries.
  - 신규 MP3 **271/271** GET 200 · bytes·sha256 일치.
  - 기존 키 표본 12/12 GET 200 · bytes·sha256 일치(18편 음성 영향 없음).
- 공개 manifest 주소(변경 없음): `https://firebasestorage.googleapis.com/v0/b/dalto-bridge.firebasestorage.app/o/dapulgo%2Flessons%2Ftts%2Fko-kr-storyteller-9%2Fmanifest.json?alt=media`

## 3) 남은 인계 (뮤즈 / 앱 반영)

1. `study-reward-app/app/src/main/assets/lessons/` 에 12개 HTML 추가 + `index.json` 을 `index-merged-30.suggested.json` 으로 갱신(기존 18편 항목 동일).
2. 앱 `LessonCatalog.kt` 는 현재 **단원당 3편 고정**(`PARTS_PER_UNIT = 3`, `withIndexJson` 은 기존 id 의 제목·파일만 덮어쓰고 새 id 를 추가하지 못함) → l4·l5 12편을 카탈로그에 노출하려면 코드 확장(예: `PARTS_PER_UNIT = 5` 또는 index.json 의 lessons 목록으로 추가) 후 빌드·배포 필요.
3. `LessonVoice` 는 같은 manifest 경로를 24시간 캐시로 읽으므로, 앱 재배포·캐시 갱신 뒤에는 12편 새 음성이 자동 재생되고 기존 18편도 그대로 동작합니다. (변경한 HTML·manifest 반영 외 앱 코드 수정은 불필요)

## 4) 파일 목록
- HTML 12편 · `index-hard-12.json` · `index-merged-30.suggested.json`
- 생성·검증 스크립트: `build_hard_12.py`, `template_hard_12.py`, `lessons_data.py`, `lessons_data2.py`, `verify_hard_12.py`, `extract_tts_hard_12.py`, `gen_tts_hard_12.py`, `upload_hard_12.py`, `build_manifest_hard_12.py`, `publish_manifest_hard_12.py`
- 음성: `mp3/` (278개), `jobs-hard-12.json`, `durations-hard-12.json`, `manifest-hard-12.json`, `manifest-merged-30.json`, `backup-manifest-live-20261230.json`
- 증적: `preflight-report.json`, `upload-progress-hard-12.json`, `publish-report-hard-12.json`, `shot-u1l4-s1.png`, `shot-u1l4-s2.png`, `shot-u1l4-s3.png`, `shot-u6l5-s1.png`
