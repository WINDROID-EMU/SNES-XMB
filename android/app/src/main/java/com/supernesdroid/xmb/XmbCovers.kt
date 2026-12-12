package com.supernesdroid.xmb

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.Executors

object XmbCovers {

    private const val BASE_URL =
        "https://raw.githubusercontent.com/libretro-thumbnails/Nintendo_-_Super_Nintendo_Entertainment_System/master/Named_Boxarts/"

    private val memCache = LruCache<String, Bitmap>(120)
    private val failedKeys = Collections.synchronizedSet(HashSet<String>())
    private val pendingViews = HashMap<String, MutableList<Pair<WeakReference<ImageView>, String>>>()
    private val executor = Executors.newFixedThreadPool(6)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun loadInto(view: ImageView, title: String, fallbackAsset: String = "xmb/placeholders/game.png") {
        view.tag = title
        val key = sha1(title)

        memCache.get(key)?.let { bmp ->
            view.setImageBitmap(bmp)
            return
        }

        val placeholder = loadAsset(view.context, fallbackAsset)
        if (placeholder != null) {
            view.setImageBitmap(placeholder)
        }

        if (failedKeys.contains(key)) return

        val cacheFile = File(File(view.context.filesDir, "covers").apply { mkdirs() }, "$key.png")
        if (cacheFile.isFile && cacheFile.length() > 0L) {
            synchronized(pendingViews) {
                val alreadyLoading = pendingViews.containsKey(key)
                pendingViews.getOrPut(key) { mutableListOf() }.add(WeakReference(view) to title)
                if (alreadyLoading) return
            }
            executor.execute {
                val bmp = decodeScaled(cacheFile)
                if (bmp != null) {
                    memCache.put(key, bmp)
                    deliverBitmap(key, bmp)
                } else {
                    synchronized(pendingViews) { pendingViews.remove(key) }
                }
            }
            return
        }

        synchronized(pendingViews) {
            val alreadyLoading = pendingViews.containsKey(key)
            pendingViews.getOrPut(key) { mutableListOf() }.add(WeakReference(view) to title)
            if (alreadyLoading) return
        }

        executor.execute {
            try {
                val candidates = buildCandidateTitles(title)
                var downloaded: ByteArray? = null
                for (cand in candidates) {
                    val encoded = URLEncoder.encode(cand, "UTF-8").replace("+", "%20")
                    val url = "$BASE_URL$encoded.png"
                    val bytes = fetchBytes(url)
                    if (bytes != null && bytes.isNotEmpty()) {
                        downloaded = bytes
                        break
                    }
                }
                if (downloaded != null) {
                    FileOutputStream(cacheFile).use { it.write(downloaded) }
                    val bmp = decodeScaled(cacheFile)
                    if (bmp != null) {
                        memCache.put(key, bmp)
                        deliverBitmap(key, bmp)
                        return@execute
                    }
                }
                failedKeys.add(key)
                synchronized(pendingViews) { pendingViews.remove(key) }
            } catch (_: Throwable) {
                synchronized(pendingViews) { pendingViews.remove(key) }
            }
        }
    }

    private fun deliverBitmap(key: String, bmp: Bitmap) {
        val targets = synchronized(pendingViews) { pendingViews.remove(key) } ?: return
        mainHandler.post {
            for ((ref, expectedTitle) in targets) {
                val iv = ref.get() ?: continue
                if (iv.tag == expectedTitle) {
                    iv.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun buildCandidateTitles(raw: String): List<String> {
        val clean = raw
            .replace(Regex("""\.(zip|sfc|smc|fig|swc)$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[&*/:`<>?\\|"]"""), "_")
            .trim()
        val set = LinkedHashSet<String>()
        set.add(clean)

        val noExtra = clean
            .replace(Regex("""\s*\((?:Rev|v\d|Alt|NP|SGB Enhanced|Virtual Console|Switch Online|Sample|Promo|Unl|Pirate|Hack|Beta|Proto)[^)]*\)""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (noExtra.isNotEmpty()) set.add(noExtra)

        val noLang = noExtra
            .replace(Regex("""\s*\([A-Za-z]{2}(?:,[A-Za-z]{2})+\)"""), "")
            .trim()
        if (noLang.isNotEmpty()) set.add(noLang)

        val baseTitle = clean.substringBefore('(').trim()
        if (baseTitle.isNotEmpty()) {
            set.add("$baseTitle (USA)")
            set.add("$baseTitle (Japan)")
            set.add("$baseTitle (Europe)")
            set.add("$baseTitle (World)")
        }
        return set.toList()
    }

    private fun fetchBytes(urlStr: String): ByteArray? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                setRequestProperty("User-Agent", "SuperNesDroid-XMB/1.0")
            }
            val code = conn.responseCode
            val data = if (code in 200..299) conn.inputStream.use { it.readBytes() } else null
            conn.disconnect()
            data
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeScaled(file: File): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadAsset(ctx: Context, path: String): Bitmap? {
        return try {
            ctx.assets.open(path).use { BitmapFactory.decodeStream(it) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun sha1(s: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }
}
