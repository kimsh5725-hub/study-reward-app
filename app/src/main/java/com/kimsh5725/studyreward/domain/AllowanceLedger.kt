package com.kimsh5725.studyreward.domain

/**
 * Allowance ledger with mutual-confirmation settlement (2026-12-23).
 *
 * Parent and child can both view the accrued balance and its history.
 * Settlement (정산) happens only when BOTH parent and child agree:
 * the full current balance is settled at once, the balance resets to
 * zero, and every accrual/settlement entry stays in the record —
 * resetting the balance never deletes history. Neither side can
 * settle alone, and entries are append-only (no retroactive edits).
 *
 * Pure in-memory model; persistence and the confirmation UI (parent
 * authentication, child confirmation) live outside this class.
 */
data class AllowanceLedger(
    val entries: List<Entry> = emptyList(),
) {
    sealed interface Entry {
        val won: Int

        /** Allowance accrued from one scored attempt. */
        data class Accrual(override val won: Int) : Entry {
            init {
                require(won >= 0) { "accrual won must be >= 0" }
            }
        }

        /** Full-balance settlement confirmed by both parent and child. */
        data class Settlement(override val won: Int) : Entry {
            init {
                require(won > 0) { "settlement won must be > 0" }
            }
        }
    }

    /** Current unsettled balance; never negative by construction. */
    val balanceWon: Int
        get() = entries.sumOf {
            when (it) {
                is Entry.Accrual -> it.won
                is Entry.Settlement -> -it.won
            }
        }

    /** Append an accrual; zero accruals are not recorded. */
    fun accrue(won: Int): AllowanceLedger {
        require(won >= 0) { "won must be >= 0" }
        return if (won == 0) this else copy(entries = entries + Entry.Accrual(won))
    }

    /**
     * Settle the full balance. Returns null (no change) unless both
     * [parentConfirmed] and [childConfirmed] are true and there is a
     * positive balance to settle. On success the balance resets to 0
     * and the settlement is appended to the preserved history.
     */
    fun settle(parentConfirmed: Boolean, childConfirmed: Boolean): AllowanceLedger? {
        if (!parentConfirmed || !childConfirmed) return null
        val balance = balanceWon
        if (balance <= 0) return null
        return copy(entries = entries + Entry.Settlement(balance))
    }
}

/**
 * 용돈 주세요/정산 정책 (2026-12-30 사용자 요청).
 * 요청 시점 잔액(requestedAmount) 스냅샷만 차감하므로 요청~정산
 * 사이 추가 적립은 잔액에 남는다. 정산 기록은 timeRequests의
 * granted allowance 요청이 원본이다(결정적 상태 전이로 멱등).
 */
object AllowancePayout {
    const val MIN_REQUEST_WON = 5_000

    fun balanceWon(accruedWon: Int, settledWon: Int): Int =
        (accruedWon - settledWon).coerceAtLeast(0)

    fun settledWon(requestedAmounts: List<Int>): Int =
        requestedAmounts.filter { it > 0 }.sum()

    fun canRequest(balanceWon: Int, hasPending: Boolean): Boolean =
        balanceWon >= MIN_REQUEST_WON && !hasPending
}
