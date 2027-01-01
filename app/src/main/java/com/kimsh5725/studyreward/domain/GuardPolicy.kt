package com.kimsh5725.studyreward.domain

/**
 * C05 lock watchdog policy (DESIGN.md §9.10, SCREEN_PLAN.md v1.2 §6.8).
 *
 * Pure logic, no Android dependencies, so the notification/lock rules the
 * user fixed on 2026-12-23 are unit-testable:
 *  1. A notification merely arriving never locks anything.
 *  2. While locked, only an actual foreground switch to a non-allowed app
 *     triggers an immediate re-lock.
 *  3. While unlocked, an expired app that actually comes to the foreground
 *     (notification tap or auto-launch) gets a short grace countdown, then
 *     the lock screen covers it / returns home. Leaving within the grace
 *     period is a normal cancel and is not logged as an escape.
 *  4. Three or more re-entries within one minute skip the grace period.
 */
enum class GuardTrigger { NOTIFICATION_CLICK, AUTO_LAUNCH, OTHER }

enum class GuardAction { IGNORE, ALLOW, RELOCK_NOW, GRACE_THEN_RECOVER, RECOVER_NOW }

data class GuardDecision(
    val action: GuardAction,
    val graceMs: Long = 0,
    val trigger: GuardTrigger = GuardTrigger.OTHER,
    /** True only when this must be recorded as GUARD_ESCAPED. */
    val logEscaped: Boolean = false,
)

/** Tunable guard values, kept separate so they can change without
 *  restructuring callers (user direction 2026-12-23). Parent settings
 *  can later supply a custom config; defaults are the agreed values. */
data class GuardConfig(
    val graceMs: Long = 2_500L,
    val repeatWindowMs: Long = 60_000L,
    val repeatLimit: Int = 3,
    val clickMatchWindowMs: Long = 3_000L,
    // v0.10.39: 1s poll so metering/deduction is visible per
    // second (user 2026-12-25). Screen-off still pauses entirely
    // and heartbeat writes stay throttled to 1/minute.
    val pollMs: Long = 1_000L,
)

object GuardPolicy {
    /**
     * Safety packages that must stay reachable while locked
     * (2026-12-30 safety patch): phone/in-call, SMS, emergency,
     * Samsung Pay/Wallet (user choice 2026-12-31: always allowed
     * while locked, like phone/messages, so a locked child phone
     * can still pay), and the update/install path so a fixed
     * build can always be installed over a locked device.
     * GuardState adds the actual default dialer/SMS/IME and
     * resolved installer on top.
     */
    val SAFETY_PACKAGES: Set<String> = setOf(
        // 전화·통화 중 화면·긴급전화
        "com.samsung.android.dialer",
        "com.google.android.dialer",
        "com.android.dialer",
        "com.samsung.android.incallui",
        "com.android.incallui",
        "com.android.server.telecom",
        // 전화·연락처 보조 화면 (2027-01-02 전수점검): 본체만
        // 허용하면 연락처 탭·통화 설정으로 넘어가는 순간
        // 보조 패키지가 전경이 돼 재잠금됐다.
        "com.samsung.android.app.telephonyui",
        "com.samsung.android.app.contacts",
        "com.samsung.android.contacts",
        "com.android.contacts",
        "com.google.android.contacts",
        "com.android.emergency",
        "com.samsung.android.emergency",
        // 문자
        "com.samsung.android.messaging",
        "com.google.android.apps.messaging",
        "com.android.mms",
        // 삼성페이/삼성월렛 본체 + 결제 프레임워크·인증(패스).
        // 본체만 열면 결제 화면에서 보조 패키지로 넘어갈 때
        // 잠금이 다시 덮으므로 셋을 함께 항상 허용한다.
        "com.samsung.android.spay",
        "com.samsung.android.spayfw",
        "com.samsung.android.samsungpass",
        // 업데이트·설치기
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.android.vending",
        "com.sec.android.app.samsungapps",
        "com.wssyncmldm",
        "com.samsung.android.softwareupdate",
        "com.google.android.gms",
    )

    fun isSafetyPackage(pkg: String): Boolean = pkg in SAFETY_PACKAGES

    /**
     * Transient system surfaces (2027-01-02 전수점검): notification
     * shade, app chooser, permission and file pickers. These are
     * not apps the child chose; when they flash over an allowed
     * app the lock must not slam shut (전화·문자 쓰다 재잠금).
     * They are NOT safety packages: no lock-screen shortcut and
     * no blanket allow -- LockGuardService only defers
     * enforcement briefly when the previous stable app was
     * allowed/own, and a restricted app behind them still locks
     * at once. Metering never charges them (see isChargeExempt).
     */
    val TRANSIENT_PACKAGES: Set<String> = setOf(
        "com.android.systemui",
        "com.android.intentresolver",
        "android",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.android.documentsui",
        "com.google.android.documentsui",
        "com.google.android.providers.media.module",
        "com.android.providers.media.module",
    )

    fun isTransientPackage(pkg: String): Boolean =
        pkg in TRANSIENT_PACKAGES

    /**
     * Packages whose use never consumes the time pool
     * (2027-01-01 user report): a parent-allowed app is free
     * whether time remains or the device is locked -- before
     * this, allowed apps were free only while locked, so an
     * allowed class app still drained the pool while time
     * remained. Safety packages (phone/pay/installer) are
     * likewise always free. Usage records still accumulate;
     * only charging is exempt.
     */
    fun isChargeExempt(pkg: String, allowedPackages: Set<String>): Boolean =
        pkg in allowedPackages || isSafetyPackage(pkg) ||
            isTransientPackage(pkg)

    val DEFAULT_CONFIG = GuardConfig()
    const val GRACE_MS = 2_500L
    const val REPEAT_WINDOW_MS = 60_000L
    const val REPEAT_LIMIT = 3
    const val CLICK_MATCH_WINDOW_MS = 3_000L

    /** Rule 1: a passing notification changes nothing. */
    fun onNotificationReceived(): GuardDecision = GuardDecision(GuardAction.IGNORE)

    /**
     * Trigger estimation is best-effort: Android has no official API that
     * separates a notification tap from an auto-launch. A notification
     * removed-by-click for the same package within [CLICK_MATCH_WINDOW_MS]
     * counts as a tap; an explicit auto-launch hint counts as auto-launch;
     * anything else stays OTHER rather than guessing.
     */
    fun estimateTrigger(
        pkg: String,
        lastClickPkg: String?,
        lastClickAtMs: Long,
        nowMs: Long,
        autoLaunchHint: Boolean = false,
        config: GuardConfig = DEFAULT_CONFIG,
    ): GuardTrigger = when {
        pkg == lastClickPkg && nowMs - lastClickAtMs in 0..config.clickMatchWindowMs ->
            GuardTrigger.NOTIFICATION_CLICK
        autoLaunchHint -> GuardTrigger.AUTO_LAUNCH
        else -> GuardTrigger.OTHER
    }

    fun onForeground(
        pkg: String,
        ownPkg: String,
        locked: Boolean,
        allowedPackages: Set<String>,
        expiredPackages: Set<String>,
        recentEscapeAtMs: List<Long>,
        nowMs: Long,
        trigger: GuardTrigger = GuardTrigger.OTHER,
        config: GuardConfig = DEFAULT_CONFIG,
    ): GuardDecision {
        if (pkg == ownPkg || isSafetyPackage(pkg)) {
            return GuardDecision(GuardAction.ALLOW, trigger = trigger)
        }
        if (locked) {
            return if (pkg in allowedPackages) {
                GuardDecision(GuardAction.ALLOW, trigger = trigger)
            } else {
                GuardDecision(GuardAction.RELOCK_NOW, trigger = trigger, logEscaped = true)
            }
        }
        if (pkg in expiredPackages) {
            val recent = recentEscapeAtMs.count { nowMs - it in 0 until config.repeatWindowMs }
            // This entry is the (recent + 1)-th; the limit-th one is instant.
            return if (recent + 1 >= config.repeatLimit) {
                GuardDecision(GuardAction.RECOVER_NOW, trigger = trigger, logEscaped = true)
            } else {
                GuardDecision(
                    GuardAction.GRACE_THEN_RECOVER,
                    graceMs = config.graceMs,
                    trigger = trigger,
                    logEscaped = false, // logged only if still foreground at expiry
                )
            }
        }
        return GuardDecision(GuardAction.ALLOW, trigger = trigger)
    }

    /**
     * Picture-in-picture windows float above every other window,
     * including the lock screen, so the foreground-package checks
     * above never see them (2026-12-31 report: time ran out, the
     * lock screen came up, and the PiP video kept playing on top
     * of it). While locked, a PiP window from any package that is
     * not allowed while locked must have its playback paused.
     * Returns the offending packages; empty means leave PiP alone.
     */
    fun pictureInPicturePackagesToPause(
        locked: Boolean,
        pipPackages: Collection<String>,
        ownPkg: String,
        allowedPackages: Set<String>,
    ): Set<String> {
        if (!locked) return emptySet()
        return pipPackages.filterTo(mutableSetOf()) { pkg ->
            pkg != ownPkg && pkg !in allowedPackages && !isSafetyPackage(pkg)
        }
    }

    /**
     * Which package metering should charge this tick. A PiP video
     * keeps playing while the foreground is this app, the launcher
     * or a lock-allowed app, so charging only the foreground
     * package let PiP viewing drain nothing (2026-12-31 review).
     * When the foreground is a real restricted app it already
     * drains the pool, so it keeps the charge. Charge-exempt
     * packages (parent-allowed apps and safety phone/pay) in
     * PiP never become the charge target either: an allowed
     * app playing in PiP is still free (2027-01-01).
     */
    fun pictureInPictureMeterPackage(
        foregroundPkg: String?,
        pipPackages: Collection<String>,
        ownPkg: String,
        allowedPackages: Set<String>,
        launcherPackages: Set<String> = emptySet(),
    ): String? {
        val pip = pipPackages.firstOrNull { pkg ->
            pkg != ownPkg && !isChargeExempt(pkg, allowedPackages)
        } ?: return foregroundPkg
        return if (foregroundPkg == null || foregroundPkg == ownPkg ||
            isChargeExempt(foregroundPkg, allowedPackages) ||
            foregroundPkg in launcherPackages ||
            foregroundPkg == "com.android.systemui"
        ) {
            pip
        } else {
            foregroundPkg
        }
    }

    /** Grace countdown finished: recover + log only if still in that app. */
    fun onGraceExpired(stillForeground: Boolean, trigger: GuardTrigger): GuardDecision =
        if (stillForeground) {
            GuardDecision(GuardAction.RECOVER_NOW, trigger = trigger, logEscaped = true)
        } else {
            GuardDecision(GuardAction.IGNORE, trigger = trigger, logEscaped = false)
        }
}
