package com.kimsh5725.studyreward.domain

/**
 * Reward settings owned by the parent (2026-12-23).
 *
 * Which reward mode applies is itself a parent-mode setting: the parent
 * picks exactly one of the three modes (per-point, threshold, score
 * bands, mixed-longest) and can switch at any time.
 * The app never hard-codes the mode, and the child cannot change it
 * (enforced by only exposing this from parent mode).
 *
 * All modes' values are kept when switching, so going back does not
 * require re-entering them; only the selected mode's values are used.
 * A change applies from the next scoring onward — already-granted
 * rewards are never recalculated.
 */
data class ParentRewardSettings(
    val mode: RewardCalculator.RewardMode = RewardCalculator.RewardMode.PER_POINT,
    val minutesPerPoint: Double? = null,
    val thresholdScore: Int? = null,
    val thresholdMinutes: Int? = null,
    val scoreBands: List<RewardCalculator.ScoreBand> = emptyList(),
    val capMinutesPerAttempt: Int? = null,
    val capMinutesPerDay: Int? = null,
    /** 100점 스페셜 보너스 (v0.10.5): first-pass all-correct only. */
    val perfectBonusEnabled: Boolean = true,
    val perfectBonusMinutes: Int = 10,
    val perfectBonusWon: Int = 0,
    /** True: bonus is paid on top of the caps; false: inside them. */
    val perfectBonusCapExempt: Boolean = false,
) {
    init {
        require(minutesPerPoint == null || minutesPerPoint >= 0.0) {
            "minutesPerPoint must be >= 0"
        }
        require(thresholdScore == null || thresholdScore >= 0) {
            "thresholdScore must be >= 0"
        }
        require(thresholdMinutes == null || thresholdMinutes >= 0) {
            "thresholdMinutes must be >= 0"
        }
        require(capMinutesPerAttempt == null || capMinutesPerAttempt >= 0) {
            "capMinutesPerAttempt must be >= 0"
        }
        require(capMinutesPerDay == null || capMinutesPerDay >= 0) {
            "capMinutesPerDay must be >= 0"
        }
        require(perfectBonusMinutes >= 0) { "perfectBonusMinutes must be >= 0" }
        require(perfectBonusWon >= 0) { "perfectBonusWon must be >= 0" }
    }

    data class Breakdown(
        val baseMinutes: Int,
        val perfectBonusMinutes: Int,
        val perfectAchieved: Boolean,
        /** 공부 문제 보너스 중 상한 안에서 실제 지급되는 분. */
        val studyProblemMinutes: Int = 0,
    ) {
        val totalMinutes: Int
            get() = baseMinutes + perfectBonusMinutes + studyProblemMinutes
    }

    /** First attempt all correct; retry fixes never earn the bonus. */
    fun perfectAchieved(firstCorrect: Int, totalQuestions: Int): Boolean =
        perfectBonusEnabled && totalQuestions > 0 && firstCorrect == totalQuestions

    /**
     * Base reward plus the perfect bonus. Caps bound the base first;
     * the bonus is then added in full only when [perfectBonusCapExempt],
     * otherwise the caps bound base+bonus together.
     */
    fun breakdown(
        score: Int,
        alreadyEarnedTodayMinutes: Int = 0,
        firstCorrect: Int = 0,
        totalQuestions: Int = 0,
        studyProblemMinutes: Int = 0,
    ): Breakdown {
        val achieved = perfectAchieved(firstCorrect, totalQuestions)
        val bonus = if (achieved) perfectBonusMinutes else 0
        val problemBonus = studyProblemMinutes.coerceAtLeast(0)
        val base = earnedMinutes(score, alreadyEarnedTodayMinutes)
        // 공부 문제 보너스는 반복 풀이로 무한히 쌓이지 않게 항상
        // 1회·하루 상한 안에서 지급한다. 스페셜 보너스만 부모가
        // 상한 초과 지급을 켰을 때 상한 위에 얹힌다.
        val insideCap = problemBonus +
            if (perfectBonusCapExempt) 0 else bonus
        if (insideCap == 0) {
            return Breakdown(base, bonus, achieved)
        }
        val cappedTotal = earnedMinutes(
            score, alreadyEarnedTodayMinutes, extraMinutes = insideCap,
        )
        val basePart = minOf(base, cappedTotal)
        val remaining = (cappedTotal - basePart).coerceAtLeast(0)
        val perfectPart = if (perfectBonusCapExempt) {
            bonus
        } else {
            minOf(bonus, remaining)
        }
        val problemPart = if (perfectBonusCapExempt) {
            remaining
        } else {
            (remaining - perfectPart).coerceAtLeast(0)
        }
        return Breakdown(
            baseMinutes = basePart,
            perfectBonusMinutes = perfectPart,
            perfectAchieved = achieved,
            studyProblemMinutes = minOf(problemBonus, problemPart),
        )
    }

    /** (0, largest) minutes one attempt can earn today: 0점 is 0분 (user 2026-12-25). */
    fun expectedRangeMinutes(
        alreadyEarnedTodayMinutes: Int = 0,
        studyProblemMinutes: Int = 0,
    ): Pair<Int, Int> {
        val values = (0..100).map { earnedMinutes(it, alreadyEarnedTodayMinutes) }
        val perfect = breakdown(
            score = 100,
            alreadyEarnedTodayMinutes = alreadyEarnedTodayMinutes,
            firstCorrect = 1, totalQuestions = 1,
            studyProblemMinutes = studyProblemMinutes,
        ).totalMinutes
        val max = maxOf(values.maxOrNull() ?: 0, perfect)
        return 0 to max
    }

    /**
     * One-line reward summary for the child home (v0.10.32). Uses the
     * live parent-set numbers, so a settings change shows at once.
     */
    fun policySummary(
        alreadyEarnedTodayMinutes: Int = 0,
        studyProblemMinutes: Int = 0,
    ): String {
        // The perfect bonus defaults on, so an unset base mode still
        // has a positive range max; judge "unset" by the mode itself.
        val configured = when (mode) {
            RewardCalculator.RewardMode.PER_POINT ->
                (minutesPerPoint ?: 0.0) > 0.0
            RewardCalculator.RewardMode.THRESHOLD ->
                thresholdScore != null && (thresholdMinutes ?: 0) > 0
            RewardCalculator.RewardMode.SCORE_BANDS ->
                scoreBands.any { it.minutes > 0 }
        }
        if (!configured && studyProblemMinutes <= 0) {
            return "보상 규칙이 아직 설정되지 않았어요"
        }
        val (min, max) = expectedRangeMinutes(
            alreadyEarnedTodayMinutes, studyProblemMinutes,
        )
        return when {
            max <= 0 -> "보상 규칙이 아직 설정되지 않았어요"
            min == max -> "다 풀면 +${max}분 받아요"
            else -> "다 풀면 +${min}~${max}분 받아요"
        }
    }

    /**
     * Child-facing reward policy lines for the pre-quiz guide screen
     * (v0.10.32). Every number comes from the parent's current
     * settings; nothing is hard-coded here.
     */
    fun policyLines(
        questionsPerRun: Int,
        alreadyEarnedTodayMinutes: Int = 0,
        studyBonus: StudyBonusSettings = StudyBonusSettings(),
    ): List<String> {
        val lines = mutableListOf<String>()
        lines.add("문제 ${questionsPerRun}개를 풀어요.")
        val unset = "보상 규칙이 아직 설정되지 않았어요. " +
            "부모님이 설정하면 시간이 쌓여요."
        when (mode) {
            RewardCalculator.RewardMode.PER_POINT -> {
                val perPoint = minutesPerPoint
                if (perPoint == null || perPoint <= 0.0) {
                    lines.add(unset)
                } else {
                    lines.add("1점마다 약 ${formatNumber(perPoint)}분씩 받아요.")
                    lines.add(
                        "100점이면 +${earnedMinutes(100, alreadyEarnedTodayMinutes)}분이에요.",
                    )
                }
            }
            RewardCalculator.RewardMode.THRESHOLD -> {
                val score = thresholdScore
                val minutes = thresholdMinutes
                if (score == null || minutes == null || minutes <= 0) {
                    lines.add(unset)
                } else {
                    lines.add(
                        "${score}점 이상이면 +${minutes}분, " +
                            "${score}점보다 낮으면 0분이에요.",
                    )
                }
            }
            RewardCalculator.RewardMode.SCORE_BANDS -> {
                if (scoreBands.isEmpty()) {
                    lines.add(unset)
                } else {
                    scoreBands.sortedByDescending { it.minScore }.forEach { band ->
                        lines.add("${band.minScore}점 이상이면 +${band.minutes}분이에요.")
                    }
                }
            }
        }
        capMinutesPerAttempt?.let {
            lines.add("한 번에 최대 +${it}분까지 받아요.")
        }
        capMinutesPerDay?.let {
            lines.add(
                "오늘은 최대 +${it}분까지 받을 수 있고, " +
                    "이미 +${alreadyEarnedTodayMinutes}분 받았어요.",
            )
        }
        if (perfectBonusEnabled && perfectBonusMinutes > 0) {
            val won = if (perfectBonusWon > 0) {
                "과 용돈 ${"%,d".format(perfectBonusWon)}원"
            } else {
                ""
            }
            lines.add(
                "처음에 전부 맞히면 스페셜 +${perfectBonusMinutes}분${won}을 더 받아요.",
            )
        }
        if (studyBonus.problemMinutes > 0) {
            lines.add(
                "공부 문제 보너스로 점수를 받아 제출할 때마다 " +
                    "+${studyBonus.problemMinutes}분이 더 붙어요.",
            )
        }
        if (studyBonus.completionMinutes > 0) {
            lines.add(
                "공부하기를 끝까지 마치면 공부 완료 보상 " +
                    "+${studyBonus.completionMinutes}분을 받아요. " +
                    "같은 공부는 처음 마칠 때만 받아요.",
            )
        }
        lines.add("틀린 문제는 다시 풀어 맞히면 절반 점수로 인정돼요.")
        return lines
    }

    private fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) {
            value.toLong().toString()
        } else {
            String.format(java.util.Locale.KOREAN, "%.1f", value)
        }

    /** Parent switches the active mode; both modes' values are preserved. */
    fun withMode(newMode: RewardCalculator.RewardMode): ParentRewardSettings =
        copy(mode = newMode)

    /**
     * Minutes earned for one attempt under the currently selected mode.
     * The retry 50% rule must already be reflected in [score].
     * [alreadyEarnedTodayMinutes] is applied against the daily cap.
     */
    fun earnedMinutes(
        score: Int,
        alreadyEarnedTodayMinutes: Int = 0,
        extraMinutes: Int = 0,
    ): Int {
        require(alreadyEarnedTodayMinutes >= 0) {
            "alreadyEarnedTodayMinutes must be >= 0"
        }
        val earned = extraMinutes + RewardCalculator.earnedMinutesForScore(
            score = score,
            mode = mode,
            minutesPerPoint = minutesPerPoint,
            thresholdScore = thresholdScore,
            thresholdMinutes = thresholdMinutes,
            scoreBands = scoreBands,
            capMinutes = capMinutesPerAttempt?.let {
                (it - extraMinutes).coerceAtLeast(0)
            },
        )
        val dailyRemaining = capMinutesPerDay?.let {
            maxOf(0, it - alreadyEarnedTodayMinutes)
        }
        return if (dailyRemaining == null) earned else minOf(earned, dailyRemaining)
    }
}