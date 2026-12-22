package com.kimsh5725.studyreward.domain

import java.time.LocalDate

/**
 * Once-a-day challenge problem (2026-12-23 user concept).
 *
 * Separate from the repeatable lock-screen problem sets: exactly one
 * challenge per calendar day, pitched [DIFFICULTY_BOOST_LEVELS] levels
 * above the child's current difficulty, paying a large bonus on
 * success. Whether the challenge is on and how large the bonus is
 * (bonus minutes and/or bonus won) are parent-mode settings; the
 * child cannot change them, and an unentered bonus pays nothing.
 * Whether the bonus counts toward the parent's daily caps or is paid
 * on top of them is also a parent-mode choice (confirmed by the user
 * 2026-12-23); the default pays it on top of the caps (user decision
 * 2026-12-23: "기본은 상한별도로").
 *
 * This is pure calculation only. Persisting the day's attempt and
 * crediting the reward ledger happen outside this class; the attempt
 * date must be recorded when the challenge is presented so closing
 * the app mid-challenge cannot mint a second attempt.
 */
data class DailyChallengeSettings(
    val enabled: Boolean = true,
    val bonusMinutes: Int? = null,
    val bonusWon: Int? = null,
    val capMode: CapMode = CapMode.SEPARATE_FROM_DAILY_CAP,
) {
    /** How the bonus interacts with the parent's daily caps. */
    enum class CapMode {
        /** Bonus is trimmed to whatever daily cap remains. */
        WITHIN_DAILY_CAP,

        /** Bonus is paid in full on top of the daily caps. */
        SEPARATE_FROM_DAILY_CAP,
    }
    /** Bonus paid on success; zero fields mean that axis pays nothing. */
    data class Reward(val minutes: Int, val won: Int)

    /** One day's challenge attempt, as persisted by the caller. */
    data class Attempt(val date: LocalDate, val succeeded: Boolean)

    init {
        require(bonusMinutes == null || bonusMinutes >= 0) {
            "bonusMinutes must be >= 0"
        }
        require(bonusWon == null || bonusWon >= 0) { "bonusWon must be >= 0" }
    }

    /** Challenge difficulty: current level +2, clamped to [maxLevel]. */
    fun challengeLevel(currentLevel: Int, maxLevel: Int): Int {
        require(currentLevel >= 0) { "currentLevel must be >= 0" }
        require(maxLevel >= currentLevel) { "maxLevel must be >= currentLevel" }
        return minOf(maxLevel, currentLevel + DIFFICULTY_BOOST_LEVELS)
    }

    /**
     * True only when enabled and no challenge was attempted on [today]
     * yet. A failed attempt still consumes the day (one shot per day,
     * confirmed by the user 2026-12-23); retry comes the next day.
     */
    fun canAttempt(today: LocalDate, lastAttempt: Attempt?): Boolean =
        enabled && lastAttempt?.date != today

    /** Large bonus on success, nothing on failure or while disabled. */
    fun rewardFor(succeeded: Boolean): Reward =
        if (enabled && succeeded) {
            Reward(minutes = bonusMinutes ?: 0, won = bonusWon ?: 0)
        } else {
            Reward(minutes = 0, won = 0)
        }

    /**
     * Bonus actually payable given what was already granted today.
     *
     * In [CapMode.WITHIN_DAILY_CAP] each axis is trimmed to the
     * remaining daily cap (a null cap means that axis is uncapped);
     * in [CapMode.SEPARATE_FROM_DAILY_CAP] the full bonus is paid
     * regardless of the caps. The mode is a parent-mode setting.
     */
    fun payableReward(
        succeeded: Boolean,
        grantedMinutesToday: Int,
        dailyCapMinutes: Int?,
        grantedWonToday: Int,
        dailyCapWon: Int?,
    ): Reward {
        require(grantedMinutesToday >= 0) { "grantedMinutesToday must be >= 0" }
        require(grantedWonToday >= 0) { "grantedWonToday must be >= 0" }
        require(dailyCapMinutes == null || dailyCapMinutes >= 0) {
            "dailyCapMinutes must be >= 0"
        }
        require(dailyCapWon == null || dailyCapWon >= 0) {
            "dailyCapWon must be >= 0"
        }
        val full = rewardFor(succeeded)
        if (capMode == CapMode.SEPARATE_FROM_DAILY_CAP) return full
        return Reward(
            minutes = trimToRemainingCap(full.minutes, grantedMinutesToday, dailyCapMinutes),
            won = trimToRemainingCap(full.won, grantedWonToday, dailyCapWon),
        )
    }

    private fun trimToRemainingCap(amount: Int, grantedToday: Int, dailyCap: Int?): Int =
        if (dailyCap == null) amount else minOf(amount, maxOf(0, dailyCap - grantedToday))

    companion object {
        /** Levels above the child's current difficulty (user concept). */
        const val DIFFICULTY_BOOST_LEVELS = 2
    }
}
