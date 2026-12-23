package com.kimsh5725.studyreward.domain

/**
 * Pure snapshot model for the home widgets (SCREEN_PLAN W01/W02,
 * 2026-12-23). Providers read the wallet through UsageMeter.snapshot
 * (so the 06:00 settlement also runs on widget refresh) and render
 * exactly this; all scoping/privacy decisions live here and are
 * unit-tested.
 */
object WidgetSnapshot {

    /** Daily question goal shown as 오늘 n/m on the child widget. */
    const val DAILY_QUESTION_GOAL = 10

    /** At or below this, the mascot switches to the hurry face. */
    const val LOW_TIME_SEC = 10 * 60

    data class ChildWidget(
        val childId: String?,
        val name: String,
        /** Null = hidden (shared device: never show personal time). */
        val remainingSec: Int?,
        val gaugePercent: Int,
        val todayQuestions: Int,
        val goalQuestions: Int,
        val lowTime: Boolean,
        /** True when tapping must go to profile select (C00) first. */
        val needsProfileSelect: Boolean,
    )

    data class ParentRow(
        val childId: String,
        val name: String,
        val colorName: String,
        val remainingSec: Int,
        val creditedTodayMinutes: Int,
        val todayQuestions: Int,
    )

    data class ParentWidget(
        val rows: List<ParentRow>,
        val overflowCount: Int,
        /** 확인 대기 건수; chip is hidden when 0. */
        val pendingCount: Int,
        /** Non-null when heartbeat is unverifiable: shown above numbers. */
        val unverifiableLabel: String?,
    )

    /**
     * Child widget state. On a shared device the personal remaining
     * time is hidden and the tap goes to profile select; otherwise the
     * active child (or the only child) is shown.
     */
    fun childWidget(
        family: FamilyAdminState,
        wallet: TimeWalletState,
        ledger: RewardLedger,
        activeChildId: String?,
        sharedDevice: Boolean,
        dayKey: String,
    ): ChildWidget {
        if (family.children.isEmpty()) {
            return ChildWidget(
                childId = null,
                name = "풀고놀이",
                remainingSec = null,
                gaugePercent = 0,
                todayQuestions = 0,
                goalQuestions = DAILY_QUESTION_GOAL,
                lowTime = false,
                needsProfileSelect = false,
            )
        }
        // Shared device: personal time stays hidden only until a child
        // explicitly picks their profile; after that the widget shows
        // that child (2026-12-23 user report: selection never reflected).
        if (sharedDevice && family.child(activeChildId ?: "") == null) {
            return ChildWidget(
                childId = null,
                name = "누구인가요?",
                remainingSec = null,
                gaugePercent = 0,
                todayQuestions = 0,
                goalQuestions = DAILY_QUESTION_GOAL,
                lowTime = false,
                needsProfileSelect = true,
            )
        }
        val child = family.child(activeChildId ?: "")
            ?: family.children.singleOrNull()
            ?: return ChildWidget(
                childId = null,
                name = "누구인가요?",
                remainingSec = null,
                gaugePercent = 0,
                todayQuestions = 0,
                goalQuestions = DAILY_QUESTION_GOAL,
                lowTime = false,
                needsProfileSelect = true,
            )
        val remaining = wallet.personalRemainingSec(
            child.id, ledger.balanceMinutes(child.id),
        )
        val walletChild = wallet.child(child.id)
        val granted = walletChild?.baseGrantedSec ?: 0
        val denominator = maxOf(granted, remaining, 1)
        val stats = ParentHomeModel.todayStats(ledger, child.id, dayKey)
        return ChildWidget(
            childId = child.id,
            name = child.name,
            remainingSec = remaining,
            gaugePercent = (remaining * 100 / denominator).coerceIn(0, 100),
            todayQuestions = stats.questions,
            goalQuestions = DAILY_QUESTION_GOAL,
            lowTime = remaining <= LOW_TIME_SEC,
            needsProfileSelect = false,
        )
    }

    /**
     * Parent widget state: at most [maxRows] child rows (fixed
     * RemoteViews rows, no collection), the rest counted as overflow.
     * [onlyChildId] pins the 2x2 variant to one child. When the
     * heartbeat is unverifiable the label outranks stale numbers.
     */
    fun parentWidget(
        family: FamilyAdminState,
        wallet: TimeWalletState,
        ledger: RewardLedger,
        dayKey: String,
        pendingCount: Int,
        heartbeatStatus: HeartbeatStatus,
        lastHeartbeatLabel: String,
        onlyChildId: String? = null,
        selectedChildIds: List<String>? = null,
        maxRows: Int = 3,
    ): ParentWidget {
        // Config selection (max 3, stored per widgetId) wins over the
        // legacy single-child pin. Deleted/unlinked ids are filtered;
        // if every selected child is gone, fall back to the first
        // children instead of rendering an empty widget.
        val children = when {
            selectedChildIds != null -> {
                val picked = selectedChildIds.distinct().mapNotNull { id ->
                    family.children.firstOrNull { it.id == id }
                }.take(maxRows)
                picked.ifEmpty { family.children.take(maxRows) }
            }
            onlyChildId != null -> {
                family.children.filter { it.id == onlyChildId }
                    .ifEmpty { family.children.take(1) }
            }
            else -> family.children
        }
        val rows = children.take(maxRows).map { child ->
            ParentRow(
                childId = child.id,
                name = child.name,
                colorName = child.colorName,
                remainingSec = wallet.personalRemainingSec(
                    child.id, ledger.balanceMinutes(child.id),
                ),
                creditedTodayMinutes = ledger.creditedOn(child.id, dayKey),
                todayQuestions = ParentHomeModel.todayStats(
                    ledger, child.id, dayKey,
                ).questions,
            )
        }
        return ParentWidget(
            rows = rows,
            overflowCount = (family.children.size - rows.size)
                .coerceAtLeast(0),
            pendingCount = pendingCount.coerceAtLeast(0),
            unverifiableLabel = if (heartbeatStatus == HeartbeatStatus.UNVERIFIABLE) {
                "확인 불가 · 마지막 확인 $lastHeartbeatLabel"
            } else {
                null
            },
        )
    }
}