# 문제팩 JSON 스키마 (로컬 MVP)

앱은 `app/src/main/assets/`에서 아래 순서로 문제팩을 찾고, 먼저 읽히는
파일을 사용한다. 새 팩 파일을 넣으면 코드 변경 없이 샘플 팩을 대체한다.

1. `pack-math-g2-01.json`
2. `pack-sample.json` (번들 샘플 6문항)

## 형식

최상위는 문항 배열이거나 `{"questions": [...]}` 객체 둘 다 된다.
객체 형식이면 최상위 `gradingPolicy`가 팩 전체에 적용되고, 문항별
`gradingPolicy`가 있으면 그 문항만 덮어쓴다.

| 필드 | 필수 | 설명 |
|---|---|---|
| `id` | O | 문항 고유 ID |
| `packId` | | 팩 ID (예: `pack-math-g2-01`) |
| `level` | | 1~5 |
| `grade` | | 학년 (기본 2) |
| `topic` | | 단원/주제 |
| `kind` | | `choice` / `short` / `unit_split` (없으면 choices 유무로 추정) |
| `prompt` | O | 문제 본문 (문장형 포함) |
| `choices` | choice일 때 | 선택지 배열, 정답이 정확히 하나 포함돼야 함 |
| `answer` | O | 정답 문자열. unit_split이면 `"15시간 30분"`처럼 전체 표기 |
| `unitFields` | unit_split일 때 | `[{"label":"시간","answer":"15"},{"label":"분","answer":"30"}]` 단위 칸 분리 |
| `solutionSteps` | | 풀이 단계 배열. 마지막 단계는 정답으로 끝나야 보상 문항 자격이 생김 |
| `source_type` | | `template` / `external_licensed` / `ai_inspired` (부모 전용 태그, 아이 화면 비노출) |
| `source_note` | | 출처·라이선스·생성 근거 메모 (부모 전용) |
| `rights_status` | external_licensed일 때 | `pending` / `confirmed` / `rejected`. 없으면 pending으로 취급해 연습 전용 |
| `lifecycle` | | `draft` / `auto_verified` / `reviewed` / `active` / `retired` (기본 active) |
| `independentlyVerified` | | 독립 재계산 검산 여부 (기본 true: assets 번들 팩은 검수 완료로 간주) |
| `subject` | | `math`(기본) / `english` |
| `difficulty` | | 1~10 (기본 level×2) |

## 채점 규칙

- 객관식·단답: 공백·천 단위 쉼표를 무시하고, 숫자는 값으로 비교한다
  (`1,000` = `1000.0` = `1000`).
- 단위 칸 분리: 칸별로 비교한다. `15시간 30분` 전체 표기도 정답으로 인정하지만
  `15.5시간` 같은 다른 표기는 칸 입력과 맞지 않으면 오답이다.
- `gradingPolicy`(기본값이 pack-math-g2-01 합의안): 표준 정규형만 정답
  (`allowEquivalentCarry: false`). `1시간 90분`처럼 값은 같지만 정규형이
  아니면 오답으로 기록하지 않고 환산 힌트를 띄워 고쳐 쓰게 한다
  (`carryHint: true`). 앞자리 0은 허용(`trimLeadingZeros: true`,
  `05분` = `5분`). 모든 칸이 비면 제출을 막고(`allBlankAction: "block"`),
  한 칸만 비면 0으로 간주한다(`singleBlankAsZero: true`).
- 틀린 문제는 다시 풀 수 있고, 다시 풀어 맞히면 절반 점수로 인정한다.
  다시 풀기 전에는 점수를 보여주지 않는다.
- 보상 자격: active + 독립 검산 + 풀이 마지막 단계가 정답으로 끝남 +
  (external_licensed면) 권리 confirmed. 하나라도 아니면 연습 모드로
  보상 시간이 지급되지 않는다.
- 한 번에 최대 10문항을 무작위로 뽑아 출제한다.

## 보상 설정 (부모 모드)

네 방식 중 하나만 라디오로 선택한다 (기본 ① 점수 비례). 방식별 값은
모두 보존되고, 변경은 다음 채점부터 적용된다. 부모가 값을 입력하기
전에는 보상 시간이 0분이다.
