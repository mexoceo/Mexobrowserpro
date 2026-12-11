package com.mexo.browser.core

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import java.io.File
import java.io.FileOutputStream
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.Toast

object DownloadHelper {

    const val FOLDER = "MexoBrowser"

    /** Enqueues a download with the system DownloadManager. Returns the download id, or -1. */
    fun enqueue(
        context: Context,
        url: String,
        suggestedFilename: String?,
        mimeType: String?,
        userAgent: String?,
        showNotification: Boolean = true
    ): Long {
        return try {
            val filename = suggestedFilename?.takeIf { it.isNotBlank() }
                ?: URLUtil.guessFileName(url, null, mimeType)
                ?: "download_${System.currentTimeMillis()}"
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(filename)
                setDescription("Downloading with Mexo Browser")
                if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                val cookie = CookieManager.getInstance().getCookie(url)
                if (!cookie.isNullOrBlank()) addRequestHeader("Cookie", cookie)
                if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                setNotificationVisibility(
                    if (showNotification) DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                    else DownloadManager.Request.VISIBILITY_VISIBLE
                )
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "$FOLDER/$filename")
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
            }
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val id = dm.enqueue(request)
            Toast.makeText(context, "Downloading $filename", Toast.LENGTH_SHORT).show()
            id
        } catch (e: Exception) {
            Toast.makeText(context, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
            -1L
        }
    }

    /**
     * Saves raw bytes into Download/MexoBrowser. Used for blob: and data:
     * downloads, which the system DownloadManager cannot fetch because the
     * bytes only exist inside the page. Returns true on success.
     */
    fun saveBytes(
        context: Context,
        filename: String,
        mimeType: String?,
        bytes: ByteArray
    ): Boolean {
        val safeName = filename.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "download_${System.currentTimeMillis()}" }
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    if (!mimeType.isNullOrBlank()) put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER
                    )
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                ) ?: return false
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: return false
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    FOLDER
                )
                if (!dir.exists()) dir.mkdirs()
                FileOutputStream(File(dir, safeName)).use { it.write(bytes) }
            }
            Toast.makeText(context, "Saved $safeName to Downloads", Toast.LENGTH_SHORT).show()
            true
        } catch (e: Exception) {
            Toast.makeText(context, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
            false
        }
    }

    /** Decodes a data: URL and saves it. Returns true if it was handled. */
    fun saveDataUrl(context: Context, url: String, suggestedFilename: String?): Boolean {
        return try {
            val comma = url.indexOf(',')
            if (comma < 0) return false
            val meta = url.substring(5, comma) // after "data:"
            val payload = url.substring(comma + 1)
            val mime = meta.substringBefore(';').ifBlank { "text/plain" }
            val bytes = if (meta.contains("base64")) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                Uri.decode(payload).toByteArray(Charsets.UTF_8)
            }
            if (bytes.size > MAX_INLINE_BYTES) {
                Toast.makeText(context, "File is too large to download this way", Toast.LENGTH_LONG).show()
                return true
            }
            val name = suggestedFilename?.takeIf { it.isNotBlank() }
                ?: ("download_${System.currentTimeMillis()}." +
                    (mime.substringAfter('/', "bin").substringBefore(';')))
            saveBytes(context, name, mime, bytes)
            true
        } catch (e: Exception) {
            Toast.makeText(context, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
            true
        }
    }

    /** Cap for blob:/data: downloads held in memory (64 MB). */
    const val MAX_INLINE_BYTES = 64 * 1024 * 1024
}
