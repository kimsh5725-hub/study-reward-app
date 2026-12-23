package com.kimsh5725.studyreward.guard

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Records only notification *taps* (removed with REASON_CLICK) so the
 * watchdog can estimate a foreground switch's trigger. Notification
 * arrivals are ignored on purpose: a passing notification must never
 * lock anything (DESIGN.md §9.10 user rule, 2026-12-23).
 */
class GuardNotificationListener : NotificationListenerService() {

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        if (reason != REASON_CLICK) return
        val pkg = sbn?.packageName ?: return
        GuardState.recordNotificationClick(this, pkg, System.currentTimeMillis())
    }
}
