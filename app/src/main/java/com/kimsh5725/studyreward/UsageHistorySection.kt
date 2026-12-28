package com.kimsh5725.studyreward

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.kimsh5725.studyreward.domain.AppUsage
import com.kimsh5725.studyreward.domain.DeviceAppPolicy
import com.kimsh5725.studyreward.domain.FamilyAdminState
import com.kimsh5725.studyreward.domain.RecordFilter
import com.kimsh5725.studyreward.domain.UsageSessions
import com.kimsh5725.studyreward.guard.UsageMeter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 기록 탭 요약 + 앱·사용 세션 본문 (2026-12-27 사용자 요청).
 * MainActivity가 푸시 파일 크기 제한에 닿아 확장 함수로 분리했다.
 *
 * 앱·사용 탭은 1분씩 쌓인 SPEND 행 대신 사용 델타를 세션으로
 * 묶어 보여준다. 델타에는 앱과 구간이 있어 기본시간으로 쓴
 * 구간까지 포함되고, 총합·세션·앱별 내역이 서로 맞아떨어진다.
 * 맨 위 총 사용 기록 카드를 누르면 전체 앱별 이력이, 세션을
 * 누르면 그 세션의 앱별 내역이 펼쳐진다.
 */
internal fun MainActivity.addHistorySummary(
    layout: LinearLayout,
    family: FamilyAdminState,
    childId: String,
    day: String,
    showAll: Boolean,
    activeFilter: RecordFilter,
    earnedMin: Int,
    usedMin: Int,
    quizCount: Int,
) {
    val usageDeltas = if (activeFilter == RecordFilter.USAGE) {
        UsageMeter.snapshot(this).wallet.deltas.filter {
            it.childId == childId && (showAll || it.dayKey == day)
        }
    } else {
        emptyList()
    }
    val sessions = UsageSessions.sessions(usageDeltas)
    val totalSec = UsageSessions.totalSec(usageDeltas)
    val apps = UsageSessions.appTotals(usageDeltas)
    // 요약 줄: 박스 없이 글자 3열 + 얇은 세로 구분선.
    layout.addView(
        infoColumns(
            if (activeFilter == RecordFilter.USAGE) {
                listOf(
                    "총 사용" to AppUsage.durationLabel(totalSec),
                    "세션" to "${sessions.size}회",
                    "앱" to "${apps.size}개",
                )
            } else {
                listOf(
                    "받은 시간" to "+${earnedMin}분",
                    "사용·벌점" to "-${usedMin}분",
                    "학습·풀이" to "${quizCount}회",
                )
            },
        ),
    )
    layout.addView(dividerView())
    if (activeFilter == RecordFilter.USAGE) {
        addUsageSessionSection(
            layout, family, childId, day, showAll, sessions, totalSec, apps,
        )
    }
}

/** 앱 이름이 늦게 도착하면 패키지명 대신 이름으로 다시 그린다. */
internal fun MainActivity.redrawUsageHistoryIfLabelsChanged(
    prev: DeviceAppPolicy?,
    policy: DeviceAppPolicy,
) {
    if (prev?.usageLabels() != policy.usageLabels() &&
        navTab == "history" &&
        historyFilter == RecordFilter.USAGE &&
        historyChildId.isNotBlank()
    ) {
        showChildHistory(
            historyChildId, historyDay, historyShowAll, historyFilter,
        )
    }
}

private fun MainActivity.addUsageSessionSection(
    layout: LinearLayout,
    family: FamilyAdminState,
    childId: String,
    day: String,
    showAll: Boolean,
    sessions: List<UsageSessions.Session>,
    totalSec: Long,
    apps: List<UsageSessions.AppUse>,
) {
    // 앱 이름은 자녀 기기가 올린 설치 목록에서 온다. 아직 없으면
    // 패키지명으로 먼저 그리고 도착하면 다시 그린다.
    ensureParentDevicePolicyListeners(
        family.devices
            .filter { !it.revoked && childId in it.childIds }
            .map { it.id },
    )
    val labels = parentDevicePolicies.values
        .flatMap { it.usageLabels().entries }
        .associate { it.key to it.value }
    fun appLabel(pkg: String): String {
        labels[pkg]?.takeIf { it.isNotBlank() }?.let { return it }
        if (pkg.isBlank()) return "알 수 없는 앱"
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
                .ifBlank { pkg }
        } catch (e: Exception) {
            pkg
        }
    }
    fun appRows(parent: LinearLayout, uses: List<UsageSessions.AppUse>) {
        if (uses.isEmpty()) {
            parent.addView(
                text("앱별 기록이 없어요.", 14f, MainActivity.COLOR_MUTED)
                    .withBottomMargin(6),
            )
            return
        }
        for (use in uses) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(5), dp(4), dp(5))
            }
            row.addView(
                text(appLabel(use.packageName), 15f, MainActivity.COLOR_INK)
                    .apply {
                        maxLines = 1
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    },
            )
            row.addView(
                text(
                    AppUsage.durationLabel(use.seconds),
                    15f, MainActivity.COLOR_MUTED,
                ),
            )
            parent.addView(row)
        }
    }
    val title = when {
        showAll -> "전체 총 사용 기록"
        day == todayKey() -> "오늘 총 사용 기록"
        else -> "$day 총 사용 기록"
    }
    val totalCard = homeCard()
    val totalHead = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val totalTexts = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }
    totalTexts.addView(
        text(title, 15f, MainActivity.COLOR_MUTED, bold = true)
            .withBottomMargin(4),
    )
    totalTexts.addView(
        text(
            "총 " + AppUsage.durationLabel(totalSec),
            24f, MainActivity.COLOR_INK, bold = true,
        ),
    )
    totalHead.addView(totalTexts)
    val totalChevron =
        text("앱별 보기 ›", 14f, MainActivity.COLOR_PRIMARY, bold = true)
    totalHead.addView(totalChevron)
    totalCard.addView(totalHead)
    val totalDetail = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setPadding(0, dp(8), 0, 0)
    }
    appRows(totalDetail, apps)
    if (showAll) {
        totalDetail.addView(
            text(
                "동기화된 최근 사용 기록 기준이에요.",
                13f, MainActivity.COLOR_MUTED,
            ).withBottomMargin(4),
        )
    }
    totalCard.addView(totalDetail)
    totalCard.setOnClickListener {
        val open = totalDetail.visibility != View.VISIBLE
        totalDetail.visibility = if (open) View.VISIBLE else View.GONE
        totalChevron.text = if (open) "접기 ‹" else "앱별 보기 ›"
    }
    layout.addView(totalCard)
    layout.addView(sectionLabel("최근 세션 기록"))
    if (sessions.isEmpty()) {
        layout.addView(
            text(
                "아직 사용 세션이 없어요. 자녀가 앱을 쓰면 " +
                    "여기 세션으로 묶여 쌓여요.",
                15f, MainActivity.COLOR_MUTED,
            ).withBottomMargin(8),
        )
        return
    }
    val dateFmt = SimpleDateFormat("MM/dd", Locale.KOREAN)
    val timeFmt = SimpleDateFormat("HH:mm", Locale.KOREAN)
    for (session in sessions.take(30)) {
        val sameDate = dateFmt.format(Date(session.startMs)) ==
            dateFmt.format(Date(session.endMs))
        val range = if (sameDate) {
            dateFmt.format(Date(session.startMs)) + " " +
                timeFmt.format(Date(session.startMs)) + "~" +
                timeFmt.format(Date(session.endMs))
        } else {
            dateFmt.format(Date(session.startMs)) + " " +
                timeFmt.format(Date(session.startMs)) + " ~ " +
                dateFmt.format(Date(session.endMs)) + " " +
                timeFmt.format(Date(session.endMs))
        }
        val row = plainSection()
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            statusPill(
                "사용 세션",
                MainActivity.COLOR_PINK_BG, MainActivity.COLOR_DANGER,
            ),
        )
        head.addView(
            text(
                "총 " + AppUsage.durationLabel(session.totalSec),
                18f, MainActivity.COLOR_INK, bold = true,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                gravity = Gravity.END
            },
        )
        row.addView(head)
        val detailLine = text(
            range + " · 앱 ${session.apps.size}개 · 눌러서 앱별 보기",
            14f, MainActivity.COLOR_MUTED,
        ).withBottomMargin(6)
        row.addView(detailLine)
        val detail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        appRows(detail, session.apps)
        row.addView(detail)
        row.setOnClickListener {
            val open = detail.visibility != View.VISIBLE
            detail.visibility = if (open) View.VISIBLE else View.GONE
            detailLine.text = range + " · 앱 ${session.apps.size}개" +
                if (open) " · 접기" else " · 눌러서 앱별 보기"
        }
        layout.addView(row)
        layout.addView(dividerView())
    }
}

/**
 * #204: 연속된 1분 사용(SPEND) 원장 행들을 한 구간 카드로.
 * 원장은 그대로 두고 표시만 시간 범위·합계로 합친다. 앱별
 * 세션(델타 기준)과 달리 이 카드는 원장 차감분 기준이라,
 * 델타가 없는 날짜에도 사용 구간이 보인다.
 */
internal fun MainActivity.spendRangeRow(
    range: UsageSessions.SpendRange,
): LinearLayout {
    val dateFmt = SimpleDateFormat("MM/dd", Locale.KOREAN)
    val timeFmt = SimpleDateFormat("HH:mm", Locale.KOREAN)
    val sameDate = dateFmt.format(Date(range.startMs)) ==
        dateFmt.format(Date(range.endMs))
    val rangeText = if (sameDate) {
        dateFmt.format(Date(range.startMs)) + " " +
            timeFmt.format(Date(range.startMs)) + "~" +
            timeFmt.format(Date(range.endMs))
    } else {
        dateFmt.format(Date(range.startMs)) + " " +
            timeFmt.format(Date(range.startMs)) + " ~ " +
            dateFmt.format(Date(range.endMs)) + " " +
            timeFmt.format(Date(range.endMs))
    }
    val row = plainSection()
    val rowTop = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    rowTop.addView(
        statusPill(
            "사용", MainActivity.COLOR_PINK_BG,
            MainActivity.COLOR_DANGER,
        ),
    )
    rowTop.addView(
        text(
            "-${range.totalMinutes}분", 18f,
            MainActivity.COLOR_INK, bold = true,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            gravity = Gravity.END
        },
    )
    row.addView(rowTop)
    row.addView(
        text(
            rangeText + " · 연속 사용 ${range.totalMinutes}분",
            14f, MainActivity.COLOR_MUTED,
        ).withBottomMargin(6),
    )
    return row
}
