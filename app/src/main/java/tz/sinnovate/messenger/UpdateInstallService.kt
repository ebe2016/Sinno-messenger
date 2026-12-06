/*
 * File: UpdateInstallService.kt
 * Purpose: Keep the A027 install-progress notification visible in the background.
 * What it does: A short data-sync foreground service started while an update is
 *               downloading, verifying or opening the installer. It posts the same
 *               notification as UpdateProgress and stops itself when the run ends.
 */
package tz.sinnovate.messenger

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

class UpdateInstallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        UpdateProgress.bind(this)
        val n = UpdateProgress.notification(this)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(UpdateProgress.NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(UpdateProgress.NOTIF_ID, n)
            }
        } catch (_: Exception) {
            try { startForeground(UpdateProgress.NOTIF_ID, n) } catch (_: Exception) { }
        }
        if (!UpdateProgress.isBusy) {
            try { stopForeground(false) } catch (_: Exception) { }
            stopSelf()
        }
        return START_STICKY
    }
}
