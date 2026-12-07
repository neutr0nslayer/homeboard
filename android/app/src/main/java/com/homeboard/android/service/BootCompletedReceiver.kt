package com.homeboard.android.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Optionally starts the embedded HomeBoard server after device reboot when
 * the user has enabled "Start Server on Boot" in the host app settings.
 *
 * Note: Android TV and OEM battery managers vary in whether they allow
 * foreground services to start directly from BOOT_COMPLETED.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = ServerPreferences(context)
        if (!prefs.getStartOnBoot()) return
        runCatching {
            HomeBoardServerService.start(context, prefs.getPort())
        }
    }
}
