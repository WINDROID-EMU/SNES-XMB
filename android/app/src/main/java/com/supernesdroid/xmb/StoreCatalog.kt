package com.supernesdroid.xmb

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.net.URI
import java.util.Locale

/**
 * Parses and caches the XMB Store catalog from a Minerva Archive directory page,
 * a .torrent URL, magnet:? URI, or custom JSON catalog.
 */
object StoreCatalog {

    const val DEFAULT_MINERVA_URL =
        "https://minerva-archive.org/browse/No-Intro/Nintendo%20-%20Super%20Nintendo%20Entertainment%20System/"

    private const val LIBRETRO_BOXART_BASE =
        "https://raw.githubusercontent.com/libretro-thumbnails/Nintendo_-_Super_Nintendo_Entertainment_System/master/Named_Boxarts/"

    data class StoreItem(
        val title: String,
        val fileName: String,
        val filePathInTorrent: String,
        val fileIndex: Int,
        val sizeBytes: Long,
        val region: String,
        val serial: String,
        val coverUrl: String?,
        val sourceUrl: String,
        val isHttpDirect: Boolean,
        val romDetailUrl: String? = null
    )

    data class LoadResult(
        val items: List<StoreItem>,
        val resolvedSourceUrl: String,
        val cachedTorrentBytes: ByteArray?,
        val errorMessage: String? = null
    )

    private const val STORE_CACHE_DIR = "store"
    private const val CACHED_TORRENT_FILE = "catalog.torrent"
    private const val CACHED_JSON_FILE = "catalog_v2.json"

    fun cacheDir(context: Context): File =
        File(context.filesDir, STORE_CACHE_DIR).apply { if (!exists()) mkdirs() }

    fun saveItemsCache(context: Context, items: List<StoreItem>) {
        try {
            val arr = JSONArray()
            for (item in items) {
                arr.put(JSONObject().apply {
                    put("title", item.title)
                    put("fileName", item.fileName)
                    put("filePath", item.filePathInTorrent)
                    put("fileIndex", item.fileIndex)
                    put("sizeBytes", item.sizeBytes)
                    put("region", item.region)
                    put("serial", item.serial)
                    put("coverUrl", item.coverUrl ?: "")
                    put("torrentUrl", item.sourceUrl)
                    put("romDetailUrl", item.romDetailUrl ?: "")
                })
            }
            File(cacheDir(context), CACHED_JSON_FILE).writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {}
    }

    /**
     * Loads previously cached catalog from disk without network access.
     */
    fun loadCached(context: Context): LoadResult? {
        val sourceUrl = PrefsHelper.getStoreSourceUrl(context)
        if (sourceUrl.isEmpty()) return null

        val dir = cacheDir(context)
        val jsonFile = File(dir, CACHED_JSON_FILE)
        if (!jsonFile.isFile || jsonFile.length() == 0L) {
            try {
                context.assets.open("xmb/store_catalog.json").use { ins ->
                    jsonFile.outputStream().use { out -> ins.copyTo(out) }
                }
            } catch (_: Throwable) {}
        }
        if (jsonFile.isFile && jsonFile.length() > 0L) {
            return try {
                val text = jsonFile.readText(Charsets.UTF_8)
                val items = parseJsonCatalog(text, sourceUrl)
                LoadResult(items, sourceUrl, null)
            } catch (_: Throwable) {
                null
            }
        }

        val torrentFile = File(dir, CACHED_TORRENT_FILE)
        if (torrentFile.isFile && torrentFile.length() > 0L) {
            return try {
                val bytes = torrentFile.readBytes()
                val items = parseTorrentBytes(bytes, sourceUrl)
                LoadResult(items, sourceUrl, bytes)
            } catch (_: Throwable) {
                null
            }
        }
        return null
    }

    /**
     * Fetches and parses a catalog from [rawInputUrl] (runs synchronously; call on background thread).
     */
    fun fetchAndCache(context: Context, rawInputUrl: String): LoadResult {
        val input = rawInputUrl.trim()
        if (input.isEmpty()) {
            return LoadResult(emptyList(), input, null, "URL da fonte está vazia.")
        }

        val dir = cacheDir(context)
        val torrentCacheFile = File(dir, CACHED_TORRENT_FILE)
        val jsonCacheFile = File(dir, CACHED_JSON_FILE)

        return try {
            when {
                input.startsWith("magnet:", ignoreCase = true) -> {
                    val tempDir = File(context.cacheDir, "store_torrent_tmp")
                    val bytes = TorrentStoreManager.fetchMagnetMetadata(input, tempDir, 45)
                        ?: return LoadResult(
                            emptyList(),
                            input,
                            null,
                            "Tempo esgotado buscando metadados do magnet link. Verifique sua conexão ou tente o link .torrent."
                        )
                    val items = parseTorrentBytes(bytes, input)
                    torrentCacheFile.writeBytes(bytes)
                    jsonCacheFile.delete()
                    PrefsHelper.setStoreSourceUrl(context, input)
                    LoadResult(items, input, bytes)
                }

                input.startsWith("file://", ignoreCase = true) || input.startsWith("/") -> {
                    val file = File(input.removePrefix("file://"))
                    if (!file.isFile) {
                        return LoadResult(emptyList(), input, null, "Arquivo local não encontrado: ${file.absolutePath}")
                    }
                    val bytes = file.readBytes()
                    if (file.name.endsWith(".json", ignoreCase = true)) {
                        val text = bytes.toString(Charsets.UTF_8)
                        val items = parseJsonCatalog(text, input)
                        jsonCacheFile.writeText(text, Charsets.UTF_8)
                        torrentCacheFile.delete()
                        PrefsHelper.setStoreSourceUrl(context, input)
                        LoadResult(items, input, null)
                    } else {
                        val fileUri = "file://${file.absolutePath}"
                        val items = parseTorrentBytes(bytes, fileUri)
                        torrentCacheFile.writeBytes(bytes)
                        jsonCacheFile.delete()
                        PrefsHelper.setStoreSourceUrl(context, fileUri)
                        LoadResult(items, fileUri, bytes)
                    }
                }

                else -> fetchRemoteUrl(context, input, torrentCacheFile, jsonCacheFile)
            }
        } catch (t: Throwable) {
            LoadResult(emptyList(), input, null, t.message ?: t.javaClass.simpleName)
        }
    }

    private fun fetchRemoteUrl(
        context: Context,
        url: String,
        torrentCacheFile: File,
        jsonCacheFile: File
    ): LoadResult {
        val headers = arrayOf("User-Agent: Mozilla/5.0 (Linux; Android 14) ARMSX2/1.0")
        val resp = HttpHelper.request(url, null, headers, 120, allowCompression = true)
        val code = (resp[0] as? String)?.toIntOrNull() ?: -1
        val err = resp[1] as? String ?: ""
        val contentType = (resp[2] as? String ?: "").lowercase(Locale.US)
        val body = resp[3] as? ByteArray ?: ByteArray(0)

        if (code !in 200..299 || body.isEmpty()) {
            return LoadResult(emptyList(), url, null, "Falha HTTP $code ao acessar a fonte ($err)")
        }

        // 1. Direct .torrent file
        if (url.contains(".torrent", ignoreCase = true) ||
            contentType.contains("bittorrent") ||
            isBencodedTorrent(body)
        ) {
            val items = parseTorrentBytes(body, url)
            torrentCacheFile.writeBytes(body)
            jsonCacheFile.delete()
            PrefsHelper.setStoreSourceUrl(context, url)
            return LoadResult(items, url, body)
        }

        val text = body.toString(Charsets.UTF_8)

        // 2. JSON catalog
        val trimmed = text.trimStart()
        if (contentType.contains("json") || trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val items = parseJsonCatalog(text, url)
            jsonCacheFile.writeText(text, Charsets.UTF_8)
            torrentCacheFile.delete()
            PrefsHelper.setStoreSourceUrl(context, url)
            return LoadResult(items, url, null)
        }

        // 3. Minerva Archive directory listing HTML (<div class="entry" ...>)
        val minervaItems = parseMinervaHtml(text, url)
        if (minervaItems.isNotEmpty()) {
            jsonCacheFile.writeText(serializeCatalogToJson(minervaItems), Charsets.UTF_8)
            torrentCacheFile.delete()
            PrefsHelper.setStoreSourceUrl(context, url)
            return LoadResult(minervaItems, url, null)
        }

        // 4. Generic HTML page: try to locate a single .torrent or magnet link
        val extracted = extractTorrentOrMagnetFromHtml(text, url)
        if (extracted != null && extracted != url) {
            return fetchAndCache(context, extracted)
        }

        return LoadResult(
            emptyList(),
            url,
            null,
            "Não foram encontrados jogos .zip/.chd ou links torrent nesta página."
        )
    }

    /**
     * Parses Minerva Archive directory listing pages where each game is rendered inside:
     * <div class="entry" data-name="...">
     *   <a href="/rom?id=...">Game Name (USA).chd</a>
     *   <span>415.01 MB</span>
     *   <a ... onclick="downloadMagnet('magnet:?xt=urn:btih:...')">
     */
    private fun parseMinervaHtml(html: String, baseUrl: String): List<StoreItem> {
        val trackers = extractMinervaTrackers(html)
        val items = ArrayList<StoreItem>(1024)

        var pos = 0
        val marker = "<div class=\"entry\""
        while (true) {
            val start = html.indexOf(marker, pos)
            if (start < 0) break
            val next = html.indexOf(marker, start + marker.length)
            val blockEnd = if (next >= 0) next else html.length
            val block = html.substring(start, blockEnd)
            pos = blockEnd

            val (romHref, fileName) = extractRomLinkAndName(block) ?: continue
            val romDetailUrl = try {
                URI(baseUrl).resolve(romHref).toString()
            } catch (_: Throwable) {
                null
            }
            val magnetBase = extractDownloadMagnetArg(block) ?: extractDataMagnetAttr(block)
            val sourceUrl = if (!magnetBase.isNullOrEmpty()) {
                if (trackers.isNotEmpty() && !magnetBase.contains("&tr=")) {
                    magnetBase + trackers
                } else {
                    magnetBase
                }
            } else {
                romDetailUrl ?: continue
            }
            val sizeBytes = extractSpanSizeBytes(block)
            val cleanTitle = cleanTitleFromFileName(fileName)
            val region = inferRegion(fileName)

            items.add(
                StoreItem(
                    title = cleanTitle,
                    fileName = fileName,
                    filePathInTorrent = fileName,
                    fileIndex = -1,
                    sizeBytes = sizeBytes,
                    region = region,
                    serial = "",
                    coverUrl = buildLibretroBoxartUrl(cleanTitle),
                    sourceUrl = sourceUrl,
                    isHttpDirect = false,
                    romDetailUrl = romDetailUrl
                )
            )
        }

        items.sortBy { it.title.lowercase(Locale.US) }
        return items
    }

    private fun extractMinervaTrackers(html: String): String {
        val key = "const trackers = \""
        val start = html.indexOf(key)
        if (start < 0) return ""
        val valStart = start + key.length
        val end = html.indexOf("\";", valStart)
        if (end < 0 || end - valStart > 8192) return ""
        return html.substring(valStart, end)
    }

    private fun extractRomLinkAndName(block: String): Pair<String, String>? {
        val hrefKey = "href=\""
        val romIdx = block.indexOf("<a href=\"/rom")
        val searchFrom = if (romIdx >= 0) romIdx else 0
        val hrefStart = block.indexOf(hrefKey, searchFrom)
        if (hrefStart < 0) return null
        val urlStart = hrefStart + hrefKey.length
        val urlEnd = block.indexOf('"', urlStart)
        if (urlEnd < 0) return null
        val href = decodeHtmlEntities(block.substring(urlStart, urlEnd))

        val gt = block.indexOf('>', urlEnd)
        if (gt < 0) return null
        val close = block.indexOf("</a>", gt + 1)
        if (close < 0) return null
        val text = decodeHtmlEntities(block.substring(gt + 1, close).trim())
        return if (isSupportedRomFileName(text)) Pair(href, text) else null
    }

    private fun extractDownloadMagnetArg(block: String): String? {
        val key = "downloadMagnet('"
        val start = block.indexOf(key)
        if (start < 0) return null
        val valStart = start + key.length
        val end = block.indexOf("')", valStart)
        if (end < 0) return null
        return decodeHtmlEntities(block.substring(valStart, end))
    }

    private fun extractDataMagnetAttr(block: String): String? {
        val regex = Regex("""data-magnet\s*=\s*["'](magnet:\?[^"']+)["']""", RegexOption.IGNORE_CASE)
        val raw = regex.find(block)?.groupValues?.getOrNull(1) ?: return null
        return decodeHtmlEntities(raw)
    }

    private fun extractSpanSizeBytes(block: String): Long {
        val spanStart = block.indexOf("<span>")
        if (spanStart < 0) return 0L
        val valStart = spanStart + 6
        val spanEnd = block.indexOf("</span>", valStart)
        if (spanEnd < 0) return 0L
        return parseHumanSize(block.substring(valStart, spanEnd).trim())
    }

    private fun parseHumanSize(text: String): Long {
        val parts = text.trim().split(Regex("\\s+"))
        if (parts.size < 2) return 0L
        val value = parts[0].replace(",", ".").toDoubleOrNull() ?: return 0L
        return when (parts[1].uppercase(Locale.US)) {
            "B" -> value.toLong()
            "KB", "KIB" -> (value * 1024.0).toLong()
            "MB", "MIB" -> (value * 1024.0 * 1024.0).toLong()
            "GB", "GIB" -> (value * 1024.0 * 1024.0 * 1024.0).toLong()
            "TB", "TIB" -> (value * 1024.0 * 1024.0 * 1024.0 * 1024.0).toLong()
            else -> 0L
        }
    }

    private fun decodeHtmlEntities(s: String): String =
        s.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")

    private fun serializeCatalogToJson(items: List<StoreItem>): String {
        val array = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put("title", item.title)
            obj.put("fileName", item.fileName)
            obj.put("filePath", item.filePathInTorrent)
            obj.put("fileIndex", item.fileIndex)
            obj.put("sizeBytes", item.sizeBytes)
            obj.put("region", item.region)
            obj.put("serial", item.serial)
            if (!item.coverUrl.isNullOrEmpty()) {
                obj.put("coverUrl", item.coverUrl)
            }
            if (!item.romDetailUrl.isNullOrEmpty()) {
                obj.put("romDetailUrl", item.romDetailUrl)
            }
            if (item.isHttpDirect) {
                obj.put("downloadUrl", item.sourceUrl)
            } else {
                obj.put("torrentUrl", item.sourceUrl)
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun isBencodedTorrent(bytes: ByteArray): Boolean =
        bytes.size > 10 && bytes[0] == 'd'.code.toByte()

    private fun extractTorrentOrMagnetFromHtml(html: String, baseUrl: String): String? {
        val magnetRegex = Regex("""magnet:\?xt=urn:btih:[^"'\s<>]+""", RegexOption.IGNORE_CASE)
        magnetRegex.find(html)?.value?.let { return decodeHtmlEntities(it) }

        val torrentHrefRegex = Regex("""href\s*=\s*["']([^"']+\.torrent(?:\?[^"']*)?)["']""", RegexOption.IGNORE_CASE)
        val match = torrentHrefRegex.find(html)?.groupValues?.getOrNull(1) ?: return null
        return try {
            URI(baseUrl).resolve(match).toString()
        } catch (_: Throwable) {
            match
        }
    }

    private fun parseTorrentBytes(bytes: ByteArray, sourceUrl: String): List<StoreItem> {
        val ti = TorrentInfo.bdecode(bytes)
        val fs = ti.files()
        val items = ArrayList<StoreItem>(fs.numFiles())
        for (i in 0 until fs.numFiles()) {
            val fileName = fs.fileName(i)
            if (!isSupportedRomFileName(fileName)) continue
            val filePath = fs.filePath(i)
            val size = fs.fileSize(i)
            val cleanTitle = cleanTitleFromFileName(fileName)
            val region = inferRegion(fileName)
            items.add(
                StoreItem(
                    title = cleanTitle,
                    fileName = fileName,
                    filePathInTorrent = filePath,
                    fileIndex = i,
                    sizeBytes = size,
                    region = region,
                    serial = "",
                    coverUrl = buildLibretroBoxartUrl(cleanTitle),
                    sourceUrl = sourceUrl,
                    isHttpDirect = false
                )
            )
        }
        items.sortBy { it.title.lowercase(Locale.US) }
        return items
    }

    private fun parseJsonCatalog(jsonText: String, baseSourceUrl: String): List<StoreItem> {
        val trimmed = jsonText.trim()
        val array = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            val obj = JSONObject(trimmed)
            obj.optJSONArray("games") ?: obj.optJSONArray("items") ?: JSONArray()
        }

        val items = ArrayList<StoreItem>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val fileName = obj.optString("fileName").ifEmpty {
                obj.optString("file").ifEmpty { obj.optString("title", "Game $i") + ".zip" }
            }
            val title = obj.optString("title").ifEmpty { cleanTitleFromFileName(fileName) }
            val sizeBytes = obj.optLong("sizeBytes", 0L)
            val region = obj.optString("region").ifEmpty { inferRegion(fileName) }
            val serial = obj.optString("serial", "")
            val coverUrl = obj.optString("coverUrl").ifEmpty { buildLibretroBoxartUrl(title) }
            val downloadUrl = obj.optString("downloadUrl", "")
            val torrentUrl = obj.optString("torrentUrl").ifEmpty {
                obj.optString("magnet", baseSourceUrl)
            }
            val fileIndex = obj.optInt("fileIndex", -1)
            val filePath = obj.optString("filePath", fileName)
            val romDetailUrl = obj.optString("romDetailUrl", "").ifEmpty { null }
            val isDirect = downloadUrl.isNotEmpty()

            items.add(
                StoreItem(
                    title = title,
                    fileName = fileName,
                    filePathInTorrent = filePath,
                    fileIndex = if (isDirect) -1 else fileIndex,
                    sizeBytes = sizeBytes,
                    region = region,
                    serial = serial,
                    coverUrl = coverUrl,
                    sourceUrl = if (isDirect) downloadUrl else torrentUrl,
                    isHttpDirect = isDirect,
                    romDetailUrl = romDetailUrl
                )
            )
        }
        items.sortBy { it.title.lowercase(Locale.US) }
        return items
    }

    fun buildLibretroBoxartUrl(cleanTitle: String): String {
        val encoded = Uri.encode(cleanTitle, "()'-.,!")
        return "$LIBRETRO_BOXART_BASE$encoded.png"
    }

    private fun isSupportedRomFileName(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower.endsWith(".zip") || lower.endsWith(".sfc") ||
            lower.endsWith(".smc") || lower.endsWith(".fig") || lower.endsWith(".swc")
    }

    fun cleanTitleFromFileName(fileName: String): String {
        val base = fileName.substringAfterLast('/')
        return base
            .replace(Regex("""\.(zip|sfc|smc|fig|swc)$""", RegexOption.IGNORE_CASE), "")
    }

    fun inferRegion(name: String): String {
        val lower = name.lowercase(Locale.US)
        return when {
            "(usa)" in lower || "(u)" in lower -> "USA"
            "(europe)" in lower || "(eur)" in lower || "(e)" in lower -> "EUR"
            "(japan)" in lower || "(jpn)" in lower || "(j)" in lower -> "JPN"
            "(brazil)" in lower || "(bra)" in lower -> "BRA"
            else -> "PS2"
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "--"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }
}
