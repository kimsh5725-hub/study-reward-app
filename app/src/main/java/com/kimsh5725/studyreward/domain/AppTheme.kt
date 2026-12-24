package com.kimsh5725.studyreward.domain

/**
 * Design-system themes (2026-12-24, pickle mockups in docs/design):
 * one shared layout (borderless white cards, one-line rows with a
 * chevron, bottom tab/save bar) with three token sets the parent
 * and the child can each pick on their own device.
 *
 * 1 CREAM (default): warm cream background, coral point.
 * 2 TOSS: clean white/grey, blue point, bold number hierarchy.
 * 3 KIDS: clean white + teal for the parent, pastel + coral
 *   action buttons for the child.
 *
 * Colours are ARGB ints so this stays pure domain code (no Android
 * Color dependency) and unit tests can pin the token values.
 */
enum class AppTheme(val label: String, val description: String) {
    CREAM("1안 따뜻한 크림·코랄", "크림 배경에 코랄 포인트"),
    TOSS("2안 토스풍 화이트", "초깔끔 화이트에 블루 포인트"),
    KIDS("3안 듀오링고풍 키즈", "부모는 틸, 자녀는 파스텔·코랄"),
    ;

    data class Tokens(
        val bg: Int,
        val card: Int,
        val ink: Int,
        val muted: Int,
        /** Hairline divider inside cards / pale card edge. */
        val border: Int,
        val primary: Int,
        val primaryDark: Int,
        /** Text/icon colour on top of [primary] (contrast token). */
        val onPrimary: Int,
        val selectedBg: Int,
        val track: Int,
        val mint: Int,
        val mintBg: Int,
        val pinkBg: Int,
        val success: Int,
        val danger: Int,
        val accentBg: Int,
        val accentBorder: Int,
        val accentInk: Int,
        val cardRadiusDp: Int,
        val buttonRadiusDp: Int,
    )

    fun tokens(childRole: Boolean): Tokens = when (this) {
        CREAM -> Tokens(
            bg = 0xFFFFF7EE.toInt(),
            card = 0xFFFFFFFF.toInt(),
            ink = 0xFF2D2825.toInt(),
            muted = 0xFF8A7F76.toInt(),
            border = 0xFFEFE7DE.toInt(),
            primary = 0xFFFF7E5F.toInt(),
            primaryDark = 0xFFE85D3D.toInt(),
            onPrimary = 0xFFFFFFFF.toInt(),
            selectedBg = 0xFFFFF0E8.toInt(),
            track = 0xFFFFE3D3.toInt(),
            mint = 0xFF2FBFA5.toInt(),
            mintBg = 0xFFE6F7F3.toInt(),
            pinkBg = 0xFFFFE9EC.toInt(),
            success = 0xFF15803D.toInt(),
            danger = 0xFFDC2626.toInt(),
            accentBg = 0xFFFFFBEB.toInt(),
            accentBorder = 0xFFFDE68A.toInt(),
            accentInk = 0xFF92400E.toInt(),
            cardRadiusDp = 20,
            buttonRadiusDp = 14,
        )
        TOSS -> Tokens(
            bg = 0xFFF2F4F6.toInt(),
            card = 0xFFFFFFFF.toInt(),
            ink = 0xFF191F28.toInt(),
            muted = 0xFF6B7684.toInt(),
            border = 0xFFE5E8EB.toInt(),
            primary = 0xFF3182F6.toInt(),
            primaryDark = 0xFF1B64DA.toInt(),
            onPrimary = 0xFFFFFFFF.toInt(),
            selectedBg = 0xFFE8F3FF.toInt(),
            track = 0xFFE5E8EB.toInt(),
            mint = 0xFF00A37A.toInt(),
            mintBg = 0xFFE6F7F1.toInt(),
            pinkBg = 0xFFFFE9EC.toInt(),
            success = 0xFF15803D.toInt(),
            danger = 0xFFDC2626.toInt(),
            accentBg = 0xFFFFFBEB.toInt(),
            accentBorder = 0xFFFDE68A.toInt(),
            accentInk = 0xFF92400E.toInt(),
            cardRadiusDp = 16,
            buttonRadiusDp = 12,
        )
        KIDS -> Tokens(
            bg = if (childRole) 0xFFEAF6F1.toInt() else 0xFFF4FAF8.toInt(),
            card = 0xFFFFFFFF.toInt(),
            ink = 0xFF173B36.toInt(),
            muted = 0xFF5F7A74.toInt(),
            border = 0xFFD7EDE5.toInt(),
            // Parent screens stay teal; the child home's main action
            // is the coral 3D-feel button from the mockup.
            primary = if (childRole) 0xFFFF7E5F.toInt() else 0xFF148F84.toInt(),
            primaryDark = if (childRole) 0xFFE85D3D.toInt() else 0xFF0E6E65.toInt(),
            onPrimary = 0xFFFFFFFF.toInt(),
            selectedBg = 0xFFE0F2EF.toInt(),
            track = 0xFFCDEAE3.toInt(),
            mint = 0xFF14B8A6.toInt(),
            mintBg = 0xFFE6F7F3.toInt(),
            pinkBg = 0xFFFFE9EC.toInt(),
            success = 0xFF15803D.toInt(),
            danger = 0xFFDC2626.toInt(),
            accentBg = 0xFFFFFBEB.toInt(),
            accentBorder = 0xFFFDE68A.toInt(),
            accentInk = 0xFF92400E.toInt(),
            cardRadiusDp = 22,
            buttonRadiusDp = 16,
        )
    }

    companion object {
        /** Stored value -> theme; anything unknown falls back to 1안. */
        fun parse(stored: String?): AppTheme =
            entries.firstOrNull { it.name == stored } ?: CREAM

        /** Parent and child keep separate local choices. */
        fun storageKey(parentRole: Boolean): String =
            if (parentRole) "theme_parent" else "theme_child"
    }
}
