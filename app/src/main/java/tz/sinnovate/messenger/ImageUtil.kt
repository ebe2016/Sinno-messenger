/*
 * File: ImageUtil.kt
 * Purpose: Prepares photos so the AI can look at them.
 * What it does: Shrinks a photo to at most 1024 px and turns it into base64 JPEG text for the AI;
 *               checks whether the app may read the phone's photos; and finds the photos WhatsApp
 *               auto-downloaded into its "WhatsApp Images" folder around the time a photo message
 *               arrived (used for live auto-replies).
 * Created: 2026-12-05 (ver003)
 */
package tz.sinnovate.messenger

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import java.io.ByteArrayOutputStream

object ImageUtil {

    private const val MAX_SIDE = 1024

    // [P001] Is this message just a photo placeholder from a notification (e.g. "📷 Photo")?
    fun isPhotoText(text: String): Boolean = text.trimStart().startsWith("📷")

    // [P002] The permission Android needs to read photos (depends on Android version)
    fun photoPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE

    fun canReadPhotos(ctx: Context): Boolean =
        ctx.checkSelfPermission(photoPermission()) == PackageManager.PERMISSION_GRANTED

    // A049: Android 14+ lets the user share only "selected photos"; then new WhatsApp photos are invisible
    enum class Access { FULL, PARTIAL, NONE }

    fun access(ctx: Context): Access = when {
        canReadPhotos(ctx) -> Access.FULL
        Build.VERSION.SDK_INT >= 34 &&
            ctx.checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") ==
            PackageManager.PERMISSION_GRANTED -> Access.PARTIAL
        else -> Access.NONE
    }

    // What to ask for on the Allow button (Android 14+ also needs the "selected" permission listed)
    fun permissionRequest(): Array<String> =
        if (Build.VERSION.SDK_INT >= 34)
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        else arrayOf(photoPermission())

    // Plain reasons shown on the Quick actions status line; fix = which one-tap button to offer
    const val FIX_NONE = ""
    const val FIX_PERMISSION = "perm"
    const val FIX_AUTODOWNLOAD = "autodl"

    fun reasonNoPermission(a: Access): String =
        if (a == Access.PARTIAL)
            "Photo not read: Android only lets SINNO see the photos you selected. Allow all photos."
        else "Photo not read: no photo permission. Allow photo access."

    const val REASON_NO_FILE =
        "Photo not read: WhatsApp has not saved it on the phone. Turn on photo auto-download in WhatsApp " +
        "(Settings → Storage and data → Media auto-download)."
    const val REASON_CLASH = "Photo not read: another chat sent a photo at the same moment, so it was skipped to avoid mixing them up."

    // [P003] Photo bytes -> small JPEG -> base64 text (null if it is not a readable picture)
    fun toBase64Jpeg(bytes: ByteArray, maxSide: Int = MAX_SIDE): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        val sized = if (scale < 1f)
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        else bmp
        val out = ByteArrayOutputStream()
        sized.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun uriToBase64(ctx: Context, uri: Uri): String? = try {
        ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { toBase64Jpeg(it) }
    } catch (e: Exception) {
        null
    }

    // [P004] Newest received WhatsApp photos added since `sinceMs` (newest first, at most `max`)
    fun recentWhatsAppPhotos(ctx: Context, pkg: String, sinceMs: Long, max: Int): List<Uri> {
        if (!canReadPhotos(ctx)) return emptyList()
        val folder = if (pkg == WaListenerService.WAB) "WhatsApp Business Images" else "WhatsApp Images"
        val pathCol = if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.RELATIVE_PATH
                      else @Suppress("DEPRECATION") MediaStore.Images.Media.DATA
        val proj = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, pathCol)
        val sel = "${MediaStore.Images.Media.DATE_ADDED} >= ? AND $pathCol LIKE ?"
        val args = arrayOf((sinceMs / 1000).toString(), "%/$folder/%")
        val out = mutableListOf<Uri>()
        try {
            ctx.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, sel, args,
                "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val pCol = c.getColumnIndexOrThrow(pathCol)
                while (c.moveToNext() && out.size < max) {
                    val path = c.getString(pCol) ?: ""
                    if (path.contains("/Sent/")) continue          // photos you sent, not received
                    out.add(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(idCol)))
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return out
    }
}
