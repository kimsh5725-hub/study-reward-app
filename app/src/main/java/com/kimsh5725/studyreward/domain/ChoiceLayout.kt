package com.kimsh5725.studyreward.domain

/**
 * C03 choice layout (2026-12-23 compact pass): short choices go into a
 * 2x2 grid so the question and all choices fit with far less scroll;
 * long or sentence choices keep the full-width single column so text
 * is never squeezed. Pure decision, unit-tested; the view sizes live
 * in MainActivity (min height 56dp keeps the 48dp touch floor).
 */
object ChoiceLayout {

    /** Longest choice (chars) that still fits half width comfortably. */
    const val SHORT_CHOICE_MAX_CHARS = 10

    fun columnsFor(choices: List<String>): Int = when {
        choices.size !in 3..4 -> 1
        choices.any { it.contains('\n') || it.trim().length > SHORT_CHOICE_MAX_CHARS } -> 1
        else -> 2
    }
}
