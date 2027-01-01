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
    // v0.10.210: the old callback re-rendered only when the request
    // id/status key changed. An empty first snapshot (no requests)
    // kept key "" == "" so the card stayed on "불러오는 중…" forever,
    // and listener failures never reported back at all. The pure
    // AllowanceLoadState decides: first completion always renders
    // (even empty), an error renders once with a guidance line.
    var registering = true
    fun rerenderIfNeeded(changed: Boolean) {
        if (!changed || registering || allowanceListenerChildId != childId) return
        when {
            screen == Screen.CHILD_HOME -> showChildHome()
            screen == Screen.PARENT_HOME -> showParentHome()
            else -> Unit
        }
    }
    allowanceListener = TimeRequests.listenAllowance(
        this,
        childId,
        onError = { message ->
            val prev = allowanceStateOf(childId)
            val (next, changed) = prev.withError(message)
            allowanceErrorByChild[childId] = next.errorMessage ?: message
            rerenderIfNeeded(changed)
        },
    ) { requests ->
        val prev = allowanceStateOf(childId)
        val key = allowanceRequestKey(requests)
        allowanceRequests = requests
        allowanceCacheByChild[childId] = requests
        allowanceLoadedChildIds.add(childId)
        allowanceErrorByChild.remove(childId)
        val (_, changed) = prev.withSnapshot(key)
        rerenderIfNeeded(changed)
    }
    registering = false
}

internal fun allowanceRequestKey(requests: List<TimeRequests.TimeRequest>): String =
    requests.joinToString(",") { it.id + ":" + it.status }

private fun MainActivity.allowanceStateOf(childId: String): AllowanceLoadState =
    AllowanceLoadState(
        requestKey = allowanceRequestKey(allowanceCacheByChild[childId].orEmpty()),
        loaded = childId in allowanceLoadedChildIds ||
            childId in allowanceErrorByChild,
        errorMessage = allowanceErrorByChild[childId],
    )

/**
 * 자녀 홈 용돈 카드 본체. 실제 자녀 화면과 부모의 아이 화면
 * 미리보기가 이 한 벌을 공유한다(2026-12-31 사용자: 부모가
 * 보는 아이 화면은 완전 똑같이 구성할 것 — 용돈주세요 버튼이
 * 미리보기에만 빠져 있었다). 미리보기는 버튼을 눌러도 요청이
 * 나가지 않고 안내만 띄운다.
 */
private fun MainActivity.allowanceCardView(
    balanceText: String,
    pending: TimeRequests.TimeRequest?,
    canRequest: Boolean,
    notice: String? = null,
    onRequest: () -> Unit,
): LinearLayout {
    val card = homeCard()
    card.addView(
        text("현재 용돈", 14f, MainActivity.COLOR_MUTED, bold = true).withBottomMargin(2),
    )
    card.addView(
        text(
            balanceText, 24f, MainActivity.COLOR_INK, bold = true,
        ).withBottomMargin(8),
    )
    if (notice != null) {
        card.addView(
            text(notice, 13f, MainActivity.COLOR_MUTED).withBottomMargin(6),
        )
    }
    when {
        pending != null -> card.addView(
            text(
                "용돈 ${"%,d".format(pending.requestedAmount)}원 요청 중 · " +
                    "${com.kimsh5725.studyreward.domain.MessageRecipient.label(pending.recipient)}께 보냈어요",
                14f, MainActivity.COLOR_MUTED,
            ),
        )
        canRequest -> card.addView(allowanceRequestButton(onRequest))
        else -> card.addView(
            text(
                "5,000원 이상 모이면 용돈을 요청할 수 있어요.",
                14f, MainActivity.COLOR_MUTED,
            ),
        )
    }
    return card
}

/**
 * 용돈 주세요 버튼. 공용 primaryButton(58dp·17sp·꽉 찬 너비)은
 * 카드 안에서 지나치게 커서(2026-12-31 사용자 "버튼이 너무
 * 커") 내용 너비만 차지하게 줄인다: 가로 WRAP_CONTENT,
 * 높이 40dp, 좌우 패딩 20dp, 카드 오른쪽 정렬. 자녀 화면과
 * 미리보기가 같은 버튼을 쓴다.
 */
private fun MainActivity.allowanceRequestButton(
    onClick: () -> Unit,
): Button = primaryButton("용돈 주세요", onClick).apply {
    textSize = 15f
    minHeight = dp(40)
    minimumHeight = dp(40)
    setPadding(dp(20), 0, dp(20), 0)
    layoutParams = LinearLayout.LayoutParams(-2, dp(40)).apply {
        gravity = android.view.Gravity.END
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
    // v0.10.210: listener failed — show the accrued total with a
    // guidance line instead of pretending settled requests were 0.
    val notice = allowanceErrorByChild[child.id]?.let {
        "용돈 요청 내역을 불러오지 못했어요 · 적립 합계 기준으로 보여요."
    }
    return allowanceCardView(
        balanceText = "${"%,d".format(balance)}원",
        pending = pending,
        canRequest = AllowancePayout.canRequest(balance, hasPending = false),
        notice = notice,
    ) { allowanceRequestDialog(child, balance) }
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
 * 쓰고, 아이 화면 미리보기에서는 자녀 카드와 같은 버튼까지
 * 보여주되 눌러도 요청은 나가지 않는다. 정산 합산은
 * 수신자(엄마/아빠) 필터가 없는 listenAllowance 기준이라
 * 다른 부모에게 보낸 요청의 정산도 빠지지 않는다.
 */
internal fun MainActivity.parentAllowanceCard(child: ChildProfile): LinearLayout {
    if (!swipePreviewRendering) ensureAllowanceListener(child.id)
    // 아이 화면 미리보기(previewChildId != null)는 자녀 홈 카드와
    // 완전히 같은 구성으로 그린다. 부모 홈 요약 카드와 섞지 않는다.
    val isChildPreview = previewChildId != null
    // Gemini edge 2: before this child's first snapshot, settled is
    // unknown — show loading instead of the pre-settlement total.
    val loaded = child.id in allowanceLoadedChildIds ||
        allowanceCacheByChild.containsKey(child.id) ||
        child.id in allowanceErrorByChild
    val requests = when {
        allowanceListenerChildId == child.id -> allowanceRequests
        else -> allowanceCacheByChild[child.id] ?: emptyList()
    }
    val loadError = allowanceErrorByChild[child.id]
    val notice = if (loadError != null) {
        if (requests.isEmpty()) {
            "용돈 요청 내역을 불러오지 못했어요 · 적립 합계 기준으로 보여요."
        } else {
            "용돈 요청 내역을 다시 불러오지 못했어요 · 마지막 내역 기준이에요."
        }
    } else {
        null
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
    if (isChildPreview) {
        return allowanceCardView(
            balanceText = if (loaded) {
                "${"%,d".format(balance)}원"
            } else {
                "불러오는 중…"
            },
            pending = pending,
            canRequest = loaded &&
                AllowancePayout.canRequest(balance, hasPending = false),
            notice = notice,
        ) {
            Toast.makeText(
                this,
                "아이 화면 미리보기예요. 용돈 요청은 자녀 기기에서만 보낼 수 있어요.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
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
        notice != null -> notice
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
