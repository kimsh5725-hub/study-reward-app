package com.kimsh5725.studyreward.update

/**
 * Release tag convention for the in-app updater (see docs/RELEASE.md):
 * tag `v<versionName>+<versionCode>`, e.g. `v0.2.0+2`.
 *
 * versionCode is the only comparison key: Android refuses to install an
 * APK whose versionCode is not higher than the installed one, and the
 * signing key must stay the same across releases.
 */
data class ReleaseVersion(
    val versionName: String,
    val versionCode: Int,
) {
    fun isNewerThan(currentVersionCode: Int): Boolean = versionCode > currentVersionCode

    companion object {
        fun parseTag(tag: String): ReleaseVersion? {
            val trimmed = tag.trim().removePrefix("v")
            val plus = trimmed.lastIndexOf('+')
            if (plus <= 0 || plus == trimmed.lastIndex) return null
            val name = trimmed.substring(0, plus)
            val code = trimmed.substring(plus + 1).toIntOrNull() ?: return null
            if (name.isBlank() || code <= 0) return null
            return ReleaseVersion(name, code)
        }
    }
}
