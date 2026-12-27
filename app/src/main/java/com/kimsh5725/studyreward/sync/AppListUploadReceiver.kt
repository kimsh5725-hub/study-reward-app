package com.kimsh5725.studyreward.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * After this app is updated (MY_PACKAGE_REPLACED) or the device
 * reboots, force-publish the installed-app list right away instead
 * of waiting for the child to open the app or for the guard
 * heartbeat (2026-12-27: 나은이폰 업데이트 후 앱 목록이 안 올라옴).
 * No-op on a parent device (no paired device id).
 */
class AppListUploadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_BOOT_COMPLETED
        ) {
            return
        }
        val deviceId = FamilyAuth.pairedDeviceId(context) ?: return
        DeviceAppPolicySync.publishAndApply(
            context, deviceId, forceInstalled = true,
        )
    }
}
