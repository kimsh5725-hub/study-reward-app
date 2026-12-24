package com.kimsh5725.studyreward.update

/**
 * In-app release notes shown in developer settings
 * (user request 2026-12-24), newest first.
 *
 * Add the new version's entry at the top in the same commit that
 * bumps versionName/versionCode in app/build.gradle.kts, so the
 * installed build always carries its own notes. Older entries
 * below v0.10.15 summarise that release's head commit.
 */
object ReleaseNotes {

    data class Entry(
        val version: String,
        val date: String,
        val items: List<String>,
    )

    val entries: List<Entry> = listOf(
        Entry(
            version = "0.10.24",
            date = "2026-12-24",
            items = listOf(
                "기본 시간 벌점 창에서 10·20·30·60분 선택이 안 보이던 버그를 고쳤어요.",
                "이력 기록에 처음 정답과 다시 푼 정답을 나눠 보여줘요.",
                "구글 로그아웃을 공통 설정 맨 아래 계정 칸으로 옮겨 오탭을 줄였어요.",
                "테마 이름을 자연스럽게 바꿨어요.",
            ),
        ),
        Entry(
            version = "0.10.23",
            date = "2026-12-24",
            items = listOf(
                "부모 홈을 개편했어요. 인사 카드와 큰 남은 시간, 기본·보너스·지난번 남은 시간 타일이 한눈에 보여요.",
                "오늘 문제풀이와 보상 설정도 숫자 타일로 바꿨어요.",
                "이력 화면에 받은 시간·사용·문제풀이 요약과 기록 카드가 생겼어요.",
            ),
        ),
        Entry(
            version = "0.10.22",
            date = "2026-12-24",
            items = listOf(
                "홈·문제풀이·결과 화면을 개편했어요. 홈은 남은 시간이 큰 숫자로 보이고 기본·보너스·지난번 남은 시간이 한눈에 보여요.",
                "문제풀이는 문제 수만큼 나뉜 진행 막대와 더 큰 문제·선택지로 바꿨어요.",
                "결과는 점수와 보상 시간이 먼저 보이고, 틀렸거나 다시 푼 문제의 풀이를 먼저 보여줘요.",
            ),
        ),
        Entry(
            version = "0.10.21",
            date = "2026-12-24",
            items = listOf(
                "허용 앱 화면을 검색해서 추가하는 방식으로 바꿨어요. 설치된 앱 전체를 나열하지 않고 허용한 앱만 보여요.",
            ),
        ),
        Entry(
            version = "0.10.20",
            date = "2026-12-24",
            items = listOf(
                "허용 앱을 공통 설정에서 빼고 공통 설정 → 기기 관리 → 기기별 설정으로 옮겼어요. 기기마다 설치된 앱이 달라서, 그 기기에 설치된 앱만 보고 정해요.",
                "자녀 기기가 설치된 앱 목록을 올리고, 부모가 정한 허용 앱이 자녀 기기에 적용돼요.",
                "'만료 차단' 토글을 없앴어요. 시간은 앱별이 아니라 전체 하나로, 시간이 끝나면 허용 앱만 열리고 나머지는 전부 차단돼요.",
            ),
        ),
        Entry(
            version = "0.10.19",
            date = "2026-12-24",
            items = listOf(
                "자녀 하단 탭을 홈·문제풀기·이력·설정으로 바꿨어요.",
                "자녀 홈에서 '부모와 연결하기' 버튼을 없애고, 테마·부모님 설정·잠금 화면 미리보기는 설정 탭으로 옮겼어요.",
                "자녀도 이력 탭에서 푼 문제 기록과 틀린 문제를 볼 수 있어요.",
            ),
        ),
        Entry(
            version = "0.10.18",
            date = "2026-12-24",
            items = listOf(
                "디자인 시안 3종을 테마로 넣었어요 — 기본 1안 크림·코랄, 부모와 자녀가 각자 바꿀 수 있어요.",
                "구성을 시안대로 맞췄어요: 무테 카드, 한 줄 행, 하단 탭, 자녀 카드 스와이프 애니메이션.",
                "뒤로가기가 이전 페이지로 돌아가요 — 보상 방식·값 설정에서 홈으로 튀지 않아요.",
                "보상 방식·값을 가족 공통이 아니라 자녀별로 따로 정할 수 있어요.",
            ),
        ),
        Entry(
            version = "0.10.17",
            date = "2026-12-24",
            items = listOf(
                "개발자 설정 안에 릴리즈노트 추가 — 버전별 변경 이력을 최신순으로 볼 수 있어요.",
                "요일별 기본 시간 슬라이더를 0~240분으로 좁히고 선택한 프리셋을 표시해요.",
            ),
        ),
        Entry(
            version = "0.10.16",
            date = "2026-12-24",
            items = listOf(
                "공통 설정 화면 통일 — 섹션당 카드 1개, 큰 버튼을 얇은 한 줄 행으로 교체했어요.",
                "보상 설정을 시간 보상 / 용돈 보상 탭으로 나눴어요.",
                "자녀 상태 배지(미연결·연결됨·확인필요)와 요일별 한 줄 행을 넣었어요.",
            ),
        ),
        Entry(
            version = "0.10.15",
            date = "2026-12-23",
            items = listOf(
                "배우자(공동 부모) 초대와 승인을 넣었어요.",
                "요일별 기본 시간 프리셋(월~목 60분·금 90분·토·일 120분)을 넣었어요.",
                "잠금·삭제 방지와 구글 로그인을 다듬었어요.",
            ),
        ),
        Entry(
            version = "0.10.14",
            date = "2026-12-23",
            items = listOf(
                "안정화 수정이에요.",
            ),
        ),
        Entry(
            version = "0.10.12",
            date = "2026-12-23",
            items = listOf(
                "자녀-부모 앱 안 메시지에 답장과 보너스를 넣었어요.",
                "키패드가 잘리던 문제를 고쳤어요.",
            ),
        ),
        Entry(
            version = "0.10.9",
            date = "2026-12-23",
            items = listOf(
                "제목이 상태바에 가려지지 않게 여백을 고쳤어요.",
            ),
        ),
        Entry(
            version = "0.10.7",
            date = "2026-12-23",
            items = listOf(
                "보너스 금액 칩과 부모 요청 팝업 기본값을 다듬었어요.",
            ),
        ),
        Entry(
            version = "0.10.5",
            date = "2026-12-23",
            items = listOf(
                "자녀 홈 오늘 카드와 퍼펙트 보너스를 넣었어요.",
                "미리보기는 보기 전용으로 바꿨어요.",
            ),
        ),
        Entry(
            version = "0.10.4",
            date = "2026-12-23",
            items = listOf(
                "문제 읽어주기에서 분수 패턴을 고쳤어요.",
            ),
        ),
        Entry(
            version = "0.9.0",
            date = "2026-12-23",
            items = listOf(
                "자녀용·부모용 홈 위젯을 넣었어요.",
            ),
        ),
    )
}
