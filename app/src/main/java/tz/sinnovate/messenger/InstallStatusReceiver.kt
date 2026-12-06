/*
 * File: InstallStatusReceiver.kt
 * Purpose: Receive PackageInstaller session status even if Settings is not in front (A027).
 * What it does: Updates the shared UpdateProgress state (Installed / Failed / Cancelled
 *               / Opening installer…) and starts Android's confirm screen when needed.
 */
package tz.sinnovate.messenger

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        UpdateProgress.handleInstallerStatus(context, intent)
    }
}
