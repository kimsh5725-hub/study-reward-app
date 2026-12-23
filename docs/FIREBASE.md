# Firebase 연결 상태

2026-12-23: 프로젝트 `study-reward-app-5daeb`에 Android 앱
(`com.kimsh5725.studyreward`) 등록, Authentication 익명+Google 활성화,
`google-services.json`의 `STUDY_GOOGLE_SERVICES_JSON_B64` Secrets 등록까지
완료됐다(피클). SDK 연결·동기화 실행기는 이 문서 기준으로 배선됐다.

## 코드에 들어간 것

- Gradle: google-services 플러그인 4.4.2 + Firebase BoM 33.7.0
  (Auth, Firestore. Analytics 없음 — 프로젝트에서 꺼 둔 상태 유지).
  플러그인은 `app/google-services.json`이 있을 때만 적용된다. 그래서
  시크릿 없는 CI/로컬 빌드는 깨지지 않고, 그 빌드에서는
  `FirebaseSync.isConfigured()`가 false라 동기화가 조용히 꺼진 채
  로컬 큐만 쌓인다.
- `sync/FirebaseSync.kt`: 익명 인증(자녀 기기 신원), 동기화 실행기.
  - 결정적 문서 ID + create-if-absent 트랜잭션이라 재시도해도
    중복·덮어쓰기가 없다.
  - 성공(신규/이미 있음)한 문서만 로컬 syncedIds에 기록한다.
  - 한 문서가 거부돼도 나머지는 계속 올린다. 특히 CREDIT/PENALTY
    원장은 규칙상 부모 인증 기기에서만 올라가므로, 자녀 기기에서는
    대기 상태로 남고 SPEND·사용 델타·잠금 로그는 먼저 올라간다.
  - 업로드 문서에는 실행기가 `authUid`와 서버 시각 `uploadedAt`을
    붙인다(규칙이 검증). `SyncPlan` 자체는 순수하게 유지된다.
- 부모 홈: 동기화 대기 건수(syncedIds 제외), 마지막 동기화 시각,
  "지금 동기화" 버튼, 임시 "가족 ID 연결"(페어링 흐름 완성 전 수동
  연결용. 비우면 해제, 대기 기록은 지워지지 않는다).

## 인증·규칙 모델

- 부모: Google Sign-In → `families/{familyId}.parentUids`.
  (앱 내 Google 로그인 UI는 아직 없다. 같은 기기를 부모가 쓰면
  익명 uid를 교체하지 말고 계정 연결(link)로 이어가는 방향.)
- 자녀 기기: 익명 인증 → 페어링 코드 표시 → 부모 승인 시
  `families/{familyId}/devices/{deviceId}`에 `authUid`(자녀 uid)와
  `childIds`를 쓰고, 가족 문서 `childUids`에 uid를 추가한다.
  공유 태블릿 때문에 기기 문서는 단일 `childId`가 아니라
  `childIds` 목록이다(로컬 `ManagedDevice`와 같은 모양).
- `firestore.rules` 보강:
  - 자녀 쓰기(ledger SPEND·usageLedger·lockLogs)는
    `devices/{deviceId}.authUid == request.auth.uid`와
    `childId in devices/{deviceId}.childIds`를 모두 확인한다.
    매칭 문서가 없으면 `get()` 실패로 거부된다(fail-closed).
  - ledger SPEND는 `deltaMinutes <= 0`, usageLedger는
    `requestedSec` 1..60·`seq` int, lockLogs는 해시 문자열 검증.
    셋 다 `authUid` 일치 + `uploadedAt == request.time` 필수.
  - `devices`·`children`·`problemPacks`·가족 멤버십 쓰기는 부모만.
    가족 생성은 본인만 부모로, 자녀 목록은 빈 상태로만 가능하다.
- 규칙 게시는 에뮬레이터 규칙 테스트를 거친 뒤에만 한다. 아직
  게시하지 않았다.

## 워크플로 주입 (적용 완료)

`android-ci.yml`·`release.yml`의 테스트/빌드 스텝 앞에 시크릿 주입,
뒤에 `if: always()` 삭제 스텝이 들어가 있다.
- `STUDY_GOOGLE_SERVICES_JSON_B64`가 비어 있으면(포크 PR 등) 주입을
  건너뛰고 빌드는 그대로 진행한다.
- 로그에는 주입 여부와 바이트 수만 남기고 값·내용은 출력하지 않는다.
- `app/google-services.json`은 `.gitignore` 대상이며 작업이 끝나면
  러너에서 삭제된다.

```yaml
      - name: Inject google-services.json from secret
        env:
          STUDY_GOOGLE_SERVICES_JSON_B64: ${{ secrets.STUDY_GOOGLE_SERVICES_JSON_B64 }}
        run: |
          set -euo pipefail
          if [ -z "${STUDY_GOOGLE_SERVICES_JSON_B64:-}" ]; then
            echo "STUDY_GOOGLE_SERVICES_JSON_B64 is not available; skipping google-services.json injection."
            exit 0
          fi
          printf '%s' "$STUDY_GOOGLE_SERVICES_JSON_B64" | base64 -d > app/google-services.json
          chmod 600 app/google-services.json
          echo "google-services.json injected ($(wc -c < app/google-services.json) bytes)."
      # ... 기존 테스트/빌드 스텝 ...
      - name: Delete google-services.json
        if: always()
        run: |
          rm -f app/google-services.json
          echo "google-services.json removed (if present)."
```

## 남은 것

1. 에뮬레이터 규칙 테스트 → `firestore.rules` 게시.
2. 부모 Google 로그인 + 가족 생성, 페어링 승인 흐름
   (승인 시 childUids·devices.authUid 기록, 가족 ID 자동 저장).
3. attempts 동기화와 CREDIT 정산 경로(자녀 기기 CREDIT 대기 해소).
