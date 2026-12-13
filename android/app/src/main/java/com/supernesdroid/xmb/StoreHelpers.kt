package com.supernesdroid.xmb

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

object PrefsHelper {
    private const val PREFS = "xmb_store_prefs"
    private const val KEY_STORE_URL = "store_source_url"

    fun getStoreSourceUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val v = prefs.getString(KEY_STORE_URL, null)
        return if (v.isNullOrBlank()) StoreCatalog.DEFAULT_MINERVA_URL else v
    }

    fun setStoreSourceUrl(context: Context, url: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_STORE_URL, url.trim())
            .apply()
    }

    fun hasStoragePermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun getStoreDownloadDir(context: Context): File {
        if (hasStoragePermission(context)) {
            val snesDir = File(Environment.getExternalStorageDirectory(), "SNES")
            if (!snesDir.exists()) snesDir.mkdirs()
            if (snesDir.isDirectory && snesDir.canWrite()) {
                return snesDir
            }
        }
        return File(context.filesDir, "roms").apply { if (!exists()) mkdirs() }
    }
}

object HttpHelper {
    fun request(
        urlStr: String,
        postBody: ByteArray?,
        headers: Array<String>?,
        timeoutSeconds: Int,
        allowCompression: Boolean = false
    ): Array<Any?> {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutSeconds * 1000
                readTimeout = timeoutSeconds * 1000
                instanceFollowRedirects = true
                if (postBody != null) {
                    requestMethod = "POST"
                    doOutput = true
                } else {
                    requestMethod = "GET"
                }
                if (allowCompression) {
                    setRequestProperty("Accept-Encoding", "gzip")
                }
                headers?.forEach { h ->
                    val idx = h.indexOf(':')
                    if (idx > 0) {
                        setRequestProperty(h.substring(0, idx).trim(), h.substring(idx + 1).trim())
                    }
                }
            }
            if (postBody != null) {
                conn.outputStream.use { it.write(postBody) }
            }
            val code = conn.responseCode
            val msg = conn.responseMessage ?: ""
            val contentType = conn.contentType ?: ""
            val rawStream = if (code >= 400) conn.errorStream else conn.inputStream
            val encoding = conn.contentEncoding ?: ""
            val bytes = if (rawStream != null) {
                val stream = if (encoding.equals("gzip", ignoreCase = true)) GZIPInputStream(rawStream) else rawStream
                stream.use { ins ->
                    val bos = ByteArrayOutputStream()
                    val buf = ByteArray(16384)
                    var n: Int
                    while (ins.read(buf).also { n = it } > 0) bos.write(buf, 0, n)
                    bos.toByteArray()
                }
            } else {
                ByteArray(0)
            }
            conn.disconnect()
            arrayOf(code.toString(), msg, contentType, bytes)
        } catch (e: Exception) {
            arrayOf("-1", e.message ?: e.javaClass.simpleName, "", ByteArray(0))
        }
    }
}
