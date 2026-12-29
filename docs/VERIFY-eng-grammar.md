# 초2 영어 맞춤 문법 Unit 2 (8편) + 연계 문제팩 240문항 — 제작·독립 검산 결과

작성: 2026-12-30 · 요청: 상훈 님 (4편→6편→8편, 120→180→240문항 확장 반영)
기준 샘플: `work/lessons-eng-sample/dapulgo-eng-g2-u1-l1-everyday.html` (스타일·브리지 계약 그대로)

## 산출물

### 1) 학습하기 8편 — `work/lessons-eng-grammar/`
| 편 | id | 파일 | bytes | sha256(앞16) |
|---|---|---|---|---|
| 1 | `eng_g2_u2_l1` | `dapulgo-eng-g2-u2-l1-pronouns.html` | 51,497 | `b9c433cb2bdd19cb` |
| 2 | `eng_g2_u2_l2` | `dapulgo-eng-g2-u2-l2-he-his-him.html` | 52,483 | `4aad10acf55fd57a` |
| 3 | `eng_g2_u2_l3` | `dapulgo-eng-g2-u2-l3-singular-plural.html` | 51,297 | `e45859e62d4f81b8` |
| 4 | `eng_g2_u2_l4` | `dapulgo-eng-g2-u2-l4-do-does.html` | 51,747 | `d2cad4e19060e265` |
| 5 | `eng_g2_u2_l5` | `dapulgo-eng-g2-u2-l5-prepositions.html` | 51,586 | `115fc4fb721cc02a` |
| 6 | `eng_g2_u2_l6` | `dapulgo-eng-g2-u2-l6-ing-and-can.html` | 51,600 | `fc64b1c3a9b61988` |
| 7 | `eng_g2_u2_l7` | `dapulgo-eng-g2-u2-l7-past-tense.html` | 51,151 | `a32b1524e949f6ef` |
| 8 | `eng_g2_u2_l8` | `dapulgo-eng-g2-u2-l8-there-and-compare.html` | 51,839 | `09f5f3aaeb57c429` |

- `work/lessons-eng-grammar/index-eng-grammar.json` — `subject: "english"`, 편별 `id`·`order`·`ready`·`file`·`bytes`·`sha256`(앞 16자리)·`bridge` 계약·`quizTotal: 4`·`rewardWording: neutral`.

### 2) 연계 문제팩 — `work/pack-eng-g2-grammar-01.json`
- 총 **240문항** (`eng-g2-gr-0001` ~ `eng-g2-gr-0240`), 편당 정확히 30문항 (`eng_g2_u2_l1`~`l8`)
- `subject: "english"` · `lessonId` · `difficultyTag`(쉬움 148 / 보통 64 / 어려움 28) · `level` 1~4 · `difficulty = level×2` · `estimatedSeconds` 12~26초 · `kind`: choice 205 / short 35
- 편별 어순 재배열 3~6문항, 그림(이모지) 보고 고르기 편마다 1문항 이상, 문장 고르기·빈칸·단어 쓰기 골고루
- `solutionSteps` 마지막 단계가 항상 `→ 답: {정답}` 으로 끝남(앱 보상 자격 조건 충족) · `independentlyVerified: true` · `lifecycle: active` · `source_type: template`
- 편별 주제: l1 인칭 대명사 / l2 he·his·him(+표) / l3 단수·복수·`a/an`·`is/are`·`-s/-es`·children / l4 `do/does` + 3인칭 `-s/-es` vs 동사원형 / l5 위치 전치사 + `Where is…?` / l6 `am/is/are + -ing` & `can/can't` / l7 과거형(`was/were`, `-ed`, went·ate·saw·had, `Did you…?`) / l8 `There is/are` & 비교급·최상급

### 3) 생성·검증 도구 — `work/eng-grammar-tools/`
- `lessons_data.py`, `template.html`, `build_lessons.py` — 8편 HTML·index 생성 (발화 언어 혼입 빌드 타임 검사 포함)
- `pack_data.py`, `build_pack.py` — 240문항 JSON 생성 (선택지 4개·정답 위치 결정적 셔플)
- `verify_lessons.py`, `verify_pack.py` — 독립 검산 스크립트
- `verify-lessons-report.json`, `verify-pack-report.json` — 검산 결과 원본
- `shots/` — Chromium 렌더링 확인용 스크린샷 (l1·l2·l5·l7)

## 검증 결과 (오류 0건)

### A. HTML 8편 — `python3 work/eng-grammar-tools/verify_lessons.py` → **8/8 PASS, index_errors 0**
1. **JS 문법**: Esprima 파싱 + QuickJS `new Function` 컴파일 8/8 통과
2. **브리지 계약**: `window.DapulgoBridge.speak(text)` 1곳 경유 · `stopSpeak()` · `onLessonComplete(LESSON_ID)` 호출 지점 1곳 + `completeSent` 가드
3. **Playwright(Chromium 실실행, 8편 전부)**: Step1→2(카드 4)→3(카드 4)→4-A(그림/뜻 짝맞추기 4쌍)→4-B(어순 퍼즐 2개: 일부러 틀린 순서→오답 피드백→카드 빼기→처음부터→정답→완성 문장 en-US 발화)→5(확인 퀴즈 4문항: 오답 1회 피드백 + 정답 처리)→6(완료 화면) 완주
   - `onLessonComplete` = `['eng_g2_u2_<n>']` **정확히 1회**, 각 편 해당 lessonId
   - 보상 문구 `.total` = **"보상은 설정에 따라 지급돼요"** (중립)
   - `#qok=4`, 한 번에 맞힌 수(첫 문제 일부러 오답 시나리오에서 `#qfirst=3`) 정상
   - 브리지 발화 37회/편: **한글+영문 혼합 0건** (en 19~23 / ko 14~18 로 완전 분리), 분류불가 0건
   - 🐢 천천히 듣기 클릭 → Web Speech `en-US` **rate 0.75** 호출 확인 (편당 slow075=1)
   - 브리지 단독(앱 WebView, Web Speech 없음)에서도 오류 0 · 🐢는 브리지로 보통 속도 폴백(영문 단독)
   - 브리지·Web Speech 모두 없을 때 읽기 버튼 비활성("🔇 읽기 불가") · 페이지 오류 0
4. **정적 발화 검사**(빌드 타임 + 검산 스크립트 재확인): 모든 `ko-KR` 발화는 한글만(영문·숫자 0), 모든 `en-US` 발화는 영문만(한글 0) — `S1T~S4BT`, 퀴즈 `t`·`sp`·`say`, 카드 `word`·`ex`, 매칭 `say`·`sayLeft`, 퍼즐 정답 8편 전수

### B. 문제팩 240문항 — `python3 work/eng-grammar-tools/verify_pack.py` → **240/240 PASS, 오류 0건**
- id `eng-g2-gr-0001`~`0240` 순번·중복 0, 편당 30문항·편 블록 정합
- **prompt 중복 0건** (정규화 기준 240개 고유)
- choice: 보기 정확히 4개 · 원문 중복 0 · 공백/대소문자 정규화 중복 0 · **정답 정확히 1개 포함**
- short: 보기 없음 · 정답에 문장부호 없음(앱 채점기 공백·대소문자 무시 비교 100% 호환)
- `solutionSteps` 마지막이 정답 문자열로 끝남 · `level`/`difficulty`/`difficultyTag`/`estimatedSeconds(12~26)`/`subject`/`lessonId` 정합
- **독립 규칙 재계산** 대조: a/an(모음소리), 복수형(book/box/bus/watch/dish/child), 과거형(go/eat/see/have/play), do/does/did(주어·yesterday), was/were(주어), be+-ing(주어), There is/are(단·복수), 비교급·최상급, 어순 재배열 토큰 다중집합·문장부호 전수 일치

## 참고 · 남은 확인
- `study-reward-app` 저장소는 **건드리지 않음**(main push 없음, 로컬 파일만 생성). 앱에 넣을 때 `ProblemPackLoader.PACK_FILES`에 `pack-eng-g2-grammar-01.json` 추가와 `assets/lessons/index.json`(영어 8편 편입) 작업은 앱 담당(@뮤즈) 쪽 몫.
- 🐢 천천히 듣기는 브리지 `speak(text)`에 속도 인자가 없어, 앱 WebView에서는 **보통 속도로 폴백**됩니다(브라우저 Web Speech 환경에서만 0.75x). 앱에서도 0.75x로 들으려면 브리지에 선택 인자 `speak(text, rate)` 확장이 필요하며, 그때까지는 폴백 동작이 정상입니다.
- 재검산 명령: `cd work/eng-grammar-tools && python3 verify_lessons.py && python3 verify_pack.py`
