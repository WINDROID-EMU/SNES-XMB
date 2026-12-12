package com.supernesdroid.xmb

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.torrent_flags_t
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

/**
 * Embedded BitTorrent + HTTP download engine for the XMB Store.
 * Supports selective single-file (.chd) downloading from multi-file torrents (such as
 * Internet Archive / Minerva Archive collections) using libtorrent4j.
 */
object TorrentStoreManager {

    enum class DownloadState {
        QUEUED,
        FETCHING_METADATA,
        DOWNLOADING,
        PAUSED,
        COMPLETED,
        ERROR
    }

    data class DownloadTask(
        val key: String,
        val title: String,
        val fileName: String,
        @Volatile var filePathInTorrent: String,
        @Volatile var fileIndex: Int,
        val totalBytes: Long,
        val sourceUrl: String,
        val isHttpDirect: Boolean,
        val romDetailUrl: String? = null,
        val saveDir: File,
        @Volatile var state: DownloadState = DownloadState.QUEUED,
        @Volatile var downloadedBytes: Long = 0L,
        @Volatile var downloadRateBytesPerSec: Long = 0L,
        @Volatile var numSeeds: Int = 0,
        @Volatile var infoHash: Sha1Hash? = null,
        @Volatile var errorMessage: String? = null,
        @Volatile var isExtracting: Boolean = false
    ) {
        val progress: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

        val destinationFile: File
            get() = if (filePathInTorrent.isNotEmpty()) File(saveDir, filePathInTorrent) else File(saveDir, fileName)
    }

    interface Listener {
        fun onDownloadsUpdated()
        fun onDownloadCompleted(task: DownloadTask)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val workerExecutor = Executors.newCachedThreadPool()
    private val tasks = ConcurrentHashMap<String, DownloadTask>()
    private val torrentBytesCache = ConcurrentHashMap<String, ByteArray>()
    private val torrentInfoCache = ConcurrentHashMap<String, TorrentInfo>()
    private val listeners = mutableSetOf<Listener>()

    @Volatile
    private var session: SessionManager? = null
    private val sessionLock = Any()

    @Volatile
    private var monitorThread: Thread? = null

    private var appFilesDir: File? = null

    fun init(context: Context) {
        val dir = context.applicationContext.filesDir
        val firstInit = (appFilesDir == null)
        appFilesDir = dir
        if (firstInit) {
            restoreSavedTasks(context.applicationContext)
        }
    }

    private fun persistenceFile(): File? =
        appFilesDir?.let { File(it, "store_downloads.json") }

    private fun saveTasksToDisk() {
        val file = persistenceFile() ?: return
        try {
            val arr = org.json.JSONArray()
            for (t in tasks.values) {
                if (t.state == DownloadState.COMPLETED) continue
                val obj = org.json.JSONObject().apply {
                    put("key", t.key)
                    put("title", t.title)
                    put("fileName", t.fileName)
                    put("filePathInTorrent", t.filePathInTorrent)
                    put("fileIndex", t.fileIndex)
                    put("totalBytes", t.totalBytes)
                    put("sourceUrl", t.sourceUrl)
                    put("isHttpDirect", t.isHttpDirect)
                    put("romDetailUrl", t.romDetailUrl ?: "")
                    put("saveDir", t.saveDir.absolutePath)
                    put("downloadedBytes", t.downloadedBytes)
                }
                arr.put(obj)
            }
            if (arr.length() == 0) {
                if (file.exists()) file.delete()
            } else {
                file.writeText(arr.toString())
            }
        } catch (_: Throwable) {
        }
    }

    private fun restoreSavedTasks(context: Context) {
        val file = persistenceFile() ?: return
        if (!file.isFile) return
        try {
            val arr = org.json.JSONArray(file.readText())
            var restored = false
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("key")
                val sourceUrl = obj.optString("sourceUrl")
                val fileName = obj.optString("fileName")
                if (key.isEmpty() || sourceUrl.isEmpty() || fileName.isEmpty()) continue
                if (tasks.containsKey(key)) continue

                val saveDirPath = obj.optString("saveDir")
                val saveDir = if (saveDirPath.isNotEmpty()) File(saveDirPath) else PrefsHelper.getStoreDownloadDir(context)
                val filePathInTorrent = obj.optString("filePathInTorrent")
                val isHttpDirect = obj.optBoolean("isHttpDirect", false)
                val savedDownloaded = obj.optLong("downloadedBytes", 0L)
                val dest = if (filePathInTorrent.isNotEmpty()) File(saveDir, filePathInTorrent) else File(saveDir, fileName)
                val partFile = File(dest.parentFile ?: saveDir, "${dest.name}.part")
                val diskBytes = when {
                    isHttpDirect && partFile.isFile -> partFile.length()
                    dest.isFile -> dest.length()
                    else -> savedDownloaded
                }
                val task = DownloadTask(
                    key = key,
                    title = obj.optString("title", fileName),
                    fileName = fileName,
                    filePathInTorrent = filePathInTorrent,
                    fileIndex = obj.optInt("fileIndex", -1),
                    totalBytes = obj.optLong("totalBytes", 0L),
                    sourceUrl = sourceUrl,
                    isHttpDirect = isHttpDirect,
                    romDetailUrl = obj.optString("romDetailUrl").takeIf { it.isNotEmpty() },
                    saveDir = saveDir,
                    state = DownloadState.PAUSED,
                    downloadedBytes = diskBytes.coerceAtLeast(savedDownloaded)
                )
                tasks[key] = task
                restored = true
            }
            if (restored) {
                notifyUpdated()
            }
        } catch (_: Throwable) {
        }
    }

    fun taskKey(sourceUrl: String, fileIndex: Int, fileName: String): String =
        "$sourceUrl#$fileIndex#$fileName"

    fun addListener(listener: Listener) {
        synchronized(listeners) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: Listener) {
        synchronized(listeners) {
            listeners.remove(listener)
        }
    }

    fun getAllTasks(): List<DownloadTask> =
        tasks.values.sortedBy { it.title.lowercase() }

    fun getTask(key: String): DownloadTask? = tasks[key]

    fun activeDownloadCount(): Int =
        tasks.values.count {
            it.state == DownloadState.QUEUED ||
                it.state == DownloadState.FETCHING_METADATA ||
                it.state == DownloadState.DOWNLOADING
        }

    private fun ensureSession(): SessionManager {
        session?.let {
            if (it.isRunning) return it
        }
        synchronized(sessionLock) {
            session?.let {
                if (it.isRunning) return it
            }
            val settings = SettingsPack().apply {
                setEnableDht(true)
                setMaxMetadataSize(32 * 1024 * 1024)
                setDhtBootstrapNodes(DHT_BOOTSTRAP_NODES)
            }
            val sm = SessionManager()
            sm.start(SessionParams(settings))
            session = sm
            startMonitorLoop()
            return sm
        }
    }

    /**
     * Resolves a magnet:? URI to raw bencoded .torrent bytes using DHT/trackers.
     */
    fun fetchMagnetMetadata(magnetUri: String, tempDir: File, timeoutSeconds: Int = 90): ByteArray? {
        if (!tempDir.exists()) tempDir.mkdirs()
        val sm = ensureSession()
        val effectiveMagnet = appendFallbackTrackersIfMissing(magnetUri)
        return sm.fetchMagnet(effectiveMagnet, timeoutSeconds, tempDir)
    }

    private fun appendFallbackTrackersIfMissing(magnetUri: String): String {
        if (!magnetUri.startsWith("magnet:", ignoreCase = true)) return magnetUri
        if (magnetUri.contains("&tr=", ignoreCase = true)) return magnetUri
        return buildString {
            append(magnetUri)
            for (tracker in FALLBACK_TRACKERS) {
                append("&tr=")
                append(java.net.URLEncoder.encode(tracker, "UTF-8"))
            }
        }
    }

    private const val DHT_BOOTSTRAP_NODES =
        "router.bittorrent.com:6881,dht.transmissionbt.com:6881,router.utorrent.com:6881,dht.aelitis.com:6881,dht.libtorrent.org:25401"

    private val FALLBACK_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "https://tracker.tamersunion.org:443/announce"
    )

    /**
     * Starts downloading a single StoreItem (.chd) either via libtorrent4j (selective file priority)
     * or via direct HTTP if [isHttpDirect] is true.
     */
    fun startDownload(
        context: Context,
        title: String,
        fileName: String,
        filePathInTorrent: String,
        fileIndex: Int,
        totalBytes: Long,
        sourceUrl: String,
        isHttpDirect: Boolean,
        romDetailUrl: String? = null,
        cachedTorrentBytes: ByteArray? = null
    ): DownloadTask {
        val key = taskKey(sourceUrl, fileIndex, fileName)
        val existing = tasks[key]
        if (existing != null &&
            (existing.state == DownloadState.DOWNLOADING ||
                existing.state == DownloadState.FETCHING_METADATA ||
                existing.state == DownloadState.QUEUED)
        ) {
            return existing
        }

        val appContext = context.applicationContext
        init(appContext)
        val saveDir = PrefsHelper.getStoreDownloadDir(context)
        val task = DownloadTask(
            key = key,
            title = title,
            fileName = fileName,
            filePathInTorrent = filePathInTorrent,
            fileIndex = fileIndex,
            totalBytes = totalBytes,
            sourceUrl = sourceUrl,
            isHttpDirect = isHttpDirect,
            romDetailUrl = romDetailUrl,
            saveDir = saveDir,
            state = if (isHttpDirect) DownloadState.DOWNLOADING else DownloadState.FETCHING_METADATA
        )
        tasks[key] = task
        if (cachedTorrentBytes != null) {
            torrentBytesCache[sourceUrl] = cachedTorrentBytes
        }
        saveTasksToDisk()
        notifyUpdated()

        workerExecutor.execute {
            if (isHttpDirect) {
                runHttpDownload(task)
            } else {
                runTorrentDownload(appContext, task)
            }
        }
        return task
    }

    fun pauseDownload(key: String) {
        val task = tasks[key] ?: return
        if (task.state != DownloadState.DOWNLOADING && task.state != DownloadState.QUEUED) return
        task.state = DownloadState.PAUSED
        task.downloadRateBytesPerSec = 0L

        if (!task.isHttpDirect) {
            val hash = task.infoHash
            val sm = session
            if (sm != null && hash != null && task.fileIndex >= 0) {
                try {
                    val th = sm.find(hash)
                    if (th != null && th.isValid) {
                        th.filePriority(task.fileIndex, Priority.IGNORE)
                    }
                } catch (_: Throwable) {
                }
            }
        }
        saveTasksToDisk()
        notifyUpdated()
    }

    fun resumeDownload(context: Context, key: String) {
        init(context)
        val task = tasks[key] ?: return
        if (task.state != DownloadState.PAUSED && task.state != DownloadState.ERROR) return

        if (task.isHttpDirect) {
            task.state = DownloadState.DOWNLOADING
            task.errorMessage = null
            notifyUpdated()
            workerExecutor.execute { runHttpDownload(task) }
            return
        }

        val hash = task.infoHash
        val sm = session
        if (sm != null && hash != null && task.fileIndex >= 0) {
            try {
                val th = sm.find(hash)
                if (th != null && th.isValid) {
                    th.filePriority(task.fileIndex, Priority.DEFAULT)
                    th.resume()
                    task.state = DownloadState.DOWNLOADING
                    task.errorMessage = null
                    notifyUpdated()
                    return
                }
            } catch (_: Throwable) {
            }
        }

        task.state = DownloadState.FETCHING_METADATA
        task.errorMessage = null
        notifyUpdated()
        val appContext = context.applicationContext
        workerExecutor.execute { runTorrentDownload(appContext, task) }
    }

    fun cancelDownload(key: String, deletePartialFile: Boolean = true) {
        val task = tasks.remove(key) ?: return
        task.state = DownloadState.PAUSED
        if (!task.isHttpDirect) {
            val hash = task.infoHash
            val sm = session
            if (sm != null && hash != null && task.fileIndex >= 0) {
                try {
                    val th = sm.find(hash)
                    if (th != null && th.isValid) {
                        th.filePriority(task.fileIndex, Priority.IGNORE)
                    }
                } catch (_: Throwable) {
                }
            }
        }
        if (deletePartialFile) {
            try {
                val f = task.destinationFile
                if (f.exists()) f.delete()
                val part = File(f.parentFile ?: task.saveDir, "${f.name}.part")
                if (part.exists()) part.delete()
            } catch (_: Throwable) {
            }
        }
        saveTasksToDisk()
        notifyUpdated()
    }

    private fun runTorrentDownload(context: Context, task: DownloadTask) {
        try {
            val sm = ensureSession()
            val diagnostics = mutableListOf<String>()
            val ti = resolveTorrentInfo(context, task, diagnostics)
                ?: throw IllegalStateException(
                    if (diagnostics.isEmpty()) {
                        "Não foi possível obter os metadados do torrent."
                    } else {
                        "Não foi possível obter os metadados do torrent (${diagnostics.joinToString("; ")})."
                    }
                )

            val targetIndex = resolveTargetFileIndex(ti, task)
            if (targetIndex < 0 || targetIndex >= ti.numFiles()) {
                throw IllegalStateException("Arquivo não encontrado dentro do torrent: ${task.fileName}")
            }

            task.infoHash = ti.infoHash()
            task.filePathInTorrent = ti.files().filePath(targetIndex)
            task.fileIndex = targetIndex

            val existingHandle = sm.find(ti.infoHash())
            if (existingHandle != null && existingHandle.isValid) {
                existingHandle.filePriority(targetIndex, Priority.DEFAULT)
                existingHandle.resume()
            } else {
                val priorities = Array(ti.numFiles()) { Priority.IGNORE }
                priorities[targetIndex] = Priority.DEFAULT
                sm.download(ti, task.saveDir, null, priorities, null, torrent_flags_t())
            }

            task.state = DownloadState.DOWNLOADING
            notifyUpdated()
        } catch (t: Throwable) {
            task.state = DownloadState.ERROR
            task.errorMessage = t.message ?: t.javaClass.simpleName
            task.downloadRateBytesPerSec = 0L
            notifyUpdated()
        }
    }

    private fun resolveTargetFileIndex(ti: TorrentInfo, task: DownloadTask): Int {
        val fs = ti.files()
        if (task.fileIndex in 0 until fs.numFiles()) {
            return task.fileIndex
        }
        val suffix = "/${task.fileName}"
        for (i in 0 until fs.numFiles()) {
            val name = fs.fileName(i)
            val path = fs.filePath(i)
            if (name.equals(task.fileName, ignoreCase = true) ||
                path.equals(task.filePathInTorrent, ignoreCase = true) ||
                path.endsWith(suffix, ignoreCase = true)
            ) {
                return i
            }
        }
        return -1
    }

    private fun torrentCacheKey(sourceUrl: String): String {
        val btihMatch = Regex("""btih:([a-fA-F0-9]{40}|[a-zA-Z2-7]{32})""").find(sourceUrl)
        return btihMatch?.groupValues?.getOrNull(1)?.lowercase()
            ?: sourceUrl.hashCode().toUInt().toString(16)
    }

    private fun resolveTorrentInfo(
        context: Context,
        task: DownloadTask,
        diagnostics: MutableList<String>
    ): TorrentInfo? {
        val key = torrentCacheKey(task.sourceUrl)
        torrentInfoCache[key]?.let { return it }

        torrentBytesCache[task.sourceUrl]?.let { cachedBytes ->
            try {
                val ti = TorrentInfo.bdecode(cachedBytes)
                torrentInfoCache[key] = ti
                return ti
            } catch (_: Throwable) {
                torrentBytesCache.remove(task.sourceUrl)
            }
        }

        val cacheDir = File(context.filesDir, "store_torrents").apply { if (!exists()) mkdirs() }
        val cachedFile = File(cacheDir, "$key.torrent")
        if (cachedFile.isFile && cachedFile.length() > 0L) {
            try {
                val ti = TorrentInfo(cachedFile)
                torrentInfoCache[key] = ti
                return ti
            } catch (_: Throwable) {
                cachedFile.delete()
            }
        }

        // 1. Try Minerva /rom?id=...&format=json (or HTML fallback) to obtain .torrent URL or file magnet
        val detailUrl = task.romDetailUrl
        var resolvedMagnet: String? = null
        if (!detailUrl.isNullOrEmpty()) {
            val (jsonTorrentUrl, jsonMagnet) = fetchMinervaRomMetadata(detailUrl, diagnostics)
            val torrentUrl = jsonTorrentUrl ?: fetchTorrentUrlFromMinervaRomPage(detailUrl, diagnostics)
            if (!torrentUrl.isNullOrEmpty()) {
                if (streamUrlToFile(torrentUrl, cachedFile, diagnostics)) {
                    try {
                        val ti = TorrentInfo(cachedFile)
                        torrentInfoCache[key] = ti
                        return ti
                    } catch (t: Throwable) {
                        cachedFile.delete()
                        diagnostics.add("torrent inválido: ${t.message ?: t.javaClass.simpleName}")
                    }
                }
            }
            if (!jsonMagnet.isNullOrEmpty() && jsonMagnet.startsWith("magnet:", ignoreCase = true)) {
                resolvedMagnet = jsonMagnet
            }
        }

        // 2. Local file:// .torrent
        if (task.sourceUrl.startsWith("file://", ignoreCase = true)) {
            val f = File(task.sourceUrl.removePrefix("file://"))
            if (f.isFile) {
                val ti = TorrentInfo(f)
                torrentInfoCache[key] = ti
                return ti
            }
            diagnostics.add("arquivo local não encontrado")
        }

        // 3. Direct HTTP(S) .torrent URL (skip if sourceUrl is the Minerva HTML detail page itself)
        if (task.sourceUrl != detailUrl &&
            (task.sourceUrl.startsWith("http://", ignoreCase = true) ||
                task.sourceUrl.startsWith("https://", ignoreCase = true))
        ) {
            if (streamUrlToFile(task.sourceUrl, cachedFile, diagnostics)) {
                try {
                    val ti = TorrentInfo(cachedFile)
                    torrentInfoCache[key] = ti
                    return ti
                } catch (t: Throwable) {
                    cachedFile.delete()
                    diagnostics.add("torrent inválido: ${t.message ?: t.javaClass.simpleName}")
                }
            }
        }

        // 4. Fallback: magnet DHT/tracker metadata fetch
        val magnetUri = resolvedMagnet ?: task.sourceUrl.takeIf { it.startsWith("magnet:", ignoreCase = true) }
        if (magnetUri != null) {
            val magnetCacheFile = File(cacheDir, "${torrentCacheKey(magnetUri)}.torrent")
            if (magnetCacheFile.isFile && magnetCacheFile.length() > 0L) {
                try {
                    val ti = TorrentInfo(magnetCacheFile)
                    torrentInfoCache[key] = ti
                    return ti
                } catch (_: Throwable) {
                    magnetCacheFile.delete()
                }
            }
            val tempDir = File(context.cacheDir, "store_torrent_tmp")
            val bytes = try {
                fetchMagnetMetadata(magnetUri, tempDir, 90)
            } catch (t: Throwable) {
                diagnostics.add("magnet erro: ${t.message ?: t.javaClass.simpleName}")
                null
            }
            if (bytes != null && bytes.isNotEmpty()) {
                cachedFile.writeBytes(bytes)
                if (magnetCacheFile != cachedFile) {
                    magnetCacheFile.writeBytes(bytes)
                }
                val ti = TorrentInfo(cachedFile)
                torrentInfoCache[key] = ti
                return ti
            }
            val dhtNodes = session?.dhtNodes() ?: 0L
            diagnostics.add("magnet timeout (90s, DHT=$dhtNodes)")
        }

        return null
    }

    private fun fetchMinervaRomMetadata(
        romDetailUrl: String,
        diagnostics: MutableList<String>
    ): Pair<String?, String?> {
        return try {
            val jsonUrl = if ('?' in romDetailUrl) "$romDetailUrl&format=json" else "$romDetailUrl?format=json"
            val headers = arrayOf("User-Agent: Mozilla/5.0 (Linux; Android 14) ARMSX2/1.0")
            val resp = HttpHelper.request(jsonUrl, null, headers, 20)
            val code = (resp[0] as? String)?.toIntOrNull() ?: -1
            if (code !in 200..299) {
                val err = resp[1] as? String ?: ""
                diagnostics.add("JSON ROM HTTP $code${if (err.isNotEmpty()) " ($err)" else ""}")
                return Pair(null, null)
            }
            val body = (resp[3] as? ByteArray)?.toString(Charsets.UTF_8) ?: return Pair(null, null)
            val obj = org.json.JSONObject(body)
            val torrentUrl = obj.optString("torrentUrl", "").takeIf { it.isNotEmpty() && it != "null" }
            val magnet = obj.optString("magnet", "").takeIf { it.isNotEmpty() && it != "null" }
            Pair(torrentUrl, magnet)
        } catch (t: Throwable) {
            diagnostics.add("JSON ROM erro: ${t.message ?: t.javaClass.simpleName}")
            Pair(null, null)
        }
    }

    private fun fetchTorrentUrlFromMinervaRomPage(
        romDetailUrl: String,
        diagnostics: MutableList<String>
    ): String? {
        return try {
            val headers = arrayOf("User-Agent: Mozilla/5.0 (Linux; Android 14) ARMSX2/1.0")
            val resp = HttpHelper.request(romDetailUrl, null, headers, 20)
            val code = (resp[0] as? String)?.toIntOrNull() ?: -1
            if (code !in 200..299) {
                val err = resp[1] as? String ?: ""
                diagnostics.add("página ROM HTTP $code${if (err.isNotEmpty()) " ($err)" else ""}")
                return null
            }
            val html = (resp[3] as? ByteArray)?.toString(Charsets.UTF_8) ?: return null
            val regex = Regex("""href\s*=\s*["']([^"']+\.torrent(?:\?[^"']*)?)["']""", RegexOption.IGNORE_CASE)
            val rawHref = regex.find(html)?.groupValues?.getOrNull(1)
            if (rawHref == null) {
                diagnostics.add("sem link .torrent na página")
                return null
            }
            val unescaped = rawHref.replace("&amp;", "&").replace(" ", "%20")
            URI(romDetailUrl).resolve(unescaped).toString()
        } catch (t: Throwable) {
            diagnostics.add("página ROM erro: ${t.message ?: t.javaClass.simpleName}")
            null
        }
    }

    private fun streamUrlToFile(
        url: String,
        destFile: File,
        diagnostics: MutableList<String>
    ): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            val tmp = File(destFile.parentFile, "${destFile.name}.tmp")
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) ARMSX2/1.0")
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                diagnostics.add("download .torrent HTTP $code")
                return false
            }
            connection.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output, 32 * 1024)
                }
            }
            if (tmp.length() > 0L) {
                if (destFile.exists()) destFile.delete()
                tmp.renameTo(destFile)
            } else {
                tmp.delete()
                diagnostics.add("download .torrent vazio")
                false
            }
        } catch (t: Throwable) {
            diagnostics.add("download .torrent erro: ${t.message ?: t.javaClass.simpleName}")
            false
        } finally {
            connection?.disconnect()
        }
    }

    private fun runHttpDownload(task: DownloadTask) {
        var connection: HttpURLConnection? = null
        try {
            val dest = task.destinationFile
            dest.parentFile?.mkdirs()
            val tempFile = File(dest.parentFile, "${dest.name}.part")
            val existingLength = if (tempFile.exists()) tempFile.length() else 0L

            connection = (URL(task.sourceUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                if (existingLength > 0L) {
                    setRequestProperty("Range", "bytes=$existingLength-")
                }
            }

            val code = connection.responseCode
            if (code !in 200..299 && code != 206) {
                throw IllegalStateException("HTTP $code ao baixar ${task.fileName}")
            }

            val append = code == 206 && existingLength > 0L
            var downloaded = if (append) existingLength else 0L
            val contentLength = connection.contentLengthLong
            val expectedTotal = when {
                task.totalBytes > 0L -> task.totalBytes
                contentLength > 0L -> downloaded + contentLength
                else -> 0L
            }

            task.downloadedBytes = downloaded
            var lastTickMs = System.currentTimeMillis()
            var bytesSinceTick = 0L

            connection.inputStream.use { input ->
                FileOutputStream(tempFile, append).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (task.state == DownloadState.DOWNLOADING) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        bytesSinceTick += read

                        val now = System.currentTimeMillis()
                        val elapsed = now - lastTickMs
                        if (elapsed >= 500L) {
                            task.downloadedBytes = downloaded
                            task.downloadRateBytesPerSec = (bytesSinceTick * 1000L) / elapsed.coerceAtLeast(1L)
                            bytesSinceTick = 0L
                            lastTickMs = now
                            notifyUpdated()
                        }
                    }
                }
            }

            if (task.state != DownloadState.DOWNLOADING) {
                return
            }

            if (dest.exists()) dest.delete()
            if (!tempFile.renameTo(dest)) {
                tempFile.copyTo(dest, overwrite = true)
                tempFile.delete()
            }

            task.downloadedBytes = expectedTotal.coerceAtLeast(dest.length())
            task.downloadRateBytesPerSec = 0L
            finalizeCompletedDownload(task, asyncExtract = false)
        } catch (t: Throwable) {
            task.state = DownloadState.ERROR
            task.errorMessage = t.message ?: t.javaClass.simpleName
            task.downloadRateBytesPerSec = 0L
            notifyUpdated()
        } finally {
            connection?.disconnect()
        }
    }

    private fun startMonitorLoop() {
        if (monitorThread?.isAlive == true) return
        val thread = Thread {
            while (session?.isRunning == true) {
                try {
                    Thread.sleep(600L)
                    pollTorrentProgress()
                } catch (_: InterruptedException) {
                    break
                } catch (_: Throwable) {
                }
            }
        }
        thread.isDaemon = true
        thread.name = "ARMSX2-TorrentMonitor"
        monitorThread = thread
        thread.start()
    }

    private fun pollTorrentProgress() {
        val sm = session ?: return
        var anyChanged = false
        val completedNow = mutableListOf<DownloadTask>()

        for (task in tasks.values) {
            if (task.isHttpDirect || task.state != DownloadState.DOWNLOADING) continue
            val hash = task.infoHash ?: continue
            val th: TorrentHandle = try {
                sm.find(hash)
            } catch (_: Throwable) {
                null
            } ?: continue

            if (!th.isValid) continue

            val status = th.status()
            val fileProgress = try {
                th.fileProgress()
            } catch (_: Throwable) {
                null
            }

            if (fileProgress != null && task.fileIndex in fileProgress.indices) {
                val done = fileProgress[task.fileIndex]
                task.downloadedBytes = done
                task.downloadRateBytesPerSec = status.downloadPayloadRate().toLong()
                task.numSeeds = status.numSeeds()
                anyChanged = true

                if (task.totalBytes > 0L && done >= task.totalBytes && !task.isExtracting) {
                    task.downloadRateBytesPerSec = 0L
                    try {
                        th.filePriority(task.fileIndex, Priority.IGNORE)
                    } catch (_: Throwable) {
                    }
                    flattenCompletedFile(task)
                    if (task.destinationFile.name.endsWith(".zip", ignoreCase = true)) {
                        finalizeCompletedDownload(task, asyncExtract = true)
                    } else {
                        task.state = DownloadState.COMPLETED
                        completedNow.add(task)
                    }
                }
            }
        }

        if (anyChanged) {
            notifyUpdated()
        }
        for (doneTask in completedNow) {
            notifyCompleted(doneTask)
        }
    }

    private fun finalizeCompletedDownload(task: DownloadTask, asyncExtract: Boolean) {
        val file = task.destinationFile
        if (!file.name.endsWith(".zip", ignoreCase = true) || !file.isFile) {
            task.state = DownloadState.COMPLETED
            notifyUpdated()
            notifyCompleted(task)
            return
        }
        if (task.isExtracting) return
        task.isExtracting = true
        val work = Runnable {
            try {
                extractZipToSaveDir(file, task.saveDir)
                file.delete()
                task.state = DownloadState.COMPLETED
                notifyUpdated()
                notifyCompleted(task)
            } catch (t: Throwable) {
                task.state = DownloadState.ERROR
                task.errorMessage = "Falha ao extrair ZIP: ${t.message ?: t.javaClass.simpleName}"
                notifyUpdated()
            } finally {
                task.isExtracting = false
            }
        }
        if (asyncExtract) {
            Thread(work, "StoreZipExtract").start()
        } else {
            work.run()
        }
    }

    private fun extractZipToSaveDir(zipFile: File, saveDir: File) {
        val canonicalSaveDir = saveDir.canonicalPath + File.separator
        val buf = ByteArray(64 * 1024)
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val entryName = File(entry.name).name
                    if (entryName.isNotEmpty()) {
                        val outFile = File(saveDir, entryName)
                        if (!outFile.canonicalPath.startsWith(canonicalSaveDir)) {
                            throw SecurityException("Zip path traversal: ${entry.name}")
                        }
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val n = zis.read(buf)
                                if (n <= 0) break
                                fos.write(buf, 0, n)
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun flattenCompletedFile(task: DownloadTask) {
        try {
            val current = task.destinationFile
            val flatTarget = File(task.saveDir, task.fileName)
            if (current.isFile && current.absolutePath != flatTarget.absolutePath) {
                if (flatTarget.exists()) flatTarget.delete()
                if (current.renameTo(flatTarget)) {
                    // Clean up empty parent directories inside saveDir
                    var parent = current.parentFile
                    while (parent != null && parent.absolutePath != task.saveDir.absolutePath) {
                        val children = parent.list()
                        if (children == null || children.isEmpty()) {
                            val toDelete = parent
                            parent = parent.parentFile
                            toDelete.delete()
                        } else {
                            break
                        }
                    }
                    task.filePathInTorrent = task.fileName
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun notifyUpdated() {
        saveTasksToDisk()
        mainHandler.post {
            val snapshot = synchronized(listeners) { listeners.toList() }
            snapshot.forEach { it.onDownloadsUpdated() }
        }
    }

    private fun notifyCompleted(task: DownloadTask) {
        mainHandler.post {
            val snapshot = synchronized(listeners) { listeners.toList() }
            snapshot.forEach { it.onDownloadCompleted(task) }
        }
    }
}
