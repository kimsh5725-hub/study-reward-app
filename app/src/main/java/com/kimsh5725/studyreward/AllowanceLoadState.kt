package com.kimsh5725.studyreward

/**
 * 용돈 요청 목록 리스너의 로딩 상태 (v0.10.210, 2027-01-01).
 *
 * 버그: 자녀에게 용돈 요청이 없으면 첫 스냅샷이 빈 목록이라
 * 요청 id/status 키가 "" → ""로 그대로여서 재렌더를 건너뛰었고,
 * 부모 홈·아이 화면 미리보기 카드가 "불러오는 중…"에 멈춰 있었다.
 * 리스너가 시작하지 못하거나 오류가 나도 같은 자리에 멈췄다.
 *
 * [withSnapshot]/[withError]가 리스너 이벤트 하나를 접어 넣고
 * 화면을 다시 그려야 하는지 돌려준다:
 *  - 첫 완료는 빈 목록이어도 항상 재렌더(로딩 문구 해제)
 *  - 요청 키가 바뀌면 재렌더
 *  - 오류는 처음/문구가 바뀔 때 한 번만 재렌더(같은 오류 반복으로
 *    화면이 계속 다시 그려지지 않게)
 *
 * Android·Firebase에 의존하지 않는 순수 상태라 단위 테스트로
 * 첫 빈 목록·오류 재렌더를 검증한다.
 */
internal data class AllowanceLoadState(
    /** 요청 id:status 를 이어 붙인 키(빈 목록이면 ""). */
    val requestKey: String = "",
    /** 첫 스냅샷 또는 첫 오류로 로딩이 끝났는지. */
    val loaded: Boolean = false,
    val errorMessage: String? = null,
) {
    val failed: Boolean get() = errorMessage != null

    /** 성공 스냅샷(빈 목록 포함)을 반영하고 (새 상태, 재렌더 필요)를 돌려준다. */
    fun withSnapshot(key: String): Pair<AllowanceLoadState, Boolean> {
        val next = copy(requestKey = key, loaded = true, errorMessage = null)
        return next to (next != this)
    }

    /** 리스너 시작 실패·스냅샷 오류를 반영한다. */
    fun withError(message: String): Pair<AllowanceLoadState, Boolean> {
        val safe = message.ifBlank { "용돈 요청 내역을 불러오지 못했어요." }
        val next = copy(loaded = true, errorMessage = safe)
        return next to (next != this)
    }
}
