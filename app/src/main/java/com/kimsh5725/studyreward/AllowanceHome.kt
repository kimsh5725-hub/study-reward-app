package com.kimsh5725.studyreward

import android.app.AlertDialog
import android.graphics.Color
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import com.kimsh5725.studyreward.domain.AllowancePayout
import com.kimsh5725.studyreward.domain.ChildProfile
import com.kimsh5725.studyreward.domain.Screen
import com.kimsh5725.studyreward.sync.FamilyAuth
import com.kimsh5725.studyreward.sync.FirebaseSync
import com.kimsh5725.studyreward.sync.TimeRequests

// 용돈 주세요/정산 자녀 홈 UI (2026-12-30). MainActivity 512KB
// 푸시 제한 때문에 확장 함수로 분리했다.

/** Child: 용돈 요청 상태(pending/정산 합산)를 홈 카드에 반영. */
internal fun MainActivity.ensureAllowanceListener(childId: String) {
    // Swipe preview peek must not swap the listener (Gemini edge 1):
    // cancelling the peek would drop the live child's requests.
    if (swipePreviewRendering) return
    if (allowanceListener != null && allowanceListenerChildId == childId) return
    allowanceListener?.remove()
    allowanceListenerChildId = childId
    // Keep the previous child's list out of this child's card, but
    // restore this child's cached list so settled stays deducted.
    allowanceRequests = allowanceCacheByChild[childId] ?: emptyList()
    allowanceListener = TimeRequests.listenAllowance(this, childId) { requests ->
        val key = requests.joinToString(",") { it.id + ":" + it.status }
        val oldKey = allowanceRequests.joinToString(",") { it.id + ":" + it.status }
        allowanceRequests = requests
        allowanceCacheByChild[childId] = requests
        allowanceLoadedChildIds.add(childId)
        if (key != oldKey && allowanceListenerChildId == childId) {
            when {
                screen == Screen.CHILD_HOME -> showChildHome()
                screen == Screen.PARENT_HOME -> showParentHome()
                else -> Unit
            }
        }
    }
}

/** 자녀 홈 현재 용돈 카드 + 용돈 주세요(5천원 이상, pending 없을 때). */
internal fun MainActivity.allowanceHomeCard(child: ChildProfile): LinearLayout {
    val settled = AllowancePayout.settledWon(
        allowanceRequests
            .filter { it.status == TimeRequests.STATUS_GRANTED }
            .map { it.requestedAmount },
    )
    val balance = AllowancePayout.balanceWon(
        loadStudyHistory().allowanceBalanceWon(child.id), settled,
    )
    val pending = allowanceRequests.firstOrNull { it.isPending }
    val card = homeCard()
    card.addView(
        text("현재 용돈", 14f, MainActivity.COLOR_MUTED, bold = true).withBottomMargin(2),
    )
    card.addView(
        text(
            "${"%,d".format(balance)}원", 24f, MainActivity.COLOR_INK, bold = true,
        ).withBottomMargin(8),
    )
    when {
        pending != null -> card.addView(
            text(
                "용돈 ${"%,d".format(pending.requestedAmount)}원 요청 중 · " +
                    "${com.kimsh5725.studyreward.domain.MessageRecipient.label(pending.recipient)}께 보냈어요",
                14f, MainActivity.COLOR_MUTED,
            ),
        )
        AllowancePayout.canRequest(balance, hasPending = false) ->
            card.addView(
                primaryButton("용돈 주세요") {
                    allowanceRequestDialog(child, balance)
                },
            )
        else -> card.addView(
            text(
                "5,000원 이상 모이면 용돈을 요청할 수 있어요.",
                14f, MainActivity.COLOR_MUTED,
            ),
        )
    }
    return card
}

/** 용돈 주세요: 엄마/아빠/둘 다 선택 후 요청 스냅샷 전송. */
internal fun MainActivity.allowanceRequestDialog(child: ChildProfile, balanceWon: Int) {
    val deviceId = FamilyAuth.pairedDeviceId(this)
    if (deviceId == null || FirebaseSync.familyId(this) == null) {
        Toast.makeText(
            this,
            "아직 부모님과 연결되지 않았어요. 먼저 부모와 연결하기(페어링)를 끝내 주세요.",
            Toast.LENGTH_LONG,
        ).show()
        return
    }
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), 0)
    }
    form.addView(
        text(
            "현재 용돈 ${"%,d".format(balanceWon)}원을 요청해요. 누구에게 보낼까요?",
            14f, MainActivity.COLOR_MUTED,
        ).withBottomMargin(6),
    )
    var recipient =
        com.kimsh5725.studyreward.domain.MessageRecipient.BOTH
    val recipientRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    val recipientButtons = mutableMapOf<String, Button>()
    fun renderRecipient() {
        for ((value, button) in recipientButtons) {
            val selected = value == recipient
            button.setTextColor(
                if (selected) Color.WHITE else MainActivity.COLOR_PRIMARY,
            )
            button.background = ripple(
                if (selected) MainActivity.COLOR_PRIMARY else MainActivity.COLOR_SELECTED_BG,
                null, 14,
            )
        }
    }
    val recipientOptions = listOf(
        com.kimsh5725.studyreward.domain.MessageRecipient.MOM to "엄마",
        com.kimsh5725.studyreward.domain.MessageRecipient.DAD to "아빠",
        com.kimsh5725.studyreward.domain.MessageRecipient.BOTH to "둘 다",
    )
    for ((index, option) in recipientOptions.withIndex()) {
        if (index > 0) recipientRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), 1)
        })
        val button = secondaryButton(option.second) {
            recipient = option.first
            renderRecipient()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
        }
        recipientButtons[option.first] = button
        recipientRow.addView(button)
    }
    renderRecipient()
    form.addView(recipientRow.withBottomMargin(12))
    val boundChildIds = FamilyAuth.pairedChildIds(this)
    val sendChildId = if (boundChildIds.isEmpty() || child.id in boundChildIds) {
        child.id
    } else {
        boundChildIds.first()
    }
    AlertDialog.Builder(this, R.style.DapulgoDialog)
        .setTitle("용돈 주세요")
        .setView(form)
        .setPositiveButton("요청하기") { _, _ ->
            TimeRequests.sendAllowance(
                this, sendChildId, child.name, deviceId,
                balanceWon, recipient,
            ) { result ->
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                if (result.ok && screen == Screen.CHILD_HOME) showChildHome()
            }
        }
        .setNegativeButton("취소", null).show()
}

/**
 * 부모 홈·아이 화면 미리보기용 읽기 전용 용돈 카드
 * (2026-12-30 사용자: 부모 홈에서 자녀 용돈이 안 보임).
 * 자녀 홈 카드와 같은 계산(동기화된 적립 합계 − 정산 완료액)을
 * 쓰고, 요청 버튼은 자녀 기기 카드에만 둔다. 정산 합산은
 * 수신자(엄마/아빠) 필터가 없는 listenAllowance 기준이라
 * 다른 부모에게 보낸 요청의 정산도 빠지지 않는다.
 */
internal fun MainActivity.parentAllowanceCard(child: ChildProfile): LinearLayout {
    if (!swipePreviewRendering) ensureAllowanceListener(child.id)
    // Gemini edge 2: before this child's first snapshot, settled is
    // unknown — show loading instead of the pre-settlement total.
    val loaded = child.id in allowanceLoadedChildIds ||
        allowanceCacheByChild.containsKey(child.id)
    val requests = when {
        allowanceListenerChildId == child.id -> allowanceRequests
        else -> allowanceCacheByChild[child.id] ?: emptyList()
    }
    val history = loadStudyHistory()
    val settled = AllowancePayout.settledWon(
        requests
            .filter { it.status == TimeRequests.STATUS_GRANTED }
            .map { it.requestedAmount },
    )
    val balance = AllowancePayout.balanceWon(
        history.allowanceBalanceWon(child.id), settled,
    )
    val todayWon = history.allowanceAccruedOn(child.id, todayKey())
    val pending = requests.firstOrNull { it.isPending }
    val card = homeCard()
    val head = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
    }
    head.addView(
        text("현재 용돈", 16f, MainActivity.COLOR_INK, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            maxLines = 1
        },
    )
    head.addView(
        text(
            if (loaded) "${"%,d".format(balance)}원" else "불러오는 중…", 20f,
            MainActivity.COLOR_PRIMARY_DARK, bold = true,
        ).apply { maxLines = 1 },
    )
    card.addView(head.withBottomMargin(6))
    val detail = when {
        !loaded -> "정산 내역을 불러오고 있어요."
        pending != null ->
            "용돈 ${"%,d".format(pending.requestedAmount)}원 요청 중 · " +
                "${com.kimsh5725.studyreward.domain.MessageRecipient.label(pending.recipient)}께 보냈어요"
        !loadAllowanceSettings(child.id).enabled && balance == 0 ->
            "용돈 적립이 꺼져 있어요. 보상 설정에서 켤 수 있어요."
        else ->
            "오늘 +${"%,d".format(todayWon)}원 적립" +
                if (settled > 0) {
                    " · 지금까지 정산 ${"%,d".format(settled)}원"
                } else {
                    ""
                }
    }
    card.addView(text(detail, 14f, MainActivity.COLOR_MUTED))
    return card
}