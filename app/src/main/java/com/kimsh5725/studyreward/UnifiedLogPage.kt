package com.kimsh5725.studyreward

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import com.kimsh5725.studyreward.diag.AuditLog
import com.kimsh5725.studyreward.diag.DiagLog
import com.kimsh5725.studyreward.domain.Screen
import com.kimsh5725.studyreward.domain.UnifiedLog
import com.kimsh5725.studyreward.guard.GuardState
import com.kimsh5725.studyreward.sync.FirebaseSync
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Unified log page (user request 2026-12-28), opened from developer
 * settings: the diagnostics log and the lock-event log merged into
 * one newest-first list with category filters and search, instead
 * of copy/share-only buttons. Rendering only — parsing, labelling
 * and filtering live in [UnifiedLog] and are unit-tested.
 */
internal fun MainActivity.showUnifiedLog() {
    navTab = "settings"
    screen = Screen.PARENT_SUB
    stopSpeaking(); onHome = false

    var category = UnifiedLog.Category.ALL
    var actorFilter = ""
    var statusFilter = ""
    var query = ""
    var entries: List<UnifiedLog.Entry> = emptyList()
    // Other parents' audit lines + parent registrations,
    // downloaded from Firestore (see FirebaseSync.fetchSharedAuditEntries).
    var sharedEntries: List<UnifiedLog.Entry> = emptyList()
    var visible: List<UnifiedLog.Entry> = emptyList()

    val timeFormat = SimpleDateFormat("MM/dd HH:mm:ss", Locale.KOREAN)
    fun timeText(atMs: Long): String = timeFormat.format(Date(atMs))

    val layout = screenLayout()
    layout.addView(subHeader("통합 로그"))
    layout.addView(
        text(
            "누가 언제 어떤 메뉴·이벤트를 일으켰는지 한 목록으로 합쳐 " +
                "최신순으로 보여줘요. 사용자·상태·종류로 걸러 볼 수 있고, " +
                "보너스·벌점·문제풀이처럼 동기화된 기록은 다른 기기에서 " +
                "일어난 것도 함께 보여요. 다른 부모 폰의 등록·동기화·" +
                "메뉴 기록도 엄마·아빠 이름으로 함께 보여요.",
            14f, MainActivity.COLOR_MUTED,
        ).withBottomMargin(12),
    )

    val summary = text("", 14f, MainActivity.COLOR_MUTED)
        .withBottomMargin(8)
    layout.addView(summary)

    // Compact one-row dropdown filters, like the 달토끼 unified
    // log page (user request 2026-12-28): three "label: value ▾"
    // buttons instead of three rows of chips eating half the
    // screen. Tapping one opens a single-choice list.
    val filterRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    lateinit var categoryButton: android.widget.Button
    lateinit var actorButton: android.widget.Button
    lateinit var statusButton: android.widget.Button
    val listCard = card()

    fun styleChip(btn: android.widget.Button, selected: Boolean) {
        btn.background = ripple(
            if (selected) {
                MainActivity.COLOR_PRIMARY
            } else {
                MainActivity.COLOR_CARD
            },
            if (selected) null else MainActivity.COLOR_BORDER,
            999,
        )
        btn.setTextColor(
            if (selected) Color.WHITE else MainActivity.COLOR_PRIMARY_DARK,
        )
    }

    fun refreshFilterButtons() {
        categoryButton.text = "종류: ${category.label} ▾"
        actorButton.text =
            "사용자: ${actorFilter.ifBlank { "전체" }} ▾"
        statusButton.text =
            "상태: ${statusFilter.ifBlank { "전체" }} ▾"
        // A non-default filter stands out filled, like a selected
        // chip did; defaults stay quiet.
        styleChip(categoryButton, category != UnifiedLog.Category.ALL)
        styleChip(actorButton, actorFilter.isNotBlank())
        styleChip(statusButton, statusFilter.isNotBlank())
    }

    fun pickFilter(
        title: String,
        labels: List<String>,
        selectedIndex: Int,
        onPick: (Int) -> Unit,
    ) {
        AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle(title)
            .setSingleChoiceItems(
                labels.toTypedArray(), selectedIndex,
            ) { dialog, which ->
                onPick(which)
                dialog.dismiss()
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    fun renderList() {
        visible = UnifiedLog.filter(
            entries, category, query,
            actor = actorFilter, status = statusFilter,
        )
        val errorCount = entries.count { it.isError }
        summary.text = "전체 ${entries.size}건 · 오류 ${errorCount}건" +
            if (visible.size != entries.size) {
                " · 지금 ${visible.size}건 표시 중"
            } else {
                ""
            }
        refreshFilterButtons()
        listCard.removeAllViews()
        if (visible.isEmpty()) {
            listCard.addView(
                text(
                    if (entries.isEmpty()) {
                        "아직 쌓인 기록이 없어요."
                    } else {
                        "조건에 맞는 기록이 없어요."
                    },
                    15f, MainActivity.COLOR_MUTED, center = true,
                ).apply { setPadding(dp(4), dp(16), dp(4), dp(16)) },
            )
            return
        }
        // Cap rendered rows so a 200KB ring buffer cannot build
        // thousands of views at once; the full text stays copyable.
        val shown = visible.take(MAX_ROWS)
        for ((index, entry) in shown.withIndex()) {
            if (index > 0) listCard.addView(dividerView())
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(2), dp(8), dp(2), dp(8))
            }
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(
                text(
                    entry.title, 15f,
                    if (entry.isError) {
                        MainActivity.COLOR_DANGER
                    } else {
                        MainActivity.COLOR_INK
                    },
                    bold = true,
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                },
            )
            head.addView(chip(entry.category.label))
            row.addView(head)
            val sub = timeText(entry.atMs) +
                (if (entry.actor.isBlank()) "" else " · ${entry.actor}") +
                (if (entry.status == "정상") "" else " · ${entry.status}") +
                if (entry.detail.isBlank()) "" else " · ${entry.detail}"
            row.addView(
                text(sub, 13f, MainActivity.COLOR_MUTED).apply {
                    setPadding(0, dp(2), 0, 0)
                },
            )
            listCard.addView(row)
        }
        if (visible.size > shown.size) {
            listCard.addView(dividerView())
            listCard.addView(
                text(
                    "최근 ${shown.size}건만 표시해요. " +
                        "전체가 필요하면 아래 복사를 이용해 주세요.",
                    13f, MainActivity.COLOR_MUTED, center = true,
                ).apply { setPadding(dp(4), dp(10), dp(4), dp(4)) },
            )
        }
    }

    fun reload() {
        entries = UnifiedLog.merge(
            DiagLog.exportText(this),
            GuardState.events(this),
            auditText = AuditLog.exportText(this),
            ledgerEntries = unifiedLogLedgerEntries(),
            sharedEntries = sharedEntries,
            // This phone's own sync/diag lines carry the signed-in
            // parent's name instead of the generic "부모 기기".
            parentActor = if (deviceRole() == "parent") {
                currentActor().second
            } else {
                "부모 기기"
            },
        )
        // An actor that vanished from the log (ring buffer rolled
        // over) must not leave the list filtered to nothing.
        if (actorFilter.isNotBlank() &&
            actorFilter !in UnifiedLog.actors(entries)
        ) {
            actorFilter = ""
        }
        renderList()
    }

    fun filterButton(
        index: Int,
        onClick: () -> Unit,
    ): android.widget.Button = compactButton("", heightDp = 36) {
        onClick()
    }.apply {
        layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
            if (index > 0) leftMargin = dp(6)
        }
        textSize = 13f
    }
    categoryButton = filterButton(0) {
        val categories = UnifiedLog.Category.values().toList()
        pickFilter(
            "종류",
            categories.map { it.label },
            categories.indexOf(category),
        ) { which ->
            category = categories[which]
            renderList()
        }
    }
    actorButton = filterButton(1) {
        val actors = listOf("") + UnifiedLog.actors(entries)
        pickFilter(
            "사용자",
            actors.map { it.ifBlank { "모든 사용자" } },
            actors.indexOf(actorFilter).coerceAtLeast(0),
        ) { which ->
            actorFilter = actors[which]
            renderList()
        }
    }
    statusButton = filterButton(2) {
        val statuses = listOf("", "정상", "오류", "차단")
        pickFilter(
            "상태",
            statuses.map { it.ifBlank { "모든 상태" } },
            statuses.indexOf(statusFilter).coerceAtLeast(0),
        ) { which ->
            statusFilter = statuses[which]
            renderList()
        }
    }
    filterRow.addView(categoryButton)
    filterRow.addView(actorButton)
    filterRow.addView(statusButton)
    layout.addView(filterRow.withBottomMargin(8))

    val search = EditText(this).apply {
        hint = "검색 (예: 동기화, 차단, PERMISSION)"
        textSize = 15f
        setTextColor(MainActivity.COLOR_INK)
        setHintTextColor(MainActivity.COLOR_MUTED)
        background = rounded(
            MainActivity.COLOR_BG, MainActivity.COLOR_BORDER, 12,
        )
        setPadding(dp(12), dp(10), dp(12), dp(10))
        isSingleLine = true
        addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                renderList()
            }
            override fun beforeTextChanged(
                c: CharSequence?, a: Int, b: Int, d: Int,
            ) {}
            override fun onTextChanged(
                c: CharSequence?, a: Int, b: Int, d: Int,
            ) {}
        })
    }
    layout.addView(search.withBottomMargin(10))
    layout.addView(listCard)

    fun visibleText(): String = visible.joinToString("\n") { entry ->
        entry.toLine(timeText(entry.atMs))
    }

    val actionRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    actionRow.addView(
        compactButton("새로고침", heightDp = 44) {
            reload()
            FirebaseSync.fetchSharedAuditEntries(this) { shared ->
                sharedEntries = shared
                reload()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                .apply { rightMargin = dp(6) }
        },
    )
    actionRow.addView(
        compactButton("보이는 로그 복사", heightDp = 44) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE)
                as? ClipboardManager
            clipboard?.setPrimaryClip(
                ClipData.newPlainText("다풀고 통합 로그", visibleText()),
            )
            Toast.makeText(
                this, "통합 로그를 복사했어요.", Toast.LENGTH_SHORT,
            ).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                .apply { rightMargin = dp(6) }
        },
    )
    actionRow.addView(
        compactButton("공유", heightDp = 44) {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "다풀고 통합 로그")
                putExtra(Intent.EXTRA_TEXT, visibleText())
            }
            startActivity(Intent.createChooser(share, "통합 로그 공유"))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
        },
    )
    layout.addView(actionRow.withBottomMargin(8))
    layout.addView(
        secondaryButton("개발자 설정으로") { showDeveloperSettings() },
    )
    setContentView(screenWithBottom(layout, null))
    reload()
    // Shared entries arrive async; the local list shows first and
    // re-renders with the other parent's records when they land.
    FirebaseSync.fetchSharedAuditEntries(this) { shared ->
        sharedEntries = shared
        reload()
    }
}

/**
 * Actor audit entry for the unified log (2026-12-28): who is
 * acting on this device right now. Parent device = signed-in
 * parent; child device = the child, unless a parent PIN session
 * is open, in which case that parent. Menu entries pass
 * [dedupe] so rerenders do not spam the log.
 */
internal fun MainActivity.audit(
    title: String,
    category: String = "앱",
    status: String = "정상",
    detail: String = "",
    actorOverride: String? = null,
    dedupe: Boolean = false,
) {
    // Swipe neighbour peek is not a menu visit (SwipeTabs.kt).
    if (swipePreviewRendering) return
    val actor = actorOverride ?: when {
        deviceRole() == "parent" -> currentActor().second
        parentSessionOnChildDevice -> currentActor().second
        else -> familyAdmin().children
            .firstOrNull { it.id == activeChildId }?.name ?: "자녀"
    }
    val atMs = AuditLog.log(
        this, actor = actor, category = category, title = title,
        detail = detail, status = status, dedupe = dedupe,
    )
    // A parent phone shares its recorded audit lines so the other
    // parent's unified log shows them under this parent's name
    // (2026-12-29: 엄마 기록이 아빠 폰에 안 보이던 문제). Child
    // devices stay local-only; their activity already syncs
    // through the reward ledger.
    if (atMs != null && deviceRole() == "parent") {
        FirebaseSync.uploadAuditEntry(
            this, atMs = atMs, actor = actor, category = category,
            title = title, detail = detail, status = status,
        )
    }
}

/** Synced ledger rows for the unified log (cross-device actors). */
internal fun MainActivity.unifiedLogLedgerEntries(): List<UnifiedLog.Entry> {
    val names = familyAdmin().children.associate { it.id to it.name }
    return loadRewardLedger().entries.map { entry ->
        UnifiedLog.fromLedgerEntry(entry, names[entry.childId].orEmpty())
    }
}


private const val MAX_ROWS = 300
