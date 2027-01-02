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
  "지금 동기화" 버튼, "가족 ID 연결"(복구용 수동 연결. 비우면 해제,
  대기 기록은 지워지지 않는다).
- `sync/FamilyAuth.kt` + `domain/Pairing.kt` (v0.7.0): 부모 Google
  로그인, 가족 생성, 자녀 기기 페어링 승인.
  - 부모 로그인: 익명 uid가 있으면 Google 자격증명을 그 uid에
    연결(link)해 기존 기기 바인딩을 유지하고, 이미 별도 Firebase
    사용자로 존재하는 Google 계정이면 일반 로그인으로 폴백한다
    (익명 uid 폐기 → 그 바인딩은 재승인 필요).
  - 가족 생성/조회: `parentFamilies/{uid}` 포인터로 기존 가족을
    찾고(멤버십 규칙이 get() 기반이라 families 쿼리는 증명 불가),
    없으면 규칙이 요구하는 모양(parentUids=[본인], childUids=[])으로
    `families/{id}`를 만들고 포인터와 children 문서를 함께 쓴다.
  - 페어링: 자녀 기기(익명)가 `pairingRequests/{6자리}`를 만들고
    (uid+라벨만, 10분 만료), 부모가 코드 입력+등록 기기 선택으로
    승인하면 한 배치로 childUids 추가, `devices/{deviceId}`에
    authUid·childIds 기록, 요청을 approved로 표시한다. 자녀 기기는
    페어링 대기 화면이 화면에 떠 있는 동안 `pairingRequests/{code}`를
    스냅샷 리스너로 실시간 감시하다 승인되면(수동 '지금 확인'도 가능)
    familyId·deviceId를 로컬에 저장하고 자녀 홈으로 넘어간다
    (화면 이탈·백그라운드에서는 리스너를 해제한다). 이후 사용
    델타·동기화의 deviceId는 승인된 기기를 우선한다.

## 인증·규칙 모델

- 부모: Google Sign-In → `families/{familyId}.parentUids`
  (앱 내 로그인 UI 있음, 위 FamilyAuth 참조).
- 자녀 기기: 익명 인증 → 페어링 코드 표시 → 부모 승인 시
  `families/{familyId}/devices/{deviceId}`에 `authUid`(자녀 uid)와
  `childIds`를 쓰고, 가족 문서 `childUids`에 uid를 추가한다.
  공유 태블릿 때문에 기기 문서는 단일 `childId`가 아니라
  `childIds` 목록이다(로컬 `ManagedDevice`와 같은 모양).
- `parentFamilies/{uid}`는 본인만 읽고 쓰는 포인터로, 그 자체로는
  가족 접근 권한을 주지 않는다. `pairingRequests/{code}`는 소유
  익명 uid와 비익명(부모) 계정만 읽을 수 있고, 승인은 만료 전
  pending 요청에 대해서만, authUid 변경 없이 가능하다.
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
   (parentFamilies·pairingRequests 규칙이 v0.7.0에서 추가됐으므로
   게시 전 테스트 범위에 포함할 것. 게시 전에는 로그인·가족 생성·
   페어링이 규칙에 막힐 수 있다.)
2. 실기기 확인: 부모 Google 로그인 → 가족 생성 → 자녀 기기 코드
   발급 → 부모 승인 → 자녀 기기 자동 연결(대기 화면 실시간 감지) → 동기화 업로드.
3. attempts 동기화와 CREDIT 정산 경로(자녀 기기 CREDIT 대기 해소).

## RTDB 힌트 신호 (v0.10.215)

Firestore 원장·계산·폴링은 그대로 두고, "새 데이터가 있으니
기존 경로로 조회하라"는 힌트만 RTDB로 보낸다. 신호 유실은
지연일 뿐 정확성에 영향이 없다.

- 경로: `/dapulgo_sync/v1/families/{familyId}/` 아래
  `members/{uid}`(역할 문자열), `devices/{deviceId}`(authUid),
  `signal/policy`(부모 이벤트), `signal/event/{deviceId}`
  (자녀 즉시 이벤트), `signal/usage/{deviceId}`(단순 차감,
  클라이언트 5분 throttle + 규칙 5분 최소 간격).
- 페이로드: `{v, kind, senderUid, seq, atMs}`만. 이름·금액·
  시간량·패키지명은 넣지 않는다. ACK 노드는 두지 않는다
  (힌트 전용이라 correctness에 불필요하고 삭제 경합만 는다).
- RTDB 규칙은 Firestore 멤버십을 참조할 수 없어 부모 앱이
  하루 한 번 `parentUids`/`childUids`/`devices.authUid`를
  미러링한다. 미러가 없으면 fail-closed로 신호만 꺼지고
  폴링이 그대로 동작한다. 구버전 기기도 폴링 그대로다.
- 규칙 파일은 저장소 루트 `database.rules.json`. 게시 전
  에뮬레이터 규칙 테스트를 거칠 것.

### 콘솔 조치 (신호 활성화에 필요)

1. 같은 프로젝트에 Realtime Database 인스턴스 생성(잠금 모드).
2. `database.rules.json` 게시. 테스트 모드(공개)로 열지 말 것.
3. `google-services.json`을 다시 받아 `firebase_url` 포함을
   확인하고 GitHub 시크릿 갱신. 그 전에는 신버전 앱도 신호만
   꺼진 채(degrade) 배포 가능하다.
