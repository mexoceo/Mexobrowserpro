package com.mexo.browser.core

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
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
}
