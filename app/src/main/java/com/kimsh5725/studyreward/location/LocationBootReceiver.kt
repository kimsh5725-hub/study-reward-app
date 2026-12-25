package com.kimsh5725.studyreward.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restart location collection after reboot when both switches stay on. */
class LocationBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            LocationConsent.startIfAllowed(context)
        }
    }
}
