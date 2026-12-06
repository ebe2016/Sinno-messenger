/*
 * File: UpdateInstalledReceiver.kt
 * Purpose: Notices when SINNOGRAM has just been replaced by a newer install (A025).
 * What it does: On MY_PACKAGE_REPLACED, records "Updated to A0xx" so the next screen and
 *               the install-progress notification can show Installed ✓.
 */
package tz.sinnovate.messenger

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class UpdateInstalledReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        UpdateProgress.onPackageReplaced(ctx)
    }
}
