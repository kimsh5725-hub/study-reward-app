package com.kimsh5725.studyreward

import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 풀이노트·숫자 키패드 split out of MainActivity (2026-12-28):
 * MainActivity.kt had grown past the 512KB push limit of the
 * dalto-chat-mcp route again. Behaviour unchanged.
 */

/**
 * 풀이노트 section (2026-12-24): 접어두기/펼치기 + 크게보기/
 * 작게보기 toggles, inline height growth (no popup), pen /
 * 일부 지우개 mode toggle and 전체 지우기. Shared by the quiz
 * and 도전 문제 screens; strokes live in [sessionNotes].
 */
internal fun MainActivity.solutionNoteSection(noteKey: String): LinearLayout {
    val section = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }
    val noteView = SolutionNoteView(
        this, sessionNotes[noteKey] ?: "", readOnly = false,
    ) { encoded ->
        if (encoded.isBlank()) sessionNotes.remove(noteKey)
        else sessionNotes[noteKey] = encoded
    }
    noteView.background = rounded(MainActivity.COLOR_CARD, MainActivity.COLOR_BORDER, 16)

    // Scroll rail beside the canvas: the canvas itself eats
    // every drag (drawing), so without a non-drawing strip the
    // page cannot be scrolled while the note fills the viewport
    // (2026-12-24 user report). Dragging this strip scrolls.
    val scrollRail = text("↕\n스\n크\n롤", 13f, MainActivity.COLOR_MUTED, bold = true, center = true)
        .apply {
            gravity = Gravity.CENTER
            background = rounded(MainActivity.COLOR_MINT_BG, MainActivity.COLOR_BORDER, 16)
            contentDescription = "이 영역을 위아래로 밀면 화면이 스크롤돼요"
            layoutParams = LinearLayout.LayoutParams(dp(36), -1)
                .apply { leftMargin = dp(8) }
        }
    val noteRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    noteRow.addView(noteView)
    noteRow.addView(scrollRail)

    val toolRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    lateinit var penButton: Button
    lateinit var eraserButton: Button
    fun styleTools() {
        penButton.alpha = if (noteView.eraserMode) 0.45f else 1f
        eraserButton.alpha = if (noteView.eraserMode) 1f else 0.45f
    }
    penButton = compactButton(" 펜", heightDp = 44) {
        noteView.eraserMode = false; styleTools()
    }.apply {
        layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            .apply { rightMargin = dp(6) }
    }
    eraserButton = compactButton(" 일부 지우개", heightDp = 44) {
        noteView.eraserMode = true; styleTools()
    }.apply {
        layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            .apply { rightMargin = dp(6) }
    }
    toolRow.addView(penButton)
    toolRow.addView(eraserButton)
    toolRow.addView(
        compactButton("전체 지우기", heightDp = 44) {
            noteView.clear()
            sessionNotes.remove(noteKey)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
        },
    )
    styleTools()

    val head = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    head.addView(
        text("풀이노트", 16f, MainActivity.COLOR_INK, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        },
    )
    lateinit var collapseButton: Button
    lateinit var expandButton: Button
    fun renderNote() {
        collapseButton.text = if (noteCollapsed) "펼치기" else "접어두기"
        expandButton.text = if (noteExpanded) "작게보기" else "크게보기"
        expandButton.isEnabled = !noteCollapsed
        expandButton.alpha = if (noteCollapsed) 0.35f else 1f
        noteRow.visibility = if (noteCollapsed) View.GONE else View.VISIBLE
        toolRow.visibility = if (noteCollapsed) View.GONE else View.VISIBLE
        // 크게보기 height is capped by screen height: at a fixed
        // 520dp the canvas alone was taller than the scroll
        // viewport under the sticky prompt, so the tool row and
        // answer input below could never be reached by dragging
        // (2026-12-24 user report). The cap keeps part of what
        // follows visible as a scroll surface on any screen.
        val screenHeightDp = (resources.displayMetrics.heightPixels /
            resources.displayMetrics.density).toInt()
        val expandedDp = minOf(520, maxOf(300, screenHeightDp * 42 / 100))
        val noteHeightDp = if (noteExpanded) expandedDp else 220
        noteView.layoutParams = LinearLayout.LayoutParams(
            0,
            dp(noteHeightDp),
            1f,
        )
        scrollRail.layoutParams = LinearLayout.LayoutParams(
            dp(36),
            dp(noteHeightDp),
        ).apply { leftMargin = dp(8) }
        noteRow.layoutParams = LinearLayout.LayoutParams(-1, -2)
            .apply { bottomMargin = dp(8) }
    }
    collapseButton = compactButton("접어두기", heightDp = 40) {
        noteCollapsed = !noteCollapsed; renderNote()
    }.apply {
        layoutParams = LinearLayout.LayoutParams(dp(92), dp(40))
            .apply { rightMargin = dp(6) }
    }
    expandButton = compactButton("크게보기", heightDp = 40) {
        noteExpanded = !noteExpanded; renderNote()
    }.apply {
        layoutParams = LinearLayout.LayoutParams(dp(92), dp(40))
    }
    head.addView(collapseButton)
    head.addView(expandButton)
    section.addView(head.withBottomMargin(8))
    section.addView(noteRow)
    section.addView(toolRow.withBottomMargin(12))
    renderNote()
    return section
}

/**
 * Big in-app numeric keypad (Todo Math style) so the system keyboard
 * never covers the unit boxes. Taps go to whichever input is focused.
 */
internal fun MainActivity.numericKeypad(target: () -> EditText?): LinearLayout {
    val pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf(".", "0", "⌫"),
    )
    for (rowKeys in rows) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(10)
            }
        }
        for ((index, key) in rowKeys.withIndex()) {
            if (index > 0) {
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(10), -2)
                })
            }
            val keyView = TextView(this).apply {
                text = key
                textSize = 26f
                setTextColor(if (key == "⌫") MainActivity.COLOR_PRIMARY_DARK else MainActivity.COLOR_INK)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = ripple(MainActivity.COLOR_CARD, MainActivity.COLOR_BORDER, 20)
                elevation = dp(2).toFloat()
                isClickable = true
                isFocusable = false
                layoutParams = LinearLayout.LayoutParams(0, dp(60), 1f)
                setOnClickListener { keyView ->
                    keyView.performHapticFeedback(
                        HapticFeedbackConstants.KEYBOARD_TAP,
                    )
                    val input = target() ?: return@setOnClickListener
                    val current = input.text.toString()
                    input.setText(
                        when {
                            key == "⌫" -> current.dropLast(1)
                            key == "." && current.contains('.') -> current
                            key == "." && current.isEmpty() -> "0."
                            else -> current + key
                        },
                    )
                    input.setSelection(input.text.length)
                    // Debounced: serializing the whole draft on every
                    // key tap lagged more as answers piled up.
                    scheduleSaveQuizDraft()
                }
            }
            row.addView(keyView)
        }
        pad.addView(row)
    }
    return pad
}

/** Focused answer box gets a coral border; system keyboard stays away. */
internal fun MainActivity.styleAnswerInput(input: EditText, focused: Boolean) {
    input.background = rounded(
        if (focused) MainActivity.COLOR_SELECTED_BG else MainActivity.COLOR_CARD,
        if (focused) MainActivity.COLOR_PRIMARY else MainActivity.COLOR_BORDER,
        20,
        strokeDp = 2,
    )
}
