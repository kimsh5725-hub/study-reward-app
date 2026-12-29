# 초2 영어 '매일 쓰는 영어' 6편 + 연계 문제팩 120문항 (`pack-eng-g2-01`) — 완료 리포트 & @뮤즈 인계 메모

상훈 님 확정("딱 좋아요! 이 스타일로 시리즈 + 연계 문제팩 제작") + 추가 지시(영어 발음 AI 음성 MP3·🔊/🐢 두 버튼·영어/한글 speak 분리) 반영 완료.
**study-reward-app 저장소에는 아무것도 커밋·push하지 않았습니다** (main 그대로, `git status` clean).

## 1. 산출물 (모두 `/workspace/work/`)

### 1-A. 레슨 6편 — `work/lessons-eng-g2/`
| order | id | 파일 | bytes | sha256(앞16) | 단어 |
|---|---|---|---|---|---|
| 1 | `eng_g2_u1_l1` | `dapulgo-eng-g2-u1-l1-everyday.html` | 48,917 | `f90ccade46b78915` | lunch·hungry·thirsty·library·careful·share·borrow·help |
| 2 | `eng_g2_u1_l2` | `dapulgo-eng-g2-u1-l2-home.html` | 48,988 | `aa26c47f02cafb81` | morning·pillow·kitchen·wash·brush·fold·clean·tidy |
| 3 | `eng_g2_u1_l3` | `dapulgo-eng-g2-u1-l3-play.html` | 48,877 | `f055688754cb3cd6` | playground·rule·prize·push·pull·catch·excited·brave |
| 4 | `eng_g2_u1_l4` | `dapulgo-eng-g2-u1-l4-weather.html` | 48,778 | `6ab5b9eab158fc7b` | umbrella·jacket·wind·wear·bring·wait·warm·cloudy |
| 5 | `eng_g2_u1_l5` | `dapulgo-eng-g2-u1-l5-food.html` | 49,065 | `a4386efddce42d2f` | spoon·bowl·napkin·taste·choose·pour·sweet·salty |
| 6 | `eng_g2_u1_l6` | `dapulgo-eng-g2-u1-l6-place.html` | 48,849 | `e36145b0a7f211ad` | corner·shelf·pocket·turn·find·check·heavy·light |

- 메타: `work/lessons-eng-g2/index-eng-g2.json` (`subject: "english"`, 6편, 각 `id/order/ready/file/bytes/sha256(16)/words 8개/bridge 계약/audio` 포함)
- 기준 샘플(`work/lessons-eng-sample/...`) 골격(6단계·새싹 곰돌이 SVG·품사 배지 명사/동사/형용사·짝맞추기+상황 대화·확인 퀴즈 4문항·중립 보상 문구)을 그대로 유지. l1은 단어·대화·퀴즈 내용이 샘플과 동일하며, 추가 지시(MP3·🐢 버튼·언어 분리)만 반영해 같은 템플릿으로 재빌드.
- 6편 전체 고유 어휘 **48개 중복 0** (한글 뜻 48개도 중복 0). 모든 편 명사 2~3·동사 3·형용사 2~3 배치, 편마다 **품사 분류 퀴즈 1문항**(HTML Step5 4번 문제) 포함.
- 4지선다 팩의 정답 위치 편향 방지: 팩은 편당 0/1/2/3 각 5문항(전체 30/30/30/30), HTML l2~l6 보기 순서도 편별 회전(l1은 샘플 원문 순서 유지).

### 1-B. 연계 문제팩 — `work/pack-eng-g2-01.json`
- 135,401 bytes · **120문항**(편당 20) · `subject: "english"` · `packId: "pack-eng-g2-01"` · `schemaVersion: 1.0`
- ID `eng-g2-01-0001` ~ `eng-g2-01-0120` (연속·고유)
- 문항별 필드: `id, packId, subject, grade(2), semester(1), level, difficulty, difficultyTag, unit(편 제목), lessonId, topic, type, kind("choice"), prompt, choices(4), answer, solutionSteps, estimatedSeconds, independentlyVerified(true), lifecycle("active"), source_type, source_note, tags`
- 유형 분포: 단어→뜻 **24**, 뜻→철자 **24**, 문장 빈칸 **30**, 품사 분류 **18**, 알맞은 부탁/응답 **24** (=120)
- 난이도: 쉬움 24(level 2/difficulty 4) · 보통 72(level 3/difficulty 6) · 어려움 24(level 4/difficulty 8) · `estimatedSeconds` 10~24초
- 정답 위치 30/30/30/30, 프롬프트 중복 0, 모든 문항 `solutionSteps` 마지막이 `정답: <answer>` 로 끝나 보상 자격(`solutionEndsAtAnswer`) 충족.
- 샘플 문항: `eng-g2-01-0001` "영어 단어 ‘lunch’의 알맞은 뜻은 무엇일까요?" / 보기 점심·배고픈·목이 마른·도서관 / 정답 점심.

### 1-C. 영어 AI 음성 MP3 (추가 지시) — `work/lessons-eng-g2/`
- 생성: 기존 `speech` CLI(work/dapulgo-tts 파이프라인과 동일) → **`--voice Aoede`** (CLI 제공 다국어 목소리 중 밝은 여성. 전용 `en-us-*` 목소리 옵션은 CLI에 없어 Aoede로 영어 발화). 재생성은 `gen_eng_audio.py`의 `VOICE_CLI`만 바꾸면 됨.
- **154개 고유 문장** = 단어 48 + 예문 48 + 카드문장(`단어. 예문`) 48 + 대화 정답문장(중복 제외) + 퀴즈 발화(단어/예문 클립 재사용 포함). 발화 이벤트 기준: 단어 48·예문 48·카드문장 48·대화 12·퀴즈 30.
- 용량 1,978,424 bytes (1.98MB) · 재생 길이 233.6초. 전부 `ffprobe` 0.15초 이상 정상 MP3.
- 업로드: Firebase Storage `dalto-bridge.firebasestorage.app` / **`dapulgo/lessons/tts/en-us-aoede/<key>.mp3`** (154/154 업로드, 토큰 없는 공개 GET 200·bytes·sha256 전수 일치).
  - key = `sha1(trim + 연속 공백 1칸)[:12]` (기존 `LessonVoiceKey` 규칙과 동일)
  - manifest(67,813 bytes): `dapulgo/lessons/tts/en-us-aoede/manifest.json`
    URL `https://firebasestorage.googleapis.com/v0/b/dalto-bridge.firebasestorage.app/o/dapulgo%2Flessons%2Ftts%2Fen-us-aoede%2Fmanifest.json?alt=media` (공개 GET 200 확인)
  - 로컬 사본: `work/lessons-eng-g2/manifest-en-us-aoede.json`, `audio_jobs.json`, `audio_keys.json`, `mp3/<key>.mp3`(154개), `upload_progress.json`
- **HTML 연결 방식(앱 코드 변경 없이 지금 동작)**:
  1. 편별 HTML에 `AUDIO_BASE`(위 prefix)와 `AUDIO_KEYS {문장: key}` 를 내장.
  2. `speakEn(text, rate)` → `new Audio(AUDIO_BASE+key+'.mp3?alt=media')` 로 **HTML Audio 직접 재생**, `playbackRate = rate`(보통 1.0 / 🐢 **0.75**), `preservesPitch=false`.
  3. 매핑 없음·재생 실패·오프라인 → `DapulgoBridge.speak(영어 단독 문장)` → `speechSynthesis` en-US.
  4. 카드: 카드 본문 탭 → 단어 클립 → 예문 클립(보통 속도, `onended` 로 이어 재생). **🔊 버튼 → 단어 보통 속도(1.0)**, **🐢 버튼 → 단어 0.75배속**. (기존 카드의 🔊 하나를 두 버튼으로 교체)
  5. 앱 WebView 설정 확인: `mediaPlaybackRequiresUserGesture=false`, `INTERNET` 권한 있음 → 자동 재생·https 오디오 로드 가능. `allowFileAccessFromFileURLs=false` 라 manifest fetch 대신 키 맵을 HTML에 내장했다.
- **@뮤즈가 앱 쪽을 손보게 되면(선택)**:
  - `LessonVoice.kt`에 영어 manifest(`.../en-us-aoede/manifest.json`) 합류 + 키 미스 시 영어 text면 `Locale.US` TTS 폴백(`LessonBridge.speak`의 폴백이 현재 항상 `Locale.KOREA`), MediaPlayer `PlaybackParams`로 0.75배속 옵션 — 단, HTML이 이미 직접 재생하므로 필수 아님(오프라인 폴백 품질 개선용).
  - `LessonVoice.prefetch`는 지금 ko manifest만 받으므로 영어 편은 첫 재생 때 각 클립을 개별 GET(캐시 없음). 앱에서 캐시 원하면 위 영어 manifest 합류 필요. (HTML 쪽은 브라우저 캐시에 의존)

### 1-D. 소스·검산 스크립트 (`work/lessons-eng-g2/`)
- `eng_g2_data.py` — 6편 데이터(단어·예문·대화·퀴즈·한글/영어 발화 분리)
- `build_eng_g2.py` — HTML 6편 + `index-eng-g2.json` 빌더 (샘플 골격에 주입)
- `gen_eng_audio.py` — MP3 생성/`manifest`/업로드/공개 검증 (`gen`·`manifest`·`upload`·`verify`)
- `eng_g2_pack_data.py` · `build_pack_eng_g2.py` — 120문항 데이터·빌더
- `verify_eng_g2.py` — 독립 검산(아래)
- `work/eng-g2-muse-handoff.zip` — @뮤즈 브랜치 업로드용 묶음(아래 4절)

## 2. 독립 검산 결과 — **PASS (0 errors)**
`python3 work/lessons-eng-g2/verify_eng_g2.py` → `RESULT: PASS (0 errors)`

1. **HTML 6편 (Esprima 문법 + QuickJS DOM 하네스 실실행)**:
   - 6편 모두 `<script>` Esprima 파싱 성공.
   - QuickJS 하네스가 실제 DOM을 만들어 `다음 ›` 클릭 → 카드 클릭 → 🔊 클릭 → 🐢 클릭 → 짝맞추기 4쌍 → 대화 2개 → 퀴즈 4문항 → 완료 화면까지 전부 실행.
   - 편별 결과: 단계 1~6 정상, 카드 4+4, 보기 버튼 2개(🔊·🐢), 퀴즈 정답 4/4, **`DapulgoBridge.onLessonComplete(lessonId)` 정확히 1회·해당 lessonId**(재보기 후에도 2회 호출 없음).
   - 카드 본문 클릭 → `word.mp3`(rate 1) 다음 `example.mp3`(rate 1) 순서 재생, 🔊 → `word.mp3` rate 1.0, 🐢 → 같은 `word.mp3` **rate 0.75** (편별 실측 33회 오디오 재생, 모두 manifest에 있는 key URL).
   - **한 호출 한 언어**: 브리지 `speak`로 간 모든 문장(주경로 17개/편=한글 안내만, 폴백 경로 36개/편=한글+영어) 중 한글·라틴 문자 혼합 0건. 폴백(Audio 없는 환경)에서도 영어 단어가 영어 단독으로 브리지에 전달되고 완료 1회·step6 도달.
   - AUDIO_KEYS == 편별 영어 문장 기대 맵(전수), 모든 key가 manifest entry와 text 일치.
2. **어휘**: 48개 중복 0, 한글 뜻 48개 중복 0, 편별 명사·동사·형용사 모두 2개 이상, 편별 품사 분류 퀴즈 1문항 이상, matchIds 모두 해당 편 단어.
3. **index-eng-g2.json**: 6편 id/order/ready/file/bytes/sha256/words 일치, bridge 계약이 샘플 index와 동일.
4. **오디오**: manifest 154줄, 단어 48·예문 48·카드문장 48·대화 이벤트 12·퀴즈 이벤트 30, mp3 154개 bytes/sha256/key 규칙/공개 URL 전수 일치, 영어 아닌 텍스트 0.
5. **문제팩 120문항 전수**:
   - 필수 필드 23종 존재, subject/grade/packId/unit/topic/lessonId 정합, 난이도-태그 매핑(쉬움 2/4·보통 3/6·어려움 4/8), estimatedSeconds 10~25.
   - 보기 4개·중복 0·정답 정확히 1개, 프롬프트 120개 중복 0, ID 연속 120개.
   - 유형별 어휘 정합: 단어→뜻(뜻이 해당 편 단어의 kr과 일치·보기 모두 해당 편 뜻), 뜻→철자(정답이 해당 편 단어 철자·오답은 실제 48단어 아님), 빈칸(정답·보기 모두 해당 편 단어), 품사(해당 편 단어 중 목표 품사 정확히 1개=정답), 상황(정답 문장에 해당 편 단어 포함·한글 없음).
   - 모든 문항 `solutionSteps[-1]`이 정답 문자열로 끝남 → 앱 `solutionEndsAtAnswer` 보상 자격 충족.
   - 편당 20문항, 유형 분포 24/24/30/18/24, 정답 위치 30/30/30/30.

## 3. 앱 반영(@뮤즈) 순서 메모
1. `work/lessons-eng-g2/*.html` 6개 + `index-eng-g2.json` → `app/src/main/assets/lessons/` 에 복사 후, 기존 `index.json`(수학)과 합쳐 `subject: "english"` 레슨으로 등록. `LessonCatalog.Subject`에 ENGLISH와 index 병합(기존 index는 `lessons/` 안 파일명만 읽음) 필요.
2. `work/pack-eng-g2-01.json` → `app/src/main/assets/pack-eng-g2-01.json`, `ProblemPackLoader.PACK_FILES` 에 추가(로더가 `subject: english`를 이미 파싱함, `unit/lessonId/difficultyTag/estimatedSeconds`도 그대로 읽음).
3. 오디오는 추가 자산 불필요(HTML이 Storage 공개 URL에서 직접 재생, 154개 이미 업로드·검증 완료).
4. 앱 단위 테스트의 하드코딩된 문항 수(현재 수학 1100 등) 갱신 필요 여부는 @뮤즈가 확인.

## 4. @뮤즈 전달용 브랜치 업로드 준비 상태
- **로컬 완료, 저장소 미변경** (main push 없음, 작업 트리 clean). 브랜치 생성·업로드·PR은 하지 않음.
- `work/eng-g2-muse-handoff.zip` 에 아래 구조로 묶음:
  - `app/src/main/assets/lessons/dapulgo-eng-g2-u1-l1..l6.html` (6)
  - `app/src/main/assets/lessons/index-eng-g2.json`
  - `app/src/main/assets/pack-eng-g2-01.json`
  - `docs/eng-g2-manifest-en-us-aoede.json` (Storage manifest 사본, 참고용)
  - `docs/eng-g2-muse-handoff.md` (이 문서)
- @뮤즈가 `feature/eng-g2-...` 브랜치를 만들어 zip 내용을 풀고 인덱스 병합·`PACK_FILES` 추가 후 테스트 → PR 하면 됨.
