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

    private var isUpdating = false

    @OptIn(DelicateCoroutinesApi::class)
    private fun ensureInitialized() {
        try {
            val appCtx = context.applicationContext as android.app.Application
            YoutubeDL.getInstance().init(appCtx)
            FFmpeg.getInstance().init(appCtx)
            if (!isUpdating) {
                isUpdating = true
                GlobalScope.launch(Dispatchers.IO) {
                    try { YoutubeDL.getInstance().updateYoutubeDL(appCtx) } catch (e: Exception) {}
                }
            }
        } catch (e: Exception) {
            throw Exception("InitError: ${e.message}")
        }
    }

    suspend fun searchYoutube(query: String, maxResults: Int = 1): List<Map<String, String>> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Map<String, String>>()
        try {
            ensureInitialized()
            // Búsqueda normal para cuando el usuario escribe en la barra de búsqueda
            val request = YoutubeDLRequest("ytsearch$maxResults:$query")
            request.addOption("--dump-json")
            request.addOption("--flat-playlist") // OPTIMIZACIÓN EXTREMA DE VELOCIDAD
            request.addOption("--no-warnings")
            request.addOption("--ignore-errors")

            val response = YoutubeDL.getInstance().execute(request, null, null)
            val lines = response.out.split("\n") 
            for (line in lines) {
                if (line.isNotBlank() && line.startsWith("{")) {
                    try {
                        val data = JSONObject(line)
                        val id = data.optString("id", "")
                        val title = data.optString("title", "Desconocido")
                        var thumb = data.optString("thumbnail", "")
                        if (data.has("thumbnails")) {
                            val thumbsArray = data.getJSONArray("thumbnails")
                            if (thumbsArray.length() > 0) thumb = thumbsArray.getJSONObject(thumbsArray.length() - 1).optString("url", thumb)
                        }
                        if (id.isNotEmpty()) results.add(mapOf("id" to id, "title" to title, "thumbnail" to thumb))
                    } catch (e: Exception) {}
                }
            }
        } catch (e: Exception) {}
        results
    }

    // Búsqueda rápida de recomendaciones usando ytsearch (flat-playlist + dump-json)
    suspend fun getSongRecommendations(query: String, limit: Int = 12): List<Map<String, String>> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Map<String, String>>()
        try {
            ensureInitialized()
            val request = YoutubeDLRequest("ytsearch$limit:$query")
            request.addOption("--dump-json")
            request.addOption("--flat-playlist")
            request.addOption("--no-warnings")
            request.addOption("--ignore-errors")

            val response = YoutubeDL.getInstance().execute(request, null, null)
            val lines = response.out.split("\n") 
            for (line in lines) {
                if (line.isNotBlank() && line.startsWith("{")) {
                    try {
                        val data = JSONObject(line)
                        val id = data.optString("id", "")
                        val title = data.optString("title", "Desconocido")
                        var thumb = data.optString("thumbnail", "")
                        if (data.has("thumbnails")) {
                            val thumbsArray = data.getJSONArray("thumbnails")
                            if (thumbsArray.length() > 0) thumb = thumbsArray.getJSONObject(thumbsArray.length() - 1).optString("url", thumb)
                        }
                        if (id.isNotEmpty()) results.add(mapOf("id" to id, "title" to title, "thumbnail" to thumb))
                    } catch (e: Exception) {}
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
    suspend fun extractPlaylistTracks(playlistUrl: String): Pair<String, List<Map<String, String>>> = withContext(Dispatchers.IO) {
        val tracks = mutableListOf<Map<String, String>>()
        var playlistTitle = "Playlist Descargada"
        try {
            ensureInitialized()
            val request = YoutubeDLRequest(playlistUrl).applySensitiveBypass().also { getRellyAppContext()?.let { c -> prefetchLyricsForDownloadedTrack(c, playlistUrl) } }.also { saveRellySourceUrl(playlistUrl) }
            request.addOption("--dump-json")
            request.addOption("--flat-playlist") // Rápida lectura sin descargar
            request.addOption("--no-warnings")
            request.addOption("--ignore-errors")

            val response = YoutubeDL.getInstance().execute(request, null, null)
            val lines = response.out.split("\n")
            for (line in lines) {
                if (line.isNotBlank() && line.startsWith("{")) {
                    try {
                        val data = JSONObject(line)
                        val id = data.optString("id", "")
                        val title = data.optString("title", "Pista Desconocida")
                        var thumb = data.optString("thumbnail", "")
                        if (data.has("thumbnails")) {
                            val thumbsArray = data.getJSONArray("thumbnails")
                            if (thumbsArray.length() > 0) {
                                thumb = thumbsArray.getJSONObject(thumbsArray.length() - 1).optString("url", thumb)
                            }
                        }
                        val pTitle = data.optString("playlist_title", "")
                        if (pTitle.isNotBlank() && playlistTitle == "Playlist Descargada") {
                            playlistTitle = pTitle
                        }
                        if (id.isNotEmpty()) {
                            tracks.add(mapOf("id" to id, "title" to title, "thumbnail" to thumb))
                        }
                    } catch (e: Exception) {}
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("YtDlpRepository", "Error extrayendo playlist: ${e.message}", e)
        }
        Pair(playlistTitle, tracks)
    }

    suspend fun getStreamUrl(videoId: String): String = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            val request = YoutubeDLRequest("https://www.youtube.com/watch?v=$videoId").applySensitiveBypass()
            request.addOption("--dump-json")
            request.addOption("--no-warnings")
            request.addOption("--ignore-errors")
            request.addOption("-f", "bestaudio/best")
            
            val response = YoutubeDL.getInstance().execute(request, null, null)
            val data = JSONObject(response.out.split("\n")?.first() ?: "")
            data.optString("url", "")
        } catch (e: Exception) { "" }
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
                ensureInitialized()
                val searchUrl = "https://www.youtube.com/results?search_query=" +
                    java.net.URLEncoder.encode(cleanArtist, "UTF-8") + "&sp=EgIQAg%253D%253D"

                var channelUrl = ""
                var channelTitle = cleanArtist
                var avatarUrl = ""

                val reqSearch = YoutubeDLRequest(searchUrl).applySensitiveBypass().apply {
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

                if (channelUrl.isBlank()) return@withContext null

                val baseChannel = channelUrl.trimEnd('/')
                    .removeSuffix("/videos")
                    .removeSuffix("/playlists")
                    .removeSuffix("/releases")
                    .removeSuffix("/streams")
                    .removeSuffix("/featured")

                val rawUploads = fetchFlatEntries("$baseChannel/videos", limit = 0, isPlaylistList = false).toMutableList()
                if (rawUploads.isEmpty()) {
                    rawUploads.addAll(fetchFlatEntries("$baseChannel/streams", limit = 0, isPlaylistList = false))
                }
                val seenVideoIds = HashSet<String>()
                val uploads = rawUploads.filter { entry ->
                    val id = entry["id"].orEmpty()
                    id.isNotEmpty() && seenVideoIds.add(id)
                }

                val rawReleases = fetchFlatEntries("$baseChannel/releases", limit = 0, isPlaylistList = true)
                val rawPlaylists = fetchFlatEntries("$baseChannel/playlists", limit = 0, isPlaylistList = true)
                val seenPlaylistKeys = HashSet<String>()
                val playlists = (rawReleases + rawPlaylists).filter { entry ->
                    val key = entry["id"].orEmpty().ifBlank { entry["url"].orEmpty() }
                    key.isNotEmpty() && seenPlaylistKeys.add(key)
                }

                if (avatarUrl.isBlank()) {
                    val reqCh = YoutubeDLRequest(baseChannel).applySensitiveBypass().apply {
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

                val result = YouTubeArtistChannel(
                    artistQuery = cleanArtist,
                    channelTitle = channelTitle,
                    channelUrl = baseChannel,
                    avatarUrl = avatarUrl,
                    uploads = uploads,
                    playlists = playlists
                )
                saveChannelCache(cacheFile, result)
                result
            } catch (_: Exception) {
                parseCachedChannel(cleanArtist, cacheFile)
            }
        }

    suspend fun extractChannelPlaylistItems(playlistUrl: String, limit: Int = 0): List<YtEntry> =
        withContext(Dispatchers.IO) {
            if (playlistUrl.isBlank()) return@withContext emptyList()
            try {
                ensureInitialized()
                fetchFlatEntries(playlistUrl, limit, isPlaylistList = false)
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
        val req = YoutubeDLRequest(targetUrl).applySensitiveBypass().apply {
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
                val id = obj.optString("id", "")
                val title = obj.optString("title", "Sin título")
                var thumb = extractBestThumb(obj)
                if (!isPlaylistList && id.length == 11 && !id.startsWith("PL") && !id.startsWith("OL")) {
                    if (thumb.isBlank() || thumb.contains("/vi_webp/")) {
                        thumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                    }
                }
                val url = obj.optString("webpage_url", "").ifBlank { obj.optString("url", "") }
                if (id.isNotEmpty()) {
                    list.add(
                        mapOf(
                            "id" to id,
                            "title" to title,
                            "thumbnail" to thumb,
                            "url" to url
                        )
                    )
                }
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
            val channels = mutableListOf<YtEntry>()
            val seenUrls = HashSet<String>()
            try {
                ensureInitialized()
                val searchUrl = "https://www.youtube.com/results?search_query=" +
                    java.net.URLEncoder.encode(cleanQuery, "UTF-8") + "&sp=EgIQAg%253D%253D"
                val req = YoutubeDLRequest(searchUrl).applySensitiveBypass().apply {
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
                                channels.add(
                                    mapOf(
                                        "title" to title,
                                        "url" to cleanUrl,
                                        "thumbnail" to avatar
                                    )
                                )
                                if (channels.size >= maxResults) break
                            }
                        }
                    } catch (_: Exception) {}
                }

                if (channels.isEmpty()) {
                    val reqFb = YoutubeDLRequest("ytsearch2:$cleanQuery").apply {
                        addOption("--dump-json")
                        addOption("--flat-playlist")
                        addOption("--no-warnings")
                        addOption("--ignore-errors")
                    }
                    val respFb = YoutubeDL.getInstance().execute(reqFb, null, null)
                    for (line in respFb.out.split("\n")) {
                        if (line.isBlank() || !line.startsWith("{")) continue
                        try {
                            val obj = JSONObject(line)
                            val chUrl = obj.optString("uploader_url", "").ifBlank { obj.optString("channel_url", "") }.removeSuffix("/")
                            val chName = obj.optString("uploader", "").ifBlank { obj.optString("channel", "") }
                            if (chUrl.isNotBlank() && chName.isNotBlank() && seenUrls.add(chUrl.lowercase())) {
                                channels.add(
                                    mapOf(
                                        "title" to chName,
                                        "url" to chUrl,
                                        "thumbnail" to ""
                                    )
                                )
                                if (channels.size >= maxResults) break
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
