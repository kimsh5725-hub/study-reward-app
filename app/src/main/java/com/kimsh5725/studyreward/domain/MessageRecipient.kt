package com.kimsh5725.studyreward.domain

/**
 * Who a child message is addressed to (2026-12-29 user choice:
 * 엄마/아빠/둘 다). Stored on the timeRequests document as
 * [MOM]/[DAD]/[BOTH]; legacy documents without the field count as
 * [BOTH], matching the old "both parents see it" behaviour.
 *
 * A parent whose kind (엄마/아빠, chosen at family registration) is
 * known only sees messages addressed to them or to both. A parent
 * with no kind recorded sees everything, so a message is never
 * silently lost.
 */
object MessageRecipient {

    const val MOM = "mom"
    const val DAD = "dad"
    const val BOTH = "both"

    /** Unknown/missing values fall back to [BOTH]. */
    fun normalize(raw: String?): String = when (raw) {
        MOM, DAD, BOTH -> raw
        else -> BOTH
    }

    /** Display label: 엄마 / 아빠 / 엄마·아빠. */
    fun label(recipient: String): String = when (normalize(recipient)) {
        MOM -> "엄마"
        DAD -> "아빠"
        else -> "엄마·아빠"
    }

    /**
     * Whether a parent of [parentKind] (엄마/아빠, null when unset)
     * should see a message addressed to [recipient].
     */
    fun visibleTo(recipient: String, parentKind: String?): Boolean =
        when (parentKind) {
            "엄마" -> normalize(recipient) != DAD
            "아빠" -> normalize(recipient) != MOM
            else -> true
        }
}
