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
 *
 * goAsync() is essential: the publish is asynchronous (auth +
 * Firestore write), and a plain onReceive return lets the system
 * kill the process before the write lands when the app was not
 * already running -- which is exactly the just-updated case.
 * No runtime permission is involved: launcher apps are visible
 * through the manifest <queries> MAIN/LAUNCHER declaration.
 */
class AppListUploadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_BOOT_COMPLETED
        ) {
            return
        }
        val appContext = context.applicationContext
        val deviceId = FamilyAuth.pairedDeviceId(appContext) ?: return
        val pending = goAsync()
        try {
            DeviceAppPolicySync.publishAndApply(
                appContext, deviceId, forceInstalled = true,
            ) {
                pending.finish()
            }
        } catch (e: Exception) {
            pending.finish()
        }
    }
}
