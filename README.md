# Study Reward App (풀고놀이)

아이 학습 문제 풀이와 시간 티켓 보상을 연결하는 Android 앱입니다.

## 공개 저장소 원칙

이 저장소는 **처음부터 Public 공개를 전제**로 합니다.

- 개인정보, 실제 가족 이름, 이메일, UID, 가족 코드를 코드·문서·테스트 데이터에 넣지 않습니다.
- API 키, 토큰, 서비스 계정 JSON, 서명 키, `google-services.json` 실파일을 커밋하지 않습니다.
- 실제 설정값은 GitHub Secrets 또는 로컬 비공개 파일로만 주입합니다.
- 예시 파일(`*.example`)에는 placeholder만 둡니다.
- Public 저장소에는 NAS Self-hosted Runner를 연결하지 않습니다. CI는 GitHub 호스티드 `ubuntu-latest`만 사용합니다.

## 현재 단계

- 설계 문서: `docs/DESIGN.md`
- Android 앱 골격: 부모/아이 모드 진입 화면, 보상 계산·문항 스키마/품질 게이트 도메인 로직과 단위 테스트
- Firestore 보안 규칙 초안: `firestore.rules` (기본 거부, 가족 단위 접근)
- CI: 수동 실행과 `main` 푸시/PR에서 디버그 빌드와 단위 테스트, 비밀값 스캔

Firebase Android 앱 등록과 실제 `google-services.json` 주입은 다음 단계에서 진행합니다.
