# Firebase 연결 준비 상태

로컬 앱은 이미 오프라인 큐 구조다. 실제 SDK 연결만 남았다.

## 준비된 것 (코드)

- append-only 로컬 큐 3종: 보상 원장(`RewardLedger`), 1분 사용 델타
  (`TimeWallet.deltas`, `usage-{deviceId}-{seq}` 멱등 ID), 해시 체인
  잠금 로그(`LockLog`).
- `SyncPlan.pendingDocuments()`가 미동기화 항목을 Firestore 문서
  (경로+필드)로 매핑한다. 문서 ID가 결정적이라 부분 업로드 후
  재시도해도 중복 생성되지 않는다(create-if-absent 전제).
  - `families/{familyId}/ledger/{sessionId}`
  - `families/{familyId}/usageLedger/{dateKey}/deltas/{deltaId}`
  - `families/{familyId}/lockLogs/{deviceId}_{seq}`
- `firestore.rules`: 가족 멤버만 접근, 원장/델타/잠금 로그는
  append-only(수정·삭제 금지), 자녀 기기는 자기 SPEND만 추가 가능.
- 부모 홈에 동기화 대기 건수 표시.

## 연결 시 필요한 것 (권한·비밀값 — 사용자/피클 결정)

1. Firebase 프로젝트에 Android 앱 등록
   (`com.kimsh5725.studyreward`) 후 `google-services.json`을
   GitHub Secrets로 주입 (저장소에 커밋 금지, `.gitignore` 차단됨).
2. 인증 방식 결정: 부모 계정(Google 로그인 등)과 자녀 기기
   (익명 인증 + 페어링 코드로 가족 합류) 중 무엇을 쓸지.
   규칙은 `families/{familyId}.parentUids/childUids` 기준이다.
3. `firestore.rules`를 콘솔에 게시하기 전 에뮬레이터 규칙 테스트.
4. Gradle에 google-services 플러그인 + Firebase BOM 추가,
   `SyncPlan` 실행기(업로드 후 syncedIds 기록) 구현.

위 1·2가 정해지기 전에는 SDK를 붙이지 않는다. 붙이는 순간
빌드가 `google-services.json` 없이는 깨지기 때문이다.
