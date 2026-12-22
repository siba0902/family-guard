package com.familyguard.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts protection after the phone restarts or ReelStop is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (Prefs(context).enabled && Perms.allGranted(context)) {
                    try {
                        GuardService.start(context)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }
}
