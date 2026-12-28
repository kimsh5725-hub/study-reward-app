package com.kimsh5725.studyreward

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.domain.AppUsage
import com.kimsh5725.studyreward.domain.PromptTable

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
        container.addView(
            text(prefix + prompt, sizeSp, MainActivity.COLOR_INK, bold = true).apply {
                setLineSpacing(0f, 1.35f)
                if (sizeSp >= 28f) {
                    // 틀고정 영역이 화면을 다 먹지 않게 높이 상한.
                    maxLines = 6
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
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
                    .apply { maxLines = 1 },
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

/**
 * Parent-home device card, option 2 (user choice 2026-12-28):
 * location / battery summary tiles on top. Battery is a horizontal
 * gauge (green >= 50%, orange 20-49%, red below 20%, bolt while
 * charging) instead of a text line.
 */
internal fun MainActivity.deviceSummaryTiles(
    locationLabel: String,
    locationSub: String,
    batteryLevel: Int?,
    batteryCharging: Boolean,
    batterySub: String,
): LinearLayout {
    fun tile(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(MainActivity.COLOR_SELECTED_BG, null, 14)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }
    val locationTile = tile().apply {
        addView(
            text(
                "📍 $locationLabel", 14f, MainActivity.COLOR_INK,
                bold = true,
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
        )
        addView(
            text(locationSub, 12f, MainActivity.COLOR_MUTED).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { topMargin = dp(3) }
            },
        )
    }
    val level = batteryLevel?.coerceIn(0, 100)
    val gaugeColor = when {
        level == null -> MainActivity.COLOR_TRACK
        level >= 50 -> 0xFF27AE60.toInt()
        level >= 20 -> 0xFFF2994A.toInt()
        else -> MainActivity.COLOR_DANGER
    }
    val batteryTile = tile().apply {
        addView(
            text(
                when {
                    level == null -> "🔋 배터리 아직 없음"
                    batteryCharging -> "⚡ $level% 충전 중"
                    else -> "🔋 $level%"
                },
                14f, MainActivity.COLOR_INK, bold = true,
            ).apply { maxLines = 1 },
        )
        addView(
            LinearLayout(this@deviceSummaryTiles).apply {
                orientation = LinearLayout.HORIZONTAL
                background = rounded(MainActivity.COLOR_TRACK, null, 999)
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(-1, dp(8))
                    .apply {
                        topMargin = dp(7)
                        bottomMargin = dp(5)
                    }
                addView(
                    View(this@deviceSummaryTiles).apply {
                        setBackgroundColor(gaugeColor)
                        layoutParams = LinearLayout.LayoutParams(
                            0, -1, (level ?: 0).toFloat(),
                        )
                    },
                )
                addView(
                    View(this@deviceSummaryTiles).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0, -1, (100 - (level ?: 0)).toFloat(),
                        )
                    },
                )
            },
        )
        addView(
            text(
                batterySub.ifBlank { "확인 전" },
                12f, MainActivity.COLOR_MUTED,
            ).apply { maxLines = 1 },
        )
    }
    return LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2)
            .apply { topMargin = dp(10) }
        addView(
            locationTile.apply {
                layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
            },
        )
        addView(
            batteryTile.apply {
                layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
                    .apply { leftMargin = dp(8) }
            },
        )
    }
}

/**
 * Today's per-app usage as one stacked horizontal bar: top 3 apps
 * plus 기타, each segment sized by its share of the total app time
 * (user direction 2026-12-28), with a colour-dot legend below.
 * [segments] is (legend label, seconds, colour).
 */
internal fun MainActivity.appUsageStackedSection(
    headerLeft: String,
    headerRight: String,
    segments: List<Triple<String, Long, Int>>,
): LinearLayout {
    val shown = segments.filter { it.second > 0L }
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2)
            .apply { topMargin = dp(12) }
        addView(
            LinearLayout(this@appUsageStackedSection).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    text(
                        headerLeft, 14f, MainActivity.COLOR_INK,
                        bold = true,
                    ).apply {
                        maxLines = 1
                        layoutParams =
                            LinearLayout.LayoutParams(0, -2, 1f)
                    },
                )
                addView(
                    text(headerRight, 12f, MainActivity.COLOR_MUTED)
                        .apply { maxLines = 1 },
                )
            },
        )
        addView(
            LinearLayout(this@appUsageStackedSection).apply {
                orientation = LinearLayout.HORIZONTAL
                background = rounded(MainActivity.COLOR_TRACK, null, 999)
                clipToOutline = true
                contentDescription = shown.joinToString(", ") { it.first }
                layoutParams = LinearLayout.LayoutParams(-1, dp(14))
                    .apply { topMargin = dp(7) }
                shown.forEach { (_, seconds, color) ->
                    addView(
                        View(this@appUsageStackedSection).apply {
                            setBackgroundColor(color)
                            layoutParams = LinearLayout.LayoutParams(
                                0, -1, seconds.toFloat(),
                            )
                        },
                    )
                }
            },
        )
        // Legend: two chips per row so long app names stay readable
        // (top 3 + 기타 = 4 chips, 2 rows).
        shown.chunked(2).forEach { rowSegments ->
            addView(
                LinearLayout(this@appUsageStackedSection).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                        .apply { topMargin = dp(7) }
                    rowSegments.forEach { (label, _, color) ->
                        addView(
                            LinearLayout(this@appUsageStackedSection)
                                .apply {
                                    orientation =
                                        LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    layoutParams =
                                        LinearLayout.LayoutParams(
                                            0, -2, 1f,
                                        )
                                    addView(
                                        View(this@appUsageStackedSection)
                                            .apply {
                                                background = rounded(
                                                    color, null, 999,
                                                )
                                                layoutParams =
                                                    LinearLayout
                                                        .LayoutParams(
                                                            dp(9), dp(9),
                                                        )
                                            },
                                    )
                                    addView(
                                        text(
                                            label, 12f,
                                            MainActivity.COLOR_MUTED,
                                        ).apply {
                                            maxLines = 1
                                            ellipsize = android.text
                                                .TextUtils.TruncateAt.END
                                            layoutParams =
                                                LinearLayout
                                                    .LayoutParams(
                                                        0, -2, 1f,
                                                    )
                                                    .apply {
                                                        leftMargin = dp(6)
                                                        rightMargin = dp(8)
                                                    }
                                        },
                                    )
                                },
                        )
                    }
                    if (rowSegments.size == 1) {
                        addView(
                            View(this@appUsageStackedSection).apply {
                                layoutParams =
                                    LinearLayout.LayoutParams(0, -2, 1f)
                            },
                        )
                    }
                },
            )
        }
    }
}
/** Top-3 + 기타 segments for [appUsageStackedSection]. */
internal fun MainActivity.appUsageStackedSection(
    headerLeft: String,
    totalSec: Long,
    topUsage: List<AppUsage.Entry>,
): LinearLayout {
    val colors = listOf(
        0xFF3182F6.toInt(), 0xFF00B8A9.toInt(), 0xFFFF8A5B.toInt(),
    )
    val segments = topUsage.mapIndexed { index, entry ->
        Triple(
            "${entry.label} ${AppUsage.durationLabel(entry.seconds)}",
            entry.seconds,
            colors[index],
        )
    }.toMutableList()
    val otherSec = (totalSec - topUsage.sumOf { it.seconds })
        .coerceAtLeast(0L)
    if (otherSec > 0L) {
        segments += Triple(
            "기타 ${AppUsage.durationLabel(otherSec)}",
            otherSec,
            0xFFB0B8C1.toInt(),
        )
    }
    return appUsageStackedSection(
        headerLeft = headerLeft,
        headerRight = "앱 합계 ${AppUsage.durationLabel(totalSec)}",
        segments = segments,
    )
}
