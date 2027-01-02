package com.kimsh5725.studyreward

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.domain.BonusSources
import com.kimsh5725.studyreward.domain.ChildWallet
import com.kimsh5725.studyreward.domain.FamilyAdminConfig
import com.kimsh5725.studyreward.domain.ParentHomeModel
import com.kimsh5725.studyreward.domain.PromptTable
import com.kimsh5725.studyreward.domain.RewardLedger

/**
 * View helpers split out of MainActivity (2026-12-27): MainActivity.kt
 * had grown past the 512KB push limit of the dalto-chat-mcp route, so
 * the shared view builders live here as MainActivity extensions.
 * Behaviour is unchanged; colours still resolve through the
 * MainActivity companion theme tokens.
 */

internal fun MainActivity.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

internal fun MainActivity.rounded(
fill: Int,
    stroke: Int?,
    radiusDp: Int,
    strokeDp: Int = 1,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = dp(radiusDp).toFloat()
    setColor(fill)
    if (stroke != null) setStroke(dp(strokeDp), stroke)
}

internal fun MainActivity.ripple(fill: Int, stroke: Int?, radiusDp: Int): RippleDrawable {
    val content = rounded(fill, stroke, radiusDp, strokeDp = 2)
    val mask = rounded(Color.WHITE, null, radiusDp)
    return RippleDrawable(ColorStateList.valueOf(MainActivity.COLOR_RIPPLE), content, mask)
}

internal fun <T : View> T.withBottomMargin(marginDp: Int): T {
    val params = (layoutParams as? LinearLayout.LayoutParams)
        ?: LinearLayout.LayoutParams(-1, -2)
    params.bottomMargin = (marginDp * context.resources.displayMetrics.density).toInt()
    layoutParams = params
    return this
}

internal fun MainActivity.card(fill: Int = MainActivity.COLOR_CARD, stroke: Int? = null): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(fill, stroke, MainActivity.currentTokens.cardRadiusDp)
        elevation = dp(1).toFloat()
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        }
    }

internal fun MainActivity.text(
    value: String,
    sizeSp: Float,
    color: Int,
    bold: Boolean = false,
    center: Boolean = false,
): TextView = TextView(this).apply {
    text = value
    textSize = sizeSp
    setTextColor(color)
    if (bold) setTypeface(typeface, Typeface.BOLD)
    if (center) gravity = Gravity.CENTER
}

/**
 * Question prompt with a real table when the prompt is a survey
 * table (PromptTable): the label/value list that used to be read
 * as a sentence is drawn as a two-row grid (labels over values)
 * and removed from the text, so the numbers are not duplicated.
 * Non-table prompts render exactly as before.
 */
internal fun MainActivity.addPrompt(
    container: LinearLayout,
    prompt: String,
    sizeSp: Float,
    prefix: String = "",
    bottomMarginDp: Int = 8,
) {
    val table = PromptTable.parse(prompt)
    if (table == null) {
        // Never ellipsize a question: a long word problem cut off
        // with "..." cannot be solved (2027-01-01 Q13 report).
        // Step the big quiz size down by length instead, so the
        // whole prompt stays readable without eating the screen.
        val promptLength = (prefix + prompt).length
        val effectiveSize = when {
            sizeSp < 28f -> sizeSp
            promptLength <= 55 -> sizeSp
            promptLength <= 85 -> 24f
            promptLength <= 120 -> 22f
            else -> 20f
        }
        container.addView(
            text(prefix + prompt, effectiveSize, MainActivity.COLOR_INK, bold = true).apply {
                setLineSpacing(0f, if (effectiveSize < sizeSp) 1.25f else 1.35f)
            }.withBottomMargin(bottomMarginDp),
        )
        return
    }
    // Table prompts carry the data in the grid, so the surrounding
    // sentences can step down from the big quiz size.
    val textSize = minOf(sizeSp, 22f)
    container.addView(
        text(prefix + table.before, textSize, MainActivity.COLOR_INK, bold = true)
            .apply { setLineSpacing(0f, 1.35f) }
            .withBottomMargin(8),
    )
    container.addView(promptTableView(table, minOf(sizeSp, 19f)))
    container.addView(
        text(table.after, textSize, MainActivity.COLOR_INK, bold = true)
            .apply { setLineSpacing(0f, 1.35f) }
            .withBottomMargin(bottomMarginDp),
    )
}

/** Two-row label/value grid for a [PromptTable]. */
internal fun MainActivity.promptTableView(table: PromptTable, cellSizeSp: Float): LinearLayout {
    fun row(values: List<String>, header: Boolean): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            if (header) setBackgroundColor(MainActivity.COLOR_SELECTED_BG)
            values.forEachIndexed { index, value ->
                if (index > 0) {
                    addView(
                        View(this@promptTableView).apply {
                            setBackgroundColor(MainActivity.COLOR_BORDER)
                            layoutParams = LinearLayout.LayoutParams(dp(1), -1)
                        },
                    )
                }
                addView(
                    text(value, cellSizeSp, MainActivity.COLOR_INK, bold = true, center = true)
                        .apply {
                            setPadding(dp(4), dp(8), dp(4), dp(8))
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        },
                )
            }
        }
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(MainActivity.COLOR_CARD, MainActivity.COLOR_BORDER, 12, strokeDp = 2)
        clipToOutline = true
        contentDescription = table.entries.joinToString(", ") {
            "${it.first} ${it.second}"
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        }
        addView(row(table.entries.map { it.first }, header = true))
        addView(
            View(this@promptTableView).apply {
                setBackgroundColor(MainActivity.COLOR_BORDER)
                layoutParams = LinearLayout.LayoutParams(-1, dp(1))
            },
        )
        addView(row(table.entries.map { it.second }, header = false))
    }
}

internal fun MainActivity.sectionLabel(value: String): TextView =
    text(value, 15f, MainActivity.COLOR_INK, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(6)
        }
    }

internal fun MainActivity.chip(value: String): TextView = TextView(this).apply {
    text = value
    textSize = 13f
    setTextColor(MainActivity.COLOR_PRIMARY)
    setTypeface(typeface, Typeface.BOLD)
    background = rounded(MainActivity.COLOR_SELECTED_BG, null, 999)
    setPadding(dp(12), dp(5), dp(12), dp(5))
    layoutParams = LinearLayout.LayoutParams(-2, -2)
}

internal fun MainActivity.infoRow(label: String, value: String): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(7), 0, dp(7))
        // #309: one accessibility item ("label, value") instead of
        // two loose text nodes.
        contentDescription = "$label, $value"
        importantForAccessibility =
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(
            text(label, 14f, MainActivity.COLOR_MUTED).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        addView(text(value, 14f, MainActivity.COLOR_INK, bold = true))
    }

internal fun MainActivity.progressBar(current: Int, total: Int): LinearLayout {
    val track = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        background = rounded(MainActivity.COLOR_TRACK, null, 999)
        layoutParams = LinearLayout.LayoutParams(-1, dp(10))
    }
    val fill = View(this).apply {
        background = rounded(MainActivity.COLOR_PRIMARY, null, 999)
        layoutParams = LinearLayout.LayoutParams(0, -1, current.toFloat())
    }
    val rest = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            0,
            -1,
            (total - current).coerceAtLeast(0).toFloat(),
        )
    }
    track.addView(fill)
    track.addView(rest)
    return track
}

/** Small centred stat tile used by the redesigned child screens. */
internal fun MainActivity.statBox(label: String, value: String, fill: Int): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = rounded(fill, null, 16)
        setPadding(dp(6), dp(10), dp(6), dp(10))
        addView(text(value, 16f, MainActivity.COLOR_INK, bold = true, center = true))
        addView(text(label, 12f, MainActivity.COLOR_MUTED, bold = true, center = true))
    }

/** Row of equal-width stat tiles with gaps. [clicks] index별 이동. */
internal fun MainActivity.statRow(
    stats: List<Triple<String, String, Int>>,
    clicks: Map<Int, () -> Unit> = emptyMap(),
): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(6)
        }
        stats.forEachIndexed { index, (label, value, fill) ->
            addView(statBox(label, value, fill).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (index > 0) leftMargin = dp(8)
                }
                clicks[index]?.let { onClick ->
                    isClickable = true
                    isFocusable = true
                    contentDescription = "$label 설정으로 이동"
                    setOnClickListener { onClick() }
                }
            })
        }
    }

/** One segment per question; filled up to the current question. */
internal fun MainActivity.segmentedProgress(current: Int, total: Int): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, dp(8))
        for (i in 0 until total.coerceAtLeast(1)) {
            addView(View(this@segmentedProgress).apply {
                background = rounded(
                    if (i < current) MainActivity.COLOR_PRIMARY else MainActivity.COLOR_TRACK, null, 999,
                )
                layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (i > 0) leftMargin = dp(4)
                }
            })
        }
    }

/**
 * Read-only status label: coloured bold text only, no filled
 * box (visual grammar 2026-12-25: boxes are for tappable things).
 * [fill] is kept for call-site compatibility and ignored.
 */
internal fun MainActivity.statusPill(label: String, fill: Int, ink: Int): TextView =
    TextView(this).apply {
        text = label
        textSize = 13f
        setTextColor(ink)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(2), dp(6), dp(2))
        layoutParams = LinearLayout.LayoutParams(-2, -2)
    }

// ---------- visual grammar (2026-12-25 UI 개편) ----------
// Read-only info: no box/background, divider or spacing only.
// Tappable: filled primary button, or thin-border row with ›.

/** Plain left-aligned section: no card background or elevation. */
internal fun MainActivity.plainSection(): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(14)
        }
    }

internal fun MainActivity.dividerView(): View = View(this).apply {
    setBackgroundColor(MainActivity.COLOR_BORDER)
    layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
        topMargin = dp(4)
        bottomMargin = dp(14)
    }
}

/**
 * Read-only figures as plain columns separated by thin vertical
 * dividers (replaces filled stat tiles). Left-aligned, one row.
 * [clicks] makes that column a 이동 행 (label should carry ›).
 */
internal fun MainActivity.infoColumns(
    stats: List<Pair<String, String>>,
    clicks: Map<Int, () -> Unit> = emptyMap(),
): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = dp(8)
    }
    stats.forEachIndexed { index, (label, value) ->
        if (index > 0) {
            addView(View(this@infoColumns).apply {
                setBackgroundColor(MainActivity.COLOR_BORDER)
                layoutParams = LinearLayout.LayoutParams(dp(1), dp(34))
                    .apply {
                        leftMargin = dp(12)
                        rightMargin = dp(12)
                    }
            })
        }
        addView(LinearLayout(this@infoColumns).apply {
            orientation = LinearLayout.VERTICAL
            // 2026-12-25 user: stat columns read left-stuck next
            // to the dividers; centre value+label in each column
            // (card titles stay left-aligned).
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            addView(
                text(value, 17f, MainActivity.COLOR_INK, bold = true, center = true)
                    .apply {
                        // "3시간 25분" was ellipsized to "3시간" in a
                        // narrow column (2026-12-31): wrap to a
                        // second line instead of truncating.
                        maxLines = 2
                        ellipsize = null
                    },
            )
            addView(
                text(label, 12f, MainActivity.COLOR_MUTED, bold = true, center = true)
                    .apply { maxLines = 1 },
            )
            clicks[index]?.let { onClick ->
                isClickable = true
                isFocusable = true
                contentDescription = "$label 설정으로 이동"
                setPadding(0, dp(4), 0, dp(4))
                setOnClickListener { onClick() }
            }
        })
    }
}

/** Underline tabs: selected = bold + primary underline, no boxes. */
internal fun MainActivity.underlineTabs(
    labels: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = dp(12)
    }
    labels.forEachIndexed { index, label ->
        val selected = index == selectedIndex
        addView(LinearLayout(this@underlineTabs).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener { if (!selected) onPick(index) }
            addView(
                text(
                    label, 15f,
                    if (selected) MainActivity.COLOR_PRIMARY_DARK else MainActivity.COLOR_MUTED,
                    bold = selected, center = true,
                ).apply {
                    maxLines = 1
                    setPadding(dp(2), dp(8), dp(2), dp(6))
                },
            )
            addView(View(this@underlineTabs).apply {
                setBackgroundColor(
                    if (selected) MainActivity.COLOR_PRIMARY else MainActivity.COLOR_BORDER,
                )
                layoutParams = LinearLayout.LayoutParams(
                    -1, if (selected) dp(3) else dp(1),
                )
            })
        })
    }
}

/** Tappable 이동 행: thin border + label/value + ›. */
internal fun MainActivity.moveRow(
    label: String,
    value: String = "",
    onClick: () -> Unit,
): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    background = ripple(MainActivity.COLOR_CARD, MainActivity.COLOR_BORDER, 14)
    setPadding(dp(14), dp(12), dp(14), dp(12))
    layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = dp(8)
    }
    isClickable = true
    isFocusable = true
    contentDescription = label
    setOnClickListener { onClick() }
    addView(text(label, 15f, MainActivity.COLOR_INK, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        maxLines = 1
    })
    if (value.isNotEmpty()) {
        addView(text(value, 13f, MainActivity.COLOR_MUTED).apply { maxLines = 1 })
    }
    addView(text(" ›", 17f, MainActivity.COLOR_MUTED, bold = true))
}

/**
 * 동기화 지연 배지 (백로그 #301, v0.10.201; v0.10.205 하드
 * 차단 포함): shown while the Firestore quota backoff (429)
 * or this device's hard quota guard is active, with the
 * reason, so a stale screen is not mistaken for a lost
 * bonus. Null when sync is healthy, so callers can addView
 * only when present. Shown at the top of the parent home,
 * NOT inside the child device card (2027-01-02: the guard
 * trips on the parent phone, and inside the child's card it
 * read as the child's sync being broken). Wording names the
 * device that actually tripped.
 */
internal fun MainActivity.syncDelayBadge(): View? {
    val sync = com.kimsh5725.studyreward.sync.FirebaseSync
    val backedOff = sync.quotaBackedOff(this)
    val guardTripped = sync.quotaGuardTripped(this)
    if (!backedOff && !guardTripped) {
        return null
    }
    val meter = com.kimsh5725.studyreward.domain.QuotaMeter
    val onParent = deviceRole() == "parent"
    val deviceLabel = if (onParent) "부모폰" else "이 기기"
    val reason = when {
        backedOff -> "서버 사용량 한도(429)"
        sync.quotaMeterToday(this) >= meter.HARD_READS &&
            sync.quotaWritesToday(this) >= meter.HARD_WRITES ->
            "$deviceLabel 하루 읽기·쓰기 상한 도달"
        sync.quotaWritesToday(this) >= meter.HARD_WRITES ->
            "$deviceLabel 하루 쓰기 상한 도달"
        else -> "$deviceLabel 하루 읽기 상한 도달"
    }
    // On the parent phone the records are not "on this device":
    // they sit on the server / child device and this phone is
    // the one that cannot read them right now.
    val body = when {
        onParent && backedOff ->
            "자녀 기록이 사라진 게 아니에요. 서버 한도가 " +
                "풀리면 부모폰이 자동으로 다시 불러와요."
        onParent ->
            "자녀 기기 문제가 아니에요. 부모폰이 오늘 읽을 " +
                "양을 다 써서 일부 기록을 못 불러오고 있어요. " +
                "한도가 풀리면(17시경) 자동으로 다시 불러와요."
        else ->
            "기록은 기기에 남아 있고 한도가 풀리면 " +
                "자동으로 반영돼요."
    }
    val lastMs = com.kimsh5725.studyreward.sync.FirebaseSync
        .lastSyncMs(this)
    val lastLabel = if (lastMs > 0L) {
        " · $deviceLabel 마지막 동기화 " +
            java.text.SimpleDateFormat(
                "HH:mm", java.util.Locale.KOREAN,
            ).format(java.util.Date(lastMs))
    } else {
        ""
    }
    return slimBanner(MainActivity.COLOR_SELECTED_BG).apply {
        addView(
            text(
                "동기화 지연 · 사유: " + reason + ". " +
                    body + lastLabel,
                13f, MainActivity.COLOR_INK, bold = true,
            ),
        )
    }
}

/** Slim one-line banner (자녀 홈 4원칙): small padding, no card. */
internal fun MainActivity.slimBanner(fill: Int): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(fill, null, 12)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        }
    }

/**
 * 설정 상단 탭 시간·문항·보상·위치·공통 (S2, 2026-12-26 user):
 * the tab bar lives on every category screen and switching goes
 * straight to that category, so no list hub in between.
 */
internal fun MainActivity.settingsTabs(childId: String?, selected: String): View {
    val labels = listOf("시간", "문항", "보상", "위치", "공통")
    return underlineTabs(labels, labels.indexOf(selected)) { index ->
        captureRewardDraft()
        policyDraftCapture?.invoke()
        fun needChild() {
            Toast.makeText(
                this, "먼저 아이를 추가해 주세요.", Toast.LENGTH_LONG,
            ).show()
            showParentHome()
            addChildAfterRestore()
        }
        when (labels[index]) {
            "시간" -> if (childId != null) showChildPolicy(childId)
                else needChild()
            "문항" -> if (childId != null) showParentQuestions(childId)
                else needChild()
            "보상" -> if (childId != null) showParent(childId)
                else needChild()
            "위치" -> showParentLocation(childId, settingsMode = true)
            else -> showCommonSettings(childId)
        }
    }
}

internal fun MainActivity.primaryButton(label: String, onClick: () -> Unit): Button =
Button(this).apply {
text = label
        textSize = 17f
        isAllCaps = false
        setTextColor(MainActivity.COLOR_ON_PRIMARY)
        setTypeface(typeface, Typeface.BOLD)
        background = ripple(
            MainActivity.COLOR_PRIMARY, null, MainActivity.currentTokens.buttonRadiusDp,
        )
        minHeight = dp(58)
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(-1, dp(58))
        setOnClickListener { onClick() }
    }
internal fun MainActivity.secondaryButton(label: String, onClick: () -> Unit): Button =
    Button(this).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        setTextColor(MainActivity.COLOR_PRIMARY)
        setTypeface(typeface, Typeface.BOLD)
        background = ripple(MainActivity.COLOR_CARD, MainActivity.COLOR_BORDER, 14)
        minHeight = dp(40)
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(-1, dp(40))
        setOnClickListener { onClick() }
    }
/** Compact chip button for P02 boxes / C03 (36-44dp, touch-safe). */
internal fun MainActivity.compactButton(
    label: String,
    heightDp: Int = 34,
    onClick: () -> Unit,
): Button = Button(this).apply {
    text = label
    textSize = 13f
    isAllCaps = false
    setTextColor(MainActivity.COLOR_PRIMARY_DARK)
    setTypeface(typeface, Typeface.BOLD)
    background = ripple(MainActivity.COLOR_CARD, MainActivity.COLOR_BORDER, 14)
    minWidth = 0; minimumWidth = 0
    setPadding(dp(8), 0, dp(8), 0)
    maxLines = 1
    minHeight = dp(heightDp)
    stateListAnimator = null
    layoutParams = LinearLayout.LayoutParams(-1, dp(heightDp))
    setOnClickListener { onClick() }
}

internal fun MainActivity.textButton(label: String, onClick: () -> Unit): TextView =
    TextView(this).apply {
        text = label
        textSize = 15f
        setTextColor(MainActivity.COLOR_MUTED)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(12), dp(8), dp(4), dp(8))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

internal fun MainActivity.choiceCard(choice: String, onClick: () -> Unit): TextView =
    TextView(this).apply {
        tag = choice
        textSize = 20f
        minHeight = dp(64)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(-1, -2)
        styleChoice(this, choice, selected = false)
        setOnClickListener { onClick() }
    }

internal fun MainActivity.styleChoice(view: TextView, choice: String, selected: Boolean) {
    view.text = if (selected) " $choice" else "○  $choice"
    view.setTextColor(if (selected) MainActivity.COLOR_PRIMARY else MainActivity.COLOR_INK)
    view.setTypeface(view.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
    view.background = if (selected) {
        rounded(MainActivity.COLOR_SELECTED_BG, MainActivity.COLOR_PRIMARY, 16, strokeDp = 2)
    } else {
        rounded(MainActivity.COLOR_CARD, MainActivity.COLOR_BORDER, 16, strokeDp = 2)
    }
}

/**
 * Bounded number as button chips only (user rule 2026-12-23):
 * typing can leave the range, chips cannot. Returns a getter.
 */
internal fun MainActivity.numberChoice(
    parent: LinearLayout,
    label: String,
    values: List<Int>,
    initial: Int,
    last: Boolean = false,
    format: (Int) -> String,
): () -> Int {
    var selected = initial.coerceIn(values.first(), values.last())
    parent.addView(text(label, 13f, MainActivity.COLOR_MUTED, bold = true).withBottomMargin(4))
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val buttons = mutableMapOf<Int, Button>()
    fun render() {
        for ((value, button) in buttons) {
            val isSelected = value == selected
            button.setTextColor(if (isSelected) Color.WHITE else MainActivity.COLOR_PRIMARY_DARK)
            button.background = ripple(
                if (isSelected) MainActivity.COLOR_PRIMARY else MainActivity.COLOR_SELECTED_BG, null, 999,
            )
        }
    }
    for ((index, value) in values.withIndex()) {
        val button = compactButton(format(value), heightDp = 36) {
            selected = value
            render()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                if (index > 0) leftMargin = dp(4)
            }
        }
        buttons[value] = button
        row.addView(button)
    }
    render()
    parent.addView(row.withBottomMargin(if (last) 0 else 10))
    return { selected }
}

internal fun MainActivity.labeledInput(
    parent: LinearLayout,
    label: String,
    value: String,
    numeric: Boolean = true,
    last: Boolean = false,
): EditText {
    parent.addView(text(label, 13f, MainActivity.COLOR_MUTED, bold = true).withBottomMargin(4))
    val input = EditText(this).apply {
        setText(value)
        textSize = 15f
        setTextColor(MainActivity.COLOR_INK)
        background = rounded(MainActivity.COLOR_BG, MainActivity.COLOR_BORDER, 12)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        if (numeric) {
            inputType = InputType.TYPE_CLASS_NUMBER or
                InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
    }
    parent.addView(input.withBottomMargin(if (last) 0 else 10))
    return input
}

/** Centred title; tab screens pass showBack=false (2026-12-27). */
internal fun MainActivity.subHeader(
    title: String,
    showBack: Boolean = true,
): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(12)
        }
        if (showBack) {
            addView(
                text("‹", 30f, MainActivity.COLOR_INK, bold = true, center = true).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    contentDescription = "이전 페이지로 돌아가기"
                    setOnClickListener { handleBack() }
                },
            )
        } else {
            addView(View(this@subHeader).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            })
        }
        addView(
            text(title, 18f, MainActivity.COLOR_INK, bold = true, center = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                maxLines = 1
            },
        )
        addView(View(this@subHeader).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        })
    }

// Moved from MainActivity (2026-12-29): the file crossed the
// 512KB MCP push limit again with the child-home snapshot
// preview; behaviour unchanged.

internal fun MainActivity.colorLabel(colorName: String): String = when (colorName) {
    "coral" -> "코랄"
    "mint" -> "민트"
    "sky" -> "하늘"
    "butter" -> "버터"
    "lavender" -> "라벤더"
    "rose" -> "로즈"
    else -> colorName
}

/** Actual dot colour for a stored profile colour name. */
internal fun MainActivity.profileColorValue(colorName: String): Int = when (colorName) {
    "coral" -> Color.parseColor("#FF7A59")
    "mint" -> Color.parseColor("#2FBFA5")
    "sky" -> Color.parseColor("#38BDF8")
    "butter" -> Color.parseColor("#EAB308")
    "lavender" -> Color.parseColor("#A78BFA")
    "rose" -> Color.parseColor("#F472B6")
    else -> MainActivity.COLOR_PRIMARY
}

/** [color] lightened toward white by [fraction] (0..1). */
internal fun MainActivity.blendWithWhite(color: Int, fraction: Float): Int {
    fun mix(channel: Int) =
        (channel + (255 - channel) * fraction).toInt().coerceIn(0, 255)
    return Color.rgb(
        mix(Color.red(color)), mix(Color.green(color)),
        mix(Color.blue(color)),
    )
}

/** "● 이름 · …" with the dot in the child's profile colour. */
internal fun MainActivity.childTitleText(label: String, colorName: String, size: Float): TextView =
    text("● $label", size, MainActivity.COLOR_INK, bold = true).apply {
        val spannable = SpannableString(text)
        spannable.setSpan(
            ForegroundColorSpan(profileColorValue(colorName)),
            0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        text = spannable
    }

/** Pill badge for the child card connection state. */
internal fun MainActivity.connectionBadgeView(
    badge: ParentHomeModel.ConnectionBadge,
    lastHeartbeatAtMs: Long? = null,
): TextView {
    val (label, fg, bg) = when (badge) {
        ParentHomeModel.ConnectionBadge.UNLINKED ->
            Triple("미연결", MainActivity.COLOR_DANGER, Color.parseColor("#FEE2E2"))
        ParentHomeModel.ConnectionBadge.CONNECTED ->
            Triple("연결됨", MainActivity.COLOR_SUCCESS, Color.parseColor("#DCFCE7"))
        ParentHomeModel.ConnectionBadge.CHECK_NEEDED ->
            Triple(
                // #207: show when we last heard from the device,
                // so 확인필요 is not a bare dead end.
                ParentHomeModel.lastHeartbeatLabel(
                    lastHeartbeatAtMs, System.currentTimeMillis(),
                )?.let { "확인필요 · 마지막 $it" } ?: "확인필요",
                Color.parseColor("#B45309"), Color.parseColor("#FEF3C7"),
            )
    }
    return text(label, 13f, fg, bold = true, center = true).apply {
        background = rounded(bg, fg, 999)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        contentDescription = "기기 연결 상태: $label"
    }
}

/**
 * Profile colour chips for the child add/edit dialog
 * (2026-12-24): the stored colour was visible in lists but had
 * no editor. Two rows of three; returns a getter like
 * [numberChoice]. A new child starts on the first unused colour.
 */
internal fun MainActivity.colorChoice(parent: LinearLayout, initial: String?): () -> String {
    val colors = FamilyAdminConfig().profileColors
    var selected = initial?.takeIf { it in colors }
        ?: colors.firstOrNull { c ->
            familyAdmin().children.none { it.colorName == c }
        }
        ?: colors.first()
    parent.addView(
        text("프로필 색상", 13f, MainActivity.COLOR_MUTED, bold = true).withBottomMargin(4),
    )
    val buttons = mutableMapOf<String, Button>()
    fun render() {
        for ((value, button) in buttons) {
            val isSelected = value == selected
            val own = profileColorValue(value)
            // #192: the dot is a real oval drawable in the
            // option's own colour, not a "●" span — the span
            // rendered every dot in the button's blue text
            // colour on device. The dot keeps its colour when
            // selected; selection shows as a tinted fill, a
            // thick own-colour border and a check.
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(own)
                setStroke(dp(1), MainActivity.COLOR_BORDER)
                setSize(dp(14), dp(14))
            }
            button.setCompoundDrawables(dot, null, null, null)
            button.compoundDrawablePadding = dp(6)
            button.text = if (isSelected) {
                "${colorLabel(value)} ✓"
            } else {
                colorLabel(value)
            }
            button.setTextColor(MainActivity.COLOR_INK)
            button.background = ripple(
                if (isSelected) blendWithWhite(own, 0.78f)
                else MainActivity.COLOR_SELECTED_BG,
                if (isSelected) own else MainActivity.COLOR_BORDER, 999,
            )
        }
    }
    for (rowColors in colors.chunked(3)) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((index, value) in rowColors.withIndex()) {
            val button = compactButton(colorLabel(value), heightDp = 36) {
                selected = value
                render()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    if (index > 0) leftMargin = dp(4)
                }
            }
            buttons[value] = button
            row.addView(button)
        }
        render()
        parent.addView(row.withBottomMargin(6))
    }
    return { selected }
}

/** 테두리 버튼 (벌점=빨강, 아이 화면/지도=파랑). */
internal fun MainActivity.outlineButton(
    label: String,
    color: Int,
    onClick: () -> Unit,
): Button = Button(this).apply {
    text = label
    textSize = 15f
    isAllCaps = false
    setTextColor(color)
    setTypeface(typeface, Typeface.BOLD)
    background = ripple(MainActivity.COLOR_CARD, color, 14)
    minHeight = dp(44)
    stateListAnimator = null
    layoutParams = LinearLayout.LayoutParams(-1, dp(52))
    setOnClickListener { onClick() }
}

/** "51분" / "1시간 5분" — 홈 큰 숫자·요약용 분 단위 표기. */
internal fun MainActivity.minuteLabel(sec: Int, ceil: Boolean = false): String {
    val totalMin = if (ceil) (sec + 59) / 60 else sec / 60
    return when {
        totalMin >= 60 && totalMin % 60 == 0 -> "${totalMin / 60}시간"
        totalMin >= 60 -> "${totalMin / 60}시간 ${totalMin % 60}분"
        else -> "${totalMin}분"
    }
}

/**
 * 자녀 홈 남은 시간: 1초씩 차감되는 게 보이게 초까지 표시한다
 * (2026-12-28 사용자). 분 올림 표기는 실제보다 1분 많아 보여
 * 쓰지 않는다.
 */
internal fun MainActivity.childRemainingLabel(sec: Int): String {
    if (sec <= 0) return "0분 남았어요"
    if (sec < 60) return "${sec}초 남았어요"
    val totalMin = sec / 60
    val restSec = sec % 60
    return if (totalMin >= 60) {
        "${totalMin / 60}시간 ${totalMin % 60}분 ${restSec}초 남았어요"
    } else {
        "${totalMin}분 ${restSec}초 남았어요"
    }
}

/**
 * 보너스 출처별 분: [문제, 부모, 도전, 기타] (확정 시안 4열).
 * 문제/부모/도전은 원장 잔액 안에서 나누고, 기타는 지갑의
 * 그 밖 보너스(옛 랜덤)를 분으로 올림한다.
 */
internal fun MainActivity.bonusSourceMinutes(
    childId: String,
    ledger: RewardLedger,
    walletChild: ChildWallet?,
): List<Int> {
    // FIFO attribution (#243): past parent/challenge credits
    // that were already spent must not be re-attributed to the
    // current balance.
    val fifo = BonusSources.remainingBySource(ledger.entries, childId)
    val otherSec = (walletChild?.childWideBonusSec ?: 0)
        .coerceAtLeast(0) +
        (walletChild?.childDeviceBonusSec ?: 0).coerceAtLeast(0)
    return listOf(
        fifo[0], fifo[1], fifo[2],
        fifo[3] + (otherSec + 59) / 60,
    )
}

/** Child-home rerender signature; usedTodaySec included so a
 * charge that only moves today's usage still redraws tiles. */
internal fun MainActivity.childHomeSignatureOf(
    snap: com.kimsh5725.studyreward.guard.UsageMeter.Snapshot,
    childId: String,
): String {
    val breakdown = snap.wallet.childTimeBreakdown(
        childId, snap.ledger.balanceMinutes(childId),
    )
    val todayBonus = BonusSources.creditedOnBySource(
        snap.ledger.entries, childId, todayKey(),
    )
    val usedTodaySec = snap.wallet.child(childId)?.usedTodaySec ?: 0
    return listOf(
        breakdown.baseSec, breakdown.bonusSec, breakdown.carriedSec,
        usedTodaySec,
        snap.ledger.penaltySecOn(childId, todayKey()),
        todayBonus.joinToString(","),
    ).joinToString("|")
}

/**
 * Per-device lock switch (2026-12-31 user, 기기관리): off stops
 * lock + time metering on this device only; usage records keep
 * accumulating. Desired state comes from the device doc; the
 * applied line is what the child last published back.
 */
internal fun MainActivity.deviceLockSwitchView(
    device: com.kimsh5725.studyreward.domain.ManagedDevice,
): LinearLayout {
    ensureParentDevicePolicyListeners(
        familyAdmin().devices.filter { !it.revoked }.map { it.id },
    )
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }
    // policy==null means the device doc has not loaded yet. The
    // old view defaulted the switch to checked=true while loading,
    // so a device whose lock was off showed a grey ON switch
    // (2027-01-01 user report) -- and the policy listener never
    // redrew this settings screen, so "불러오는 중" stuck. Now the
    // switch stays invisible until the real state arrives, and
    // the listener refreshes this view in place (see
    // deviceLockSwitchRefreshers in MainActivity).
    var confirmedChecked = false
    var reverting = false
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2)
            .apply { topMargin = dp(6) }
    }
    val labelView = text(
        "이 기기 잠금 사용", 16f, MainActivity.COLOR_MUTED,
    ).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }
    val statusView = text("잠금 상태 불러오는 중…", 13f, MainActivity.COLOR_MUTED)
    val lockSwitch = android.widget.Switch(this).apply {
        isChecked = false
        isEnabled = false
        visibility = View.INVISIBLE
        contentDescription = "${device.name} 잠금 사용"
        // Explicit tints: the platform default made ON/OFF/disabled
        // hard to tell apart on this theme (2027-01-01).
        thumbTintList = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(-android.R.attr.state_enabled),
                intArrayOf(),
            ),
            intArrayOf(
                MainActivity.COLOR_PRIMARY,
                MainActivity.COLOR_BORDER,
                Color.WHITE,
            ),
        )
        trackTintList = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(),
            ),
            intArrayOf(
                MainActivity.COLOR_SELECTED_BG,
                MainActivity.COLOR_TRACK,
            ),
        )
    }
    fun render(policy: com.kimsh5725.studyreward.domain.DeviceAppPolicy?) {
        if (policy == null) {
            labelView.setTextColor(MainActivity.COLOR_MUTED)
            lockSwitch.visibility = View.INVISIBLE
            lockSwitch.isEnabled = false
            statusView.text = "잠금 상태 불러오는 중…"
            return
        }
        confirmedChecked = policy.lockEnabled
        reverting = true
        lockSwitch.isChecked = confirmedChecked
        reverting = false
        lockSwitch.visibility = View.VISIBLE
        lockSwitch.isEnabled = true
        labelView.setTextColor(MainActivity.COLOR_INK)
        statusView.text = when {
            policy.lockAppliedEnabled == null ->
                "반영 상태 확인 전 (자녀 기기 업데이트 후 표시)"
            policy.lockAppliedEnabled == confirmedChecked ->
                if (confirmedChecked) "반영 완료 · 잠금 켜짐"
                else "반영 완료 · 잠금 꺼짐"
            else -> "반영 대기 중…"
        }
    }
    lockSwitch.setOnCheckedChangeListener { _, checked ->
        if (reverting) return@setOnCheckedChangeListener
        // Optimistic update (v0.10.205, 1-c): the switch and
        // status line move immediately; a failed save reverts
        // both to the last confirmed state.
        lockSwitch.isEnabled = false
        statusView.text = if (checked) {
            "잠금 켜는 중… 자녀 기기 반영 대기"
        } else {
            "잠금 끄는 중… 자녀 기기 반영 대기"
        }
        com.kimsh5725.studyreward.sync.DeviceAppPolicySync
            .saveLockEnabled(this, device.id, checked) { ok, message ->
                lockSwitch.isEnabled = true
                if (ok) {
                    confirmedChecked = checked
                    statusView.text = "반영 대기 중…"
                    Toast.makeText(
                        this,
                        if (checked) {
                            "${device.name} 잠금을 켰어요. " +
                                "자녀 기기에 반영되면 표시돼요."
                        } else {
                            "${device.name} 잠금과 시간 차감을 " +
                                "껐어요. 사용 기록은 계속 남아요."
                        },
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    reverting = true
                    lockSwitch.isChecked = confirmedChecked
                    reverting = false
                    statusView.text =
                        "저장하지 못해 이전 상태로 되돌렸어요."
                    Toast.makeText(
                        this, message, Toast.LENGTH_LONG,
                    ).show()
                }
            }
    }
    // In-place refresh when the device doc arrives/changes while
    // this card is on screen; detached views unregister.
    deviceLockSwitchRefreshers[device.id] = {
        if (!box.isAttachedToWindow) {
            deviceLockSwitchRefreshers.remove(device.id)
        } else if (lockSwitch.isEnabled ||
            lockSwitch.visibility != View.VISIBLE
        ) {
            // Skip while a save is in flight (switch disabled by
            // the toggle handler): the save callback owns the
            // status line until it settles.
            render(parentDevicePolicies[device.id])
        }
    }
    render(parentDevicePolicies[device.id])
    row.addView(labelView)
    row.addView(lockSwitch)
    box.addView(row)
    box.addView(statusView)
    return box
}

// Moved out of MainActivity.kt (v0.10.225): the file passed the
// 512KB push limit of the dalto-chat-mcp route again. Behaviour
// unchanged; colours resolve through MainActivity theme tokens.

internal fun MainActivity.weekdayMinutesSheet(
    dayLabel: String,
    initial: Int,
    onPicked: (Int) -> Unit,
) {
    var value = initial.coerceIn(0, 1430)
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), 0)
    }
    // Keep the TextView type (withBottomMargin returns View,
    // which has no .text -- that broke CI on 80153e2/198b13d).
    val valueText = text("${value}분", 28f, MainActivity.COLOR_PRIMARY, bold = true, center = true)
        .apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8)
            }
        }
    form.addView(valueText)
    val slider = SeekBar(this).apply {
        max = 24
        progress = value.coerceAtMost(240) / 10
        progressTintList = ColorStateList.valueOf(MainActivity.COLOR_PRIMARY)
        thumbTintList = ColorStateList.valueOf(MainActivity.COLOR_PRIMARY)
        progressBackgroundTintList = ColorStateList.valueOf(MainActivity.COLOR_TRACK)
    }
    val presetButtons = mutableListOf<Pair<Int, Button>>()
    fun render() {
        valueText.text = "${value}분"
        val shown = value.coerceAtMost(240) / 10
        if (slider.progress != shown) slider.progress = shown
        for ((preset, button) in presetButtons) {
            val selected = preset == value
            button.background = ripple(
                if (selected) MainActivity.COLOR_PRIMARY else MainActivity.COLOR_SELECTED_BG, null, 14,
            )
            button.setTextColor(if (selected) Color.WHITE else MainActivity.COLOR_PRIMARY_DARK)
        }
    }
    slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) {
                value = (progress * 10).coerceIn(0, 1430)
                valueText.text = "${value}분"
            }
        }
        override fun onStartTrackingTouch(bar: SeekBar?) = Unit
        override fun onStopTrackingTouch(bar: SeekBar?) = Unit
    })
    form.addView(slider.withBottomMargin(2))
    val sliderLabels = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    sliderLabels.addView(
        text("0분", 12f, MainActivity.COLOR_MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        },
    )
    sliderLabels.addView(text("240분", 12f, MainActivity.COLOR_MUTED))
    form.addView(sliderLabels.withBottomMargin(10))
    val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    for ((index, preset) in listOf(60, 90, 120).withIndex()) {
        val button = compactButton("${preset}분", heightDp = 40) {
            value = preset
            render()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                if (index > 0) leftMargin = dp(6)
            }
        }
        presetButtons.add(preset to button)
        presetRow.addView(button)
    }
    render()
    form.addView(presetRow.withBottomMargin(8))
    val stepRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    stepRow.addView(
        compactButton("−10분", heightDp = 40) {
            value = (value - 10).coerceIn(0, 1430)
            render()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) },
    )
    stepRow.addView(View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(6), 1)
    })
    stepRow.addView(
        compactButton("+10분", heightDp = 40) {
            value = (value + 10).coerceIn(0, 1430)
            render()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) },
    )
    form.addView(stepRow)
    val dialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
        .setTitle("${dayLabel} 기본 시간")
        .setView(form)
        .setPositiveButton("확인") { _, _ -> onPicked(value) }
        .setNegativeButton("취소", null)
        .show()
    dialog.window?.apply {
        setGravity(Gravity.BOTTOM)
        setLayout(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }
}


/**
 * Thin one-line settings row inside a section card (2026-12-24
 * common-settings unification): label left, optional value and
 * with the child's profile-colour dot.
 */
internal fun MainActivity.settingsRow(
    parent: LinearLayout,
    label: String,
    value: String? = null,
    danger: Boolean = false,
    accent: Boolean = false,
    colorName: String? = null,
    onClick: () -> Unit,
) {
    var hasRow = false
    for (i in 0 until parent.childCount) {
        if (parent.getChildAt(i).tag == "settings_row") hasRow = true
    }
    if (hasRow) {
        parent.addView(View(this).apply {
            setBackgroundColor(MainActivity.COLOR_BORDER)
            layoutParams = LinearLayout.LayoutParams(-1, dp(1))
        })
    }
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        tag = "settings_row"
        setPadding(dp(2), dp(13), dp(2), dp(13))
        contentDescription = if (value == null) label else "$label, $value"
        // #309: read the row as one item; without this TalkBack
        // walks label, value and the › chevron separately.
        importantForAccessibility =
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setOnClickListener { onClick() }
    }
    row.addView(
        when {
            colorName != null -> childTitleText(label, colorName, 15f)
            danger -> text(label, 15f, MainActivity.COLOR_DANGER, bold = true)
            accent -> text(label, 15f, MainActivity.COLOR_PRIMARY_DARK, bold = true)
            else -> text(label, 15f, MainActivity.COLOR_INK, bold = true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        },
    )
    if (value != null) {
        row.addView(text(value, 13f, MainActivity.COLOR_MUTED).apply {
            setPadding(dp(8), 0, dp(4), 0)
        })
    }
    row.addView(text("›", 18f, MainActivity.COLOR_MUTED, bold = true))
    parent.addView(row)
}

