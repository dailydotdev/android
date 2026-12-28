package dev.daily

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.URLUtil
import androidx.core.content.getSystemService
import java.io.File
import java.io.IOException

class FileSaver(private val context: Context) {
    fun download(uri: Uri, userAgent: String?, disposition: String?, type: String?) {
        val name = URLUtil.guessFileName(uri.toString(), disposition, type)
        val request = DownloadManager.Request(uri)
            .setTitle(name)
            .setMimeType(type)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        userAgent?.let { request.addRequestHeader("User-Agent", it) }
        // The member's cookies go to our own hosts only.
        if (Config.isShell(uri) || Config.isApi(uri)) {
            CookieManager.getInstance().getCookie(uri.toString())
                ?.let { request.addRequestHeader("Cookie", it) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        } else {
            request.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, name)
        }
        context.getSystemService<DownloadManager>()?.enqueue(request)
    }

    fun save(name: String, type: String, base64: String): Boolean {
        val safeName = File(name).name.ifBlank { "download" }
        return try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, type.ifBlank { "application/octet-stream" })
                }
                val resolver = context.contentResolver
                val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                resolver.openOutputStream(target)?.use { it.write(bytes) } ?: return false
            } else {
                File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), safeName)
                    .writeBytes(bytes)
            }
            true
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
