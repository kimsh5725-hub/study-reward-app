package com.kimsh5725.studyreward.guard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.kimsh5725.studyreward.domain.GuardPolicy as Policy
import com.kimsh5725.studyreward.domain.GuardAction
import com.kimsh5725.studyreward.domain.GuardPolicy
import com.kimsh5725.studyreward.domain.LockEventType

/**
 * Soft-lock watchdog (DESIGN.md §9.10, SCREEN_PLAN.md §6.8).
 *
 * Three layers, fastest first:
 *  1. Accessibility window-state events: react to an actual foreground
 *     switch within ~300ms.
 *  2. A 2-second poll of the active window package, in case an event was
 *     missed (also refreshes the heartbeat the parent timeline reads).
 *  3. (Later step) alarm-based checks for when this service is killed;
 *     the heartbeat gap itself is shown as "확인 불가 구간" meanwhile.
 *
 * A notification arriving never reaches this service as a lock trigger:
 * only foreground transitions are judged, via [GuardPolicy].
 */
class LockGuardService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastForegroundPkg: String? = null
    private var gracePkg: String? = null
    private var graceStartedAtMs = 0L

    private val poll = object : Runnable {
        override fun run() {
            GuardState.heartbeat(this@LockGuardService, System.currentTimeMillis())
            val pkg = rootInActiveWindow?.packageName?.toString()
            if (pkg != null && pkg != lastForegroundPkg) {
                onForeground(pkg)
            }
            handler.postDelayed(this, Policy.DEFAULT_CONFIG.pollMs)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == lastForegroundPkg) return
        onForeground(pkg)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        super.onDestroy()
    }

    private fun onForeground(pkg: String) {
        val now = System.currentTimeMillis()
        val previous = lastForegroundPkg
        lastForegroundPkg = pkg

        // Leaving the grace app in time is a normal cancel, not an escape.
        if (gracePkg != null && pkg != gracePkg) {
            gracePkg = null
            handler.removeCallbacksAndMessages(GRACE_TOKEN)
        }
        if (pkg == packageName || pkg == previous) return

        val (clickPkg, clickAt) = GuardState.lastNotificationClick(this)
        val trigger = GuardPolicy.estimateTrigger(pkg, clickPkg, clickAt, now)
        val decision = GuardPolicy.onForeground(
            pkg = pkg,
            ownPkg = packageName,
            locked = GuardState.isLocked(this),
            allowedPackages = GuardState.effectiveAllowedPackages(this),
            expiredPackages = GuardState.expiredPackages(this),
            recentEscapeAtMs = GuardState.recentEscapes(this),
            nowMs = now,
            trigger = trigger,
        )
        when (decision.action) {
            GuardAction.RELOCK_NOW -> {
                GuardState.recordEscape(this, now)
                GuardState.appendEvent(
                    this, LockEventType.GUARD_ESCAPED, pkg, decision.trigger,
                    recoverMs = 0, atMs = now,
                )
                showLock()
            }
            GuardAction.RECOVER_NOW -> {
                GuardState.recordEscape(this, now)
                GuardState.appendEvent(
                    this, LockEventType.GUARD_ESCAPED, pkg, decision.trigger,
                    recoverMs = 0, atMs = now,
                )
                showLock()
            }
            GuardAction.GRACE_THEN_RECOVER -> {
                Toast.makeText(
                    this,
                    "시간이 끝난 앱이에요 · 잠시 뒤 잠금으로 돌아가요",
                    Toast.LENGTH_SHORT,
                ).show()
                gracePkg = pkg
                graceStartedAtMs = now
                handler.postAtTime(
                    {
                        val still = rootInActiveWindow?.packageName?.toString() == pkg
                        val expiry = GuardPolicy.onGraceExpired(still, decision.trigger)
                        gracePkg = null
                        if (expiry.action == GuardAction.RECOVER_NOW) {
                            val recoveredAt = System.currentTimeMillis()
                            GuardState.recordEscape(this, recoveredAt)
                            GuardState.appendEvent(
                                this, LockEventType.GUARD_ESCAPED, pkg, expiry.trigger,
                                recoverMs = recoveredAt - graceStartedAtMs,
                                atMs = recoveredAt,
                            )
                            showLock()
                        }
                    },
                    GRACE_TOKEN,
                    android.os.SystemClock.uptimeMillis() + decision.graceMs,
                )
            }
            GuardAction.ALLOW, GuardAction.IGNORE -> Unit
        }
    }

    private fun showLock() {
        startActivity(
            Intent(this, LockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
    }

    companion object {
        private const val GRACE_TOKEN = "guard_grace"
    }
}
