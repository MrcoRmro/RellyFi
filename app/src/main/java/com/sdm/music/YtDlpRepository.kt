package com.sdm.music

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class YtDlpRepository(private val context: Context) {

    companion object {
        @Volatile private var engineInitialized = false
        private const val STREAM_CACHE_TTL_MS = 20L * 60L * 1000L
        private val streamUrlCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()
        private val VALID_VIDEO_ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")
        private val UNAVAILABLE_TITLES = setOf(
            "[private video]",
            "[deleted video]",
            "[video privado]",
            "[video eliminado]",
            "[unavailable video]",
            "[video no disponible]",
            "[unplayable]",
            "unplayable"
        )

        internal fun isValidVideoEntry(id: String, title: String): Boolean {
            if (!VALID_VIDEO_ID_REGEX.matches(id.trim())) return false
            val low = title.trim().lowercase()
            return low.isNotEmpty() && low !in UNAVAILABLE_TITLES
        }
    }

    private fun ensureInitialized() {
        if (engineInitialized) return
        synchronized(YtDlpRepository::class.java) {
            if (engineInitialized) return
            try {
                val appCtx = context.applicationContext as android.app.Application
                YoutubeDL.getInstance().init(appCtx)
                FFmpeg.getInstance().init(appCtx)
                engineInitialized = true
            } catch (e: Exception) {
                throw Exception("InitError: ${e.message}")
            }
        }
    }

    suspend fun searchYoutube(query: String, maxResults: Int = 1): List<YtEntry> = withContext(Dispatchers.IO) {
        val fast = YouTubeInnerTubeClient.searchVideos(query, maxResults)
        if (fast.isNotEmpty()) return@withContext fast

        val results = mutableListOf<YtEntry>()
        try {
            ensureInitialized()
            val request = YoutubeDLRequest("ytsearch$maxResults:$query")
            request.addOption("--dump-json")
            request.addOption("--flat-playlist")
            request.addOption("--no-warnings")
            request.addOption("--ignore-errors")

            val response = YtDlpConcurrencyGuard.foreground {
                YoutubeDL.getInstance().execute(request, null, null)
            }
            for (line in response.out.split("\n")) {
                if (line.isNotBlank() && line.startsWith("{")) {
                    try {
                        val data = JSONObject(line)
                        val id = data.optString("id", "")
                        val title = data.optString("title", "Desconocido")
                        var thumb = extractBestThumb(data)
                        if (thumb.isBlank() && id.length == 11) {
                            thumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                        }
                        if (id.isNotEmpty()) results.add(mapOf("id" to id, "title" to title, "thumbnail" to thumb))
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
        results
    }

    // Búsqueda rápida de recomendaciones usando ytsearch (flat-playlist + dump-json)
    suspend fun getSongRecommendations(query: String, limit: Int = 12): List<YtEntry> = withContext(Dispatchers.IO) {
        val fast = YouTubeInnerTubeClient.searchVideos(query, limit)
        if (fast.isNotEmpty()) return@withContext fast

        val results = mutableListOf<YtEntry>()
        try {
            ensureInitialized()
            val request = YoutubeDLRequest("ytsearch$limit:$query")
            request.addOption("--dump-json")
            request.addOption("--flat-playlist")
            request.addOption("--no-warnings")
            request.addOption("--ignore-errors")

            val response = YtDlpConcurrencyGuard.background {
                YoutubeDL.getInstance().execute(request, null, null)
            }
            for (line in response.out.split("\n")) {
                if (line.isNotBlank() && line.startsWith("{")) {
                    try {
                        val data = JSONObject(line)
                        val id = data.optString("id", "")
                        val title = data.optString("title", "Desconocido")
                        var thumb = extractBestThumb(data)
                        if (thumb.isBlank() && id.length == 11) {
                            thumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                        }
                        if (id.isNotEmpty()) results.add(mapOf("id" to id, "title" to title, "thumbnail" to thumb))
                    } catch (_: Exception) {}
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("YtDlpRepository", "Error en getSongRecommendations: ${e.message}", e)
        }
        results
    }

    suspend fun getStrictMusicRecommendations(artist: String, limit: Int = 15): List<Map<String, String>> {
        return getSongRecommendations("$artist Mix", limit)
    }

    // Extracción ultra rápida de lista de reproducción sin descargar audio
    suspend fun extractPlaylistTracks(playlistUrl: String): Pair<String, List<YtEntry>> = withContext(Dispatchers.IO) {
        val inner = YouTubeInnerTubeClient.fetchPlaylistWithMeta(playlistUrl)
        val innertubeGot = inner.entries.size
        val expected = inner.expectedCount
        val belowThreshold = expected != null && expected > 0 && innertubeGot.toDouble() < (expected * 0.95)
        val needsFlatFallback = innertubeGot == 0 || inner.hadContinuationError || belowThreshold

        if (!needsFlatFallback) {
            logRellyDl(
                "PLAYLIST_VERIFY expected=${expected ?: -1} innertubeGot=$innertubeGot " +
                    "usedFlatFallback=false finalTotal=$innertubeGot"
            )
            return@withContext Pair(inner.title, inner.entries)
        }

        val flatResult = fetchFlatPlaylistViaWarmEngine(playlistUrl)
        val mergedTracks = mergePlaylistTracksPreservingOrder(inner.entries, flatResult.entries)
        val finalTitle = inner.title
            .takeIf { it.isNotBlank() && it != "Playlist Descargada" && it != "Playlist" }
            ?: flatResult.title.takeIf { it.isNotBlank() }
            ?: inner.title.ifBlank { "Playlist Descargada" }
        val finalExpected = expected ?: flatResult.expectedCount

        logRellyDl(
            "PLAYLIST_VERIFY expected=${finalExpected ?: -1} innertubeGot=$innertubeGot " +
                "usedFlatFallback=true finalTotal=${mergedTracks.size}"
        )
        Pair(finalTitle, mergedTracks)
    }

    private data class FlatPlaylistResult(
        val title: String,
        val expectedCount: Int?,
        val entries: List<YtEntry>
    )

    private suspend fun fetchFlatPlaylistViaWarmEngine(playlistUrl: String): FlatPlaylistResult {
        val listId = Regex("[?&]list=([a-zA-Z0-9_-]+)").find(playlistUrl)?.groupValues?.getOrNull(1).orEmpty()
        val targetUrl = if (listId.isNotBlank() && !listId.startsWith("RD")) {
            "https://www.youtube.com/playlist?list=$listId"
        } else {
            playlistUrl
        }

        val tracks = mutableListOf<YtEntry>()
        val seenIds = HashSet<String>()
        var playlistTitle = ""
        var flatCount: Int? = null

        try {
            ensureInitialized()
            val request = YoutubeDLRequest(targetUrl).apply {
                addOption("--flat-playlist")
                addOption("--dump-single-json")
                addOption("--no-warnings")
                addOption("--ignore-errors")
                addOption("--yes-playlist")
                addOption("--no-js-runtimes")
                val cookieFile = java.io.File(context.filesDir, "youtube_cookies.txt")
                if (cookieFile.isFile && cookieFile.length() > 0L) {
                    addOption("--cookies", cookieFile.absolutePath)
                }
            }

            val (response, _) = YtDlpConcurrencyGuard.foreground {
                YtDlpWarmEngine.execute(
                    context = context,
                    request = request,
                    tag = "PlaylistFlatVerify"
                )
            }

            val jsonLine = response.out.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("{") }
                ?: return FlatPlaylistResult("", null, emptyList())

            val root = JSONObject(jsonLine)
            playlistTitle = root.optString("title", "").trim()
                .ifBlank { root.optString("playlist_title", "").trim() }
            flatCount = root.optInt("playlist_count", -1).takeIf { it > 0 }

            fun collectFlatEntries(arr: org.json.JSONArray?, depth: Int) {
                if (arr == null || depth > 4) return
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val nested = obj.optJSONArray("entries")
                    if (nested != null) {
                        collectFlatEntries(nested, depth + 1)
                        continue
                    }
                    val rawId = obj.optString("id", "").trim()
                    val rawUrl = obj.optString("url", "").ifBlank { obj.optString("webpage_url", "") }
                    val id = if (VALID_VIDEO_ID_REGEX.matches(rawId)) {
                        rawId
                    } else {
                        FastAudioStreamCache.extractVideoId(rawUrl)
                    }
                    val title = obj.optString("title", "").trim()
                        .ifBlank { if (VALID_VIDEO_ID_REGEX.matches(id)) "Video $id" else "" }
                    if (!isValidVideoEntry(id, title) || !seenIds.add(id)) continue

                    var thumb = extractBestThumb(obj)
                    if (thumb.isBlank() || thumb.contains("/vi_webp/")) {
                        thumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                    }
                    tracks.add(
                        mapOf(
                            "id" to id,
                            "title" to title,
                            "thumbnail" to thumb,
                            "url" to "https://www.youtube.com/watch?v=$id"
                        )
                    )
                }
            }

            collectFlatEntries(root.optJSONArray("entries"), 0)
        } catch (e: Exception) {
            android.util.Log.e("YtDlpRepository", "Error en flat-playlist fallback: ${e.message}", e)
        }
        return FlatPlaylistResult(playlistTitle, flatCount, tracks)
    }

    private fun mergePlaylistTracksPreservingOrder(
        innerTracks: List<YtEntry>,
        flatTracks: List<YtEntry>
    ): List<YtEntry> {
        if (flatTracks.isEmpty()) return innerTracks
        if (innerTracks.isEmpty()) return flatTracks

        val innerById = LinkedHashMap<String, YtEntry>(innerTracks.size)
        for (item in innerTracks) {
            val id = item["id"]?.trim().orEmpty()
            if (id.isNotEmpty() && !innerById.containsKey(id)) {
                innerById[id] = item
            }
        }

        val merged = ArrayList<YtEntry>(maxOf(innerTracks.size, flatTracks.size))
        val mergedIds = HashSet<String>(flatTracks.size + innerTracks.size)

        for (flatItem in flatTracks) {
            val id = flatItem["id"]?.trim().orEmpty()
            if (id.isEmpty() || !mergedIds.add(id)) continue
            val innerItem = innerById[id]
            if (innerItem != null) {
                val chosenTitle = innerItem["title"]?.takeIf { it.isNotBlank() && !it.startsWith("Video ") }
                    ?: flatItem["title"].orEmpty()
                val chosenThumb = innerItem["thumbnail"]?.takeIf { it.isNotBlank() }
                    ?: flatItem["thumbnail"].orEmpty()
                merged.add(
                    mapOf(
                        "id" to id,
                        "title" to chosenTitle,
                        "thumbnail" to chosenThumb,
                        "url" to "https://www.youtube.com/watch?v=$id"
                    )
                )
            } else {
                merged.add(flatItem)
            }
        }

        // Si InnerTube encontró temas válidos que no estaban en flatTracks, insertarlos conservando su posición relativa.
        for (i in innerTracks.indices) {
            val item = innerTracks[i]
            val id = item["id"]?.trim().orEmpty()
            if (id.isEmpty() || id in mergedIds) continue

            var insertAt = -1
            for (prev in i - 1 downTo 0) {
                val prevId = innerTracks[prev]["id"]?.trim().orEmpty()
                if (prevId in mergedIds) {
                    val idx = merged.indexOfFirst { it["id"] == prevId }
                    if (idx >= 0) {
                        insertAt = idx + 1
                        break
                    }
                }
            }
            if (insertAt < 0) {
                for (next in i + 1 until innerTracks.size) {
                    val nextId = innerTracks[next]["id"]?.trim().orEmpty()
                    if (nextId in mergedIds) {
                        val idx = merged.indexOfFirst { it["id"] == nextId }
                        if (idx >= 0) {
                            insertAt = idx
                            break
                        }
                    }
                }
            }
            if (insertAt in 0..merged.size) {
                merged.add(insertAt, item)
            } else {
                merged.add(item)
            }
            mergedIds.add(id)
        }

        return merged
    }

    suspend fun getStreamUrl(videoId: String): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        streamUrlCache[videoId]?.let { (cachedUrl, ts) ->
            if (now - ts < STREAM_CACHE_TTL_MS && cachedUrl.startsWith("http")) {
                return@withContext cachedUrl
            }
        }
        try {
            val resolved = FastAudioDownloadEngine.resolveStreamForPlayback(
                context = context,
                ytUrl = "https://www.youtube.com/watch?v=$videoId",
                tag = "RepoGetStream"
            )
            val url = resolved?.directUrl.orEmpty()
            if (url.isNotEmpty()) {
                if (streamUrlCache.size > 200) streamUrlCache.clear()
                streamUrlCache[videoId] = Pair(url, now)
            }
            url
        } catch (_: Exception) { "" }
    }

    private val channelCacheDir by lazy {
        java.io.File(context.cacheDir, "yt_channels").apply { mkdirs() }
    }

    private fun channelCacheFile(artistName: String): java.io.File {
        val safe = artistName.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_")
        return java.io.File(channelCacheDir, "ch_full_v5_$safe.json")
    }

    suspend fun resolveArtistChannel(artistName: String, forceRefresh: Boolean = false): YouTubeArtistChannel? =
        withContext(Dispatchers.IO) {
            val cleanArtist = artistName.trim()
            if (cleanArtist.isEmpty()) return@withContext null

            val cacheFile = channelCacheFile(cleanArtist)
            val maxAgeMs = 24L * 60L * 60L * 1000L
            if (!forceRefresh && cacheFile.exists() && (System.currentTimeMillis() - cacheFile.lastModified()) < maxAgeMs) {
                parseCachedChannel(cleanArtist, cacheFile)?.let { return@withContext it }
            }

            try {
                val fastChannel = YouTubeInnerTubeClient.resolveArtistChannel(cleanArtist)
                if (fastChannel != null) {
                    saveChannelCache(cacheFile, fastChannel)
                    return@withContext fastChannel
                }

                ensureInitialized()
                val result = YtDlpConcurrencyGuard.foreground {
                    val searchUrl = "https://www.youtube.com/results?search_query=" +
                        java.net.URLEncoder.encode(cleanArtist, "UTF-8") + "&sp=EgIQAg%253D%253D"

                    var channelUrl = ""
                    var channelTitle = cleanArtist
                    var avatarUrl = ""

                    val reqSearch = YoutubeDLRequest(searchUrl).apply {
                        addOption("--dump-json")
                        addOption("--flat-playlist")
                        addOption("--playlist-end", "5")
                        addOption("--no-warnings")
                        addOption("--ignore-errors")
                    }
                    val respSearch = YoutubeDL.getInstance().execute(reqSearch, null, null)
                    for (line in respSearch.out.split("\n")) {
                        if (line.isBlank() || !line.startsWith("{")) continue
                        val obj = JSONObject(line)
                        val u = obj.optString("url", "").ifBlank { obj.optString("webpage_url", "") }
                        if (u.contains("youtube.com/@") || u.contains("youtube.com/channel/") || u.contains("youtube.com/c/")) {
                            channelUrl = u
                            channelTitle = obj.optString("title", "").ifBlank { obj.optString("uploader", cleanArtist) }
                            avatarUrl = extractBestThumb(obj)
                            break
                        }
                    }

                    if (channelUrl.isBlank()) {
                        val reqFallback = YoutubeDLRequest("ytsearch1:$cleanArtist").apply {
                            addOption("--dump-json")
                            addOption("--flat-playlist")
                            addOption("--no-warnings")
                            addOption("--ignore-errors")
                        }
                        val respFb = YoutubeDL.getInstance().execute(reqFallback, null, null)
                        val firstLine = respFb.out.split("\n").firstOrNull { it.trim().startsWith("{") }
                        if (firstLine != null) {
                            val obj = JSONObject(firstLine)
                            channelUrl = obj.optString("uploader_url", "").ifBlank { obj.optString("channel_url", "") }
                            channelTitle = obj.optString("uploader", "").ifBlank { obj.optString("channel", cleanArtist) }
                        }
                    }

                    if (channelUrl.isBlank()) return@foreground null

                    val baseChannel = channelUrl.trimEnd(Char(47))
                        .removeSuffix("/videos")
                        .removeSuffix("/playlists")
                        .removeSuffix("/releases")
                        .removeSuffix("/streams")
                        .removeSuffix("/featured")

                    val rawUploads = fetchFlatEntries("$baseChannel/videos", limit = 40, isPlaylistList = false).toMutableList()
                    if (rawUploads.isEmpty()) {
                        rawUploads.addAll(fetchFlatEntries("$baseChannel/streams", limit = 30, isPlaylistList = false))
                    }
                    val seenVideoIds = HashSet<String>()
                    val uploads = rawUploads.filter { entry ->
                        val id = entry["id"].orEmpty()
                        id.isNotEmpty() && seenVideoIds.add(id)
                    }

                    val rawReleases = fetchFlatEntries("$baseChannel/releases", limit = 20, isPlaylistList = true)
                    val rawPlaylists = fetchFlatEntries("$baseChannel/playlists", limit = 20, isPlaylistList = true)
                    val seenPlaylistKeys = HashSet<String>()
                    val playlists = (rawReleases + rawPlaylists).filter { entry ->
                        val key = entry["id"].orEmpty().ifBlank { entry["url"].orEmpty() }
                        key.isNotEmpty() && seenPlaylistKeys.add(key)
                    }

                    if (avatarUrl.isBlank()) {
                        val reqCh = YoutubeDLRequest(baseChannel).apply {
                            addOption("--dump-single-json")
                            addOption("--flat-playlist")
                            addOption("--playlist-end", "1")
                            addOption("--no-warnings")
                            addOption("--ignore-errors")
                        }
                        val respCh = try { YoutubeDL.getInstance().execute(reqCh, null, null).out } catch (_: Exception) { "" }
                        val jsonLine = respCh.split("\n").firstOrNull { it.trim().startsWith("{") }
                        if (jsonLine != null) {
                            val chObj = JSONObject(jsonLine)
                            avatarUrl = extractBestThumb(chObj)
                            if (channelTitle == cleanArtist) {
                                channelTitle = chObj.optString("uploader", "").ifBlank { chObj.optString("title", cleanArtist) }
                            }
                        }
                    }

                    YouTubeArtistChannel(
                        artistQuery = cleanArtist,
                        channelTitle = channelTitle,
                        channelUrl = baseChannel,
                        avatarUrl = avatarUrl,
                        uploads = uploads,
                        playlists = playlists
                    )
                }
                if (result != null) saveChannelCache(cacheFile, result)
                result
            } catch (_: Exception) {
                parseCachedChannel(cleanArtist, cacheFile)
            }
        }

    suspend fun extractChannelPlaylistItems(playlistUrl: String, limit: Int = 0): List<YtEntry> =
        withContext(Dispatchers.IO) {
            if (playlistUrl.isBlank()) return@withContext emptyList()
            val fast = YouTubeInnerTubeClient.fetchPlaylist(playlistUrl, limit).second
            if (fast.isNotEmpty()) return@withContext fast
            try {
                ensureInitialized()
                YtDlpConcurrencyGuard.foreground {
                    fetchFlatEntries(playlistUrl, limit, isPlaylistList = false)
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

    suspend fun resolvePlaylistThumbnail(playlistUrl: String, playlistId: String = ""): String =
        withContext(Dispatchers.IO) {
            val listId = playlistId.ifBlank {
                Regex("[?&]list=([a-zA-Z0-9_-]+)").find(playlistUrl)?.groupValues?.getOrNull(1).orEmpty()
            }
            val targetUrl = if (listId.isNotEmpty()) {
                "https://www.youtube.com/playlist?list=$listId"
            } else {
                playlistUrl
            }
            if (targetUrl.isBlank()) return@withContext ""

            try {
                val conn = (java.net.URL(targetUrl).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                    instanceFollowRedirects = true
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                    )
                    setRequestProperty("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
                }
                val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                conn.disconnect()

                val firstVid = Regex("\"videoId\"\\s*:\\s*\"([a-zA-Z0-9_-]{11})\"").find(html)?.groupValues?.getOrNull(1).orEmpty()
                if (firstVid.isNotEmpty()) {
                    return@withContext "https://i.ytimg.com/vi/$firstVid/hqdefault.jpg"
                }

                val ogUrl = Regex("<meta\\s+property=\"og:image\"\\s+content=\"([^\"]+)\"").find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&").orEmpty()
                if (ogUrl.isNotBlank() && !ogUrl.contains("yt_logo") && !ogUrl.contains("default_banner")) {
                    return@withContext ogUrl
                }
            } catch (_: Exception) {}

            try {
                ensureInitialized()
                val first = fetchFlatEntries(targetUrl, limit = 1, isPlaylistList = false)
                first.firstOrNull()?.get("thumbnail").orEmpty()
            } catch (_: Exception) {
                ""
            }
        }

    private fun fetchFlatEntries(targetUrl: String, limit: Int = 0, isPlaylistList: Boolean = false): List<YtEntry> {
        val list = mutableListOf<YtEntry>()
        val seenIds = HashSet<String>()
        val req = YoutubeDLRequest(targetUrl).apply {
            addOption("--dump-json")
            addOption("--flat-playlist")
            if (limit > 0) {
                addOption("--playlist-end", limit.toString())
            }
            addOption("--no-warnings")
            addOption("--ignore-errors")
        }
        val response = YoutubeDL.getInstance().execute(req, null, null)
        for (line in response.out.split("\n")) {
            if (line.isBlank() || !line.startsWith("{")) continue
            try {
                val obj = JSONObject(line)
                val id = obj.optString("id", "").trim()
                val title = obj.optString("title", "Sin título").trim()
                if (id.isEmpty()) continue
                if (!isPlaylistList && !isValidVideoEntry(id, title)) continue
                if (!seenIds.add(id)) continue
                var thumb = extractBestThumb(obj)
                if (!isPlaylistList && id.length == 11 && !id.startsWith("PL") && !id.startsWith("OL")) {
                    if (thumb.isBlank() || thumb.contains("/vi_webp/")) {
                        thumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                    }
                }
                val url = obj.optString("webpage_url", "").ifBlank { obj.optString("url", "") }
                list.add(
                    mapOf(
                        "id" to id,
                        "title" to title,
                        "thumbnail" to thumb,
                        "url" to url
                    )
                )
            } catch (_: Exception) {}
        }
        return list
    }

    private fun extractBestThumb(obj: JSONObject): String {
        var thumb = ""
        val arrayKeys = listOf("thumbnails", "playlist_thumbnails")
        for (k in arrayKeys) {
            val arr = obj.optJSONArray(k)
            if (arr != null && arr.length() > 0) {
                for (i in arr.length() - 1 downTo 0) {
                    val candidate = arr.optJSONObject(i)?.optString("url", "").orEmpty()
                    if (candidate.isNotBlank() && !candidate.contains(".webp")) {
                        thumb = candidate
                        break
                    }
                }
                if (thumb.isBlank()) {
                    for (i in arr.length() - 1 downTo 0) {
                        val candidate = arr.optJSONObject(i)?.optString("url", "").orEmpty()
                        if (candidate.isNotBlank()) {
                            thumb = candidate
                            break
                        }
                    }
                }
                if (thumb.isNotBlank()) break
            }
        }
        if (thumb.isBlank()) {
            thumb = obj.optString("thumbnail", "")
        }
        if (thumb.isBlank()) {
            val entries = obj.optJSONArray("entries")
            if (entries != null && entries.length() > 0) {
                val firstEntry = entries.optJSONObject(0)
                if (firstEntry != null) {
                    thumb = extractBestThumb(firstEntry)
                }
            }
        }
        return if (thumb.startsWith("//")) "https:$thumb" else thumb
    }

    private fun saveChannelCache(file: java.io.File, ch: YouTubeArtistChannel) {
        try {
            val root = JSONObject().apply {
                put("artistQuery", ch.artistQuery)
                put("channelTitle", ch.channelTitle)
                put("channelUrl", ch.channelUrl)
                put("avatarUrl", ch.avatarUrl)
                put("uploads", org.json.JSONArray(ch.uploads.map { JSONObject(it) }))
                put("playlists", org.json.JSONArray(ch.playlists.map { JSONObject(it) }))
            }
            file.writeText(root.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    private fun parseCachedChannel(artistQuery: String, file: java.io.File): YouTubeArtistChannel? {
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val uploadsArr = root.optJSONArray("uploads") ?: org.json.JSONArray()
            val playlistsArr = root.optJSONArray("playlists") ?: org.json.JSONArray()
            val uploads = (0 until uploadsArr.length()).map { i ->
                val o = uploadsArr.getJSONObject(i)
                mapOf("id" to o.optString("id"), "title" to o.optString("title"), "thumbnail" to o.optString("thumbnail"), "url" to o.optString("url"))
            }
            val playlists = (0 until playlistsArr.length()).map { i ->
                val o = playlistsArr.getJSONObject(i)
                mapOf("id" to o.optString("id"), "title" to o.optString("title"), "thumbnail" to o.optString("thumbnail"), "url" to o.optString("url"))
            }
            YouTubeArtistChannel(
                artistQuery = artistQuery,
                channelTitle = root.optString("channelTitle", artistQuery),
                channelUrl = root.optString("channelUrl", ""),
                avatarUrl = root.optString("avatarUrl", ""),
                uploads = uploads,
                playlists = playlists
            )
        } catch (_: Exception) {
            null
        }
    }


    suspend fun searchChannels(query: String, maxResults: Int = 3): List<YtEntry> =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) return@withContext emptyList()
            val fast = YouTubeInnerTubeClient.searchChannels(cleanQuery, maxResults)
            if (fast.isNotEmpty()) return@withContext fast

            val channels = mutableListOf<YtEntry>()
            val seenUrls = HashSet<String>()
            try {
                ensureInitialized()
                YtDlpConcurrencyGuard.foreground {
                    val searchUrl = "https://www.youtube.com/results?search_query=" +
                        java.net.URLEncoder.encode(cleanQuery, "UTF-8") + "&sp=EgIQAg%253D%253D"
                    val req = YoutubeDLRequest(searchUrl).apply {
                        addOption("--dump-json")
                        addOption("--flat-playlist")
                        addOption("--playlist-end", "6")
                        addOption("--no-warnings")
                        addOption("--ignore-errors")
                    }
                    val resp = YoutubeDL.getInstance().execute(req, null, null)
                    for (line in resp.out.split("\n")) {
                        if (line.isBlank() || !line.startsWith("{")) continue
                        try {
                            val obj = JSONObject(line)
                            val rawUrl = obj.optString("url", "").ifBlank { obj.optString("webpage_url", "") }
                            if (rawUrl.contains("youtube.com/@") || rawUrl.contains("youtube.com/channel/") || rawUrl.contains("youtube.com/c/")) {
                                val cleanUrl = rawUrl.removeSuffix("/")
                                if (seenUrls.add(cleanUrl.lowercase())) {
                                    val title = obj.optString("title", "").ifBlank { obj.optString("uploader", cleanQuery) }
                                    val avatar = extractBestThumb(obj)
                                    channels.add(mapOf("title" to title, "url" to cleanUrl, "thumbnail" to avatar))
                                    if (channels.size >= maxResults) break
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {}
            channels
        }

}

typealias YtEntry = Map<String, String>

data class YouTubeArtistChannel(
    val artistQuery: String,
    val channelTitle: String,
    val channelUrl: String,
    val avatarUrl: String,
    val uploads: List<YtEntry>,
    val playlists: List<YtEntry>
)



private fun saveRellySourceUrl(rawUrl: String?, titleHint: String? = null) {
    val url = rawUrl?.trim() ?: return
    if (!url.contains("youtu")) return
    try {
        val baseDir = android.os.Environment.getExternalStorageDirectory()
        val pkgDir = java.io.File(baseDir, "Android/data/com.sdm.music/files/Base-Lyrics").apply { mkdirs() }
        val mapFile = java.io.File(pkgDir, ".sources.json")
        val json = if (mapFile.exists()) {
            try { org.json.JSONObject(mapFile.readText(Charsets.UTF_8)) } catch (_: Exception) { org.json.JSONObject() }
        } else {
            org.json.JSONObject()
        }
        val idMatch = Regex("(?:v=|youtu\\.be/|shorts/|embed/)([a-zA-Z0-9_-]{11})").find(url)
        val vid = idMatch?.groupValues?.get(1) ?: ""
        if (vid.isNotEmpty()) {
            json.put("last_url", url)
            json.put("vid_$vid", url)
            if (!titleHint.isNullOrBlank()) {
                json.put(titleHint.trim().lowercase(), url)
            }
            mapFile.writeText(json.toString(), Charsets.UTF_8)
        }
    } catch (_: Exception) {}
}


private fun prefetchLyricsForDownloadedTrack(context: android.content.Context, videoUrl: String?, titleHint: String? = null) {
    val cleanUrl = videoUrl?.trim().orEmpty()
    val cleanTitle = titleHint?.trim().orEmpty()
    if (cleanUrl.isEmpty() && cleanTitle.isEmpty()) return
    Thread {
        try {
            val baseDir = android.os.Environment.getExternalStorageDirectory()
            val pkgDir = java.io.File(baseDir, "Android/data/com.sdm.music/files/Base-Lyrics").apply { mkdirs() }
            if (cleanUrl.contains("youtu")) {
                val mapFile = java.io.File(pkgDir, ".sources.json")
                val json = if (mapFile.exists()) {
                    try { org.json.JSONObject(mapFile.readText(Charsets.UTF_8)) } catch (_: Exception) { org.json.JSONObject() }
                } else {
                    org.json.JSONObject()
                }
                val idMatch = Regex("""(?:v=|youtu\.be/|shorts/|embed/)([a-zA-Z0-9_-]{11})""").find(cleanUrl)
                val vid = idMatch?.groupValues?.get(1).orEmpty()
                if (vid.isNotEmpty()) {
                    json.put("last_url", cleanUrl)
                    json.put("vid_$vid", cleanUrl)
                }
                if (cleanTitle.isNotEmpty()) {
                    json.put(cleanTitle.lowercase(), cleanUrl)
                }
                mapFile.writeText(json.toString(), Charsets.UTF_8)
            }
            val safeName = (if (cleanTitle.isNotEmpty()) cleanTitle else cleanUrl.substringAfterLast("/"))
                .replace(Regex("""[^a-zA-Z0-9áéíóúÁÉÍÓÚñÑ _-]"""), "")
                .trim()
            if (safeName.isNotEmpty()) {
                val targetLrc = java.io.File(pkgDir, "$safeName.lrc")
                if (!targetLrc.exists() || targetLrc.length() == 0L) {
                    try { Class.forName("com.sdm.music.LrcManager") } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }.start()
}

private fun getRellyAppContext(): android.content.Context? {
    return try {
        val atClass = Class.forName("android.app.ActivityThread")
        val app = atClass.getMethod("currentApplication").invoke(null) as? android.app.Application
        app?.applicationContext
    } catch (_: Exception) {
        null
    }
}
