package com.supernesdroid.xmb

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object AchievementBadges {
    private const val MAX_CACHE_BYTES = 8 * 1024 * 1024
    private const val TIMEOUT_MS = 10000

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pending = HashMap<String, MutableList<Pair<WeakReference<ImageView>, String>>>()
    private val executor = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun load(url: String?, imageView: ImageView) {
        imageView.tag = url
        if (url.isNullOrEmpty()) {
            imageView.setImageBitmap(null)
            return
        }

        cache.get(url)?.let {
            imageView.setImageBitmap(it)
            return
        }

        imageView.setImageBitmap(null)
        synchronized(pending) {
            val already = pending.containsKey(url)
            pending.getOrPut(url) { mutableListOf() }.add(WeakReference(imageView) to url)
            if (already) return
        }

        executor.execute {
            var bmp: Bitmap? = null
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    setRequestProperty("User-Agent", "SuperNesDroid-XMB/1.0")
                }
                if (conn.responseCode in 200..299) {
                    conn.inputStream.use { ins -> bmp = BitmapFactory.decodeStream(ins) }
                }
                conn.disconnect()
            } catch (_: Throwable) {}

            val result = bmp
            if (result != null) {
                cache.put(url, result)
            }
            val targets = synchronized(pending) { pending.remove(url) } ?: return@execute
            if (result != null) {
                mainHandler.post {
                    for ((ref, expectedUrl) in targets) {
                        val iv = ref.get() ?: continue
                        if (iv.tag == expectedUrl) {
                            iv.setImageBitmap(result)
                        }
                    }
                }
            }
        }
    }
}
