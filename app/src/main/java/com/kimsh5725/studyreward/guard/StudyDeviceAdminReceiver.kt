package com.kimsh5725.studyreward.guard

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.kimsh5725.studyreward.domain.LockEventType

/**
 * App-deletion protection (SCREEN_PLAN §0.2-18): MVP uses Device
 * Admin, not Device Owner. While active, the app cannot be
 * uninstalled until a parent deactivates it in system settings.
 *
 * OS limit, stated to parents in P08: if someone finishes the
 * deactivation in system settings, deletion becomes possible again;
 * this receiver only guarantees the attempt is warned about and
 * logged immediately (ADMIN_DISABLED), independent of the heartbeat
 * interval.
 */
class StudyDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        GuardState.appendEvent(context, LockEventType.ADMIN_ENABLED)
    }

    /**
     * Warning shown by the system on the deactivation screen. This
     * is the last chance to tell the child this is a parent decision.
     */
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "풀고놀이 삭제 방지를 끄려고 해요. 부모님이 정한 보호예요. " +
            "끄면 이 기록이 부모님께 바로 남아요."

    override fun onDisabled(context: Context, intent: Intent) {
        GuardState.appendEvent(context, LockEventType.ADMIN_DISABLED)
    }

    companion object {
        fun component(context: Context): ComponentName =
            ComponentName(context, StudyDeviceAdminReceiver::class.java)
    }
}
