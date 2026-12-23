# 풀고놀이 배포·자동 업데이트

앱 내 자동 업데이트는 공개 저장소 `kimsh5725-hub/study-reward-app`의
GitHub Releases를 본다. Firebase를 거치지 않으므로 Firebase Android 앱
등록과 무관하게 동작한다.

## 규칙

- 릴리즈 태그: `v<versionName>+<versionCode>` (예: `v0.2.0+2`).
  `app/build.gradle.kts`의 `versionName`/`versionCode`와 일치해야 한다.
- 앱은 태그의 `versionCode`가 설치된 앱보다 클 때만 업데이트를 제안한다.
  배포할 때마다 `versionCode`를 반드시 올린다.
- 릴리즈 자산: 서명된 release APK 1개
  (`study-reward-v<versionName>+<versionCode>.apk`).
- 서명 키는 저장소 밖에 둔다(DESIGN.md). 같은 키로 계속 서명해야
  기존 설치 위에 업데이트가 된다. 키가 바뀌면 삭제 후 재설치만 가능하다.
  디버그 키(CI 러너마다 새로 생성됨)로 서명한 APK는 배포하지 않는다.

## CI 릴리즈 워크플로 (아직 없음 — 추가 필요)

현재 `android-ci.yml`은 유닛 테스트와 `assembleDebug`만 하고 산출물을
올리지 않는다. 최초 APK 배포 전에 아래가 필요하다.

1. 서명 키스토어를 만들어 GitHub Actions 시크릿에 등록한다.
   - `STUDY_KEYSTORE_B64`: 키스토어 파일의 base64
   - `STUDY_KEYSTORE_PASSWORD`, `STUDY_KEY_ALIAS`, `STUDY_KEY_PASSWORD`
   - 원본 키스토어는 저장소 밖(부모 보관)에 백업한다. 잃으면 같은
     서명으로 업데이트할 수 없다.
2. 릴리즈 워크플로(`workflow_dispatch` 또는 태그 푸시)에서:
   - 시크릿을 디코드해 파일로 쓰고 환경변수
     `STUDY_KEYSTORE_PATH`(파일 경로), `STUDY_KEYSTORE_PASSWORD`,
     `STUDY_KEY_ALIAS`, `STUDY_KEY_PASSWORD`를 넘긴다.
     `app/build.gradle.kts`가 이 값으로 release 서명 설정을 만든다.
   - `gradle :app:testDebugUnitTest :app:assembleRelease` 실행.
   - `app/build.gradle.kts`에서 버전을 읽어 태그
     `v<versionName>+<versionCode>`로 GitHub Release를 만들고
     서명 APK를 자산으로 올린다. 같은 태그가 이미 있으면 실패로
     멈춘다(버전 올리는 것을 잊은 경우).
   - `permissions: contents: write`는 릴리즈 잡에만 준다.
3. 최초 설치는 릴리즈 자산 APK 링크를 전달해 직접 설치한다.
   그다음부터는 앱 실행 시 자동 확인 + 홈의 "업데이트 확인" 버튼으로
   새 릴리즈를 받아 설치 화면까지 이어진다. 설치 확정과
   "이 앱의 설치 허용"은 안드로이드 정책상 사용자가 한 번씩 눌러야 한다.

## 검증

- 릴리즈 후 `releases/latest`의 태그·자산 이름·크기가 의도한 버전과
  같은지 확인한다.
- 이전 버전이 설치된 기기에서 앱을 열어 업데이트 제안 → 다운로드 →
  설치 → 버전 표시가 새 버전인지 확인한다.
