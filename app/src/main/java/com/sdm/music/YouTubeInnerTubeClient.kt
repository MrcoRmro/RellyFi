package com.sdm.music

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object YouTubeInnerTubeClient {
    private const val TAG = "InnerTube"
    private const val CLIENT_VERSION = "2.20260101.00.00"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val LIST_ID_REGEX = Regex("[?&]list=([a-zA-Z0-9_-]+)")
    private val TRAILING_SLASHES = Regex("/+$")

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()

    private data class ChannelCandidate(
        val title: String,
        val url: String,
        val avatarUrl: String,
        val browseId: String
    )

    private fun buildContext(): JSONObject = JSONObject().put(
        "client",
        JSONObject()
            .put("clientName", "WEB")
            .put("clientVersion", CLIENT_VERSION)
            .put("hl", "es-419")
            .put("gl", "AR")
    )

    private fun postJson(endpoint: String, body: JSONObject): JSONObject? {
        return try {
            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
                .header("User-Agent", USER_AGENT)
                .header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
                .header("X-YouTube-Client-Name", "1")
                .header("X-YouTube-Client-Version", CLIENT_VERSION)
                .header("Accept-Language", "es-419,es;q=0.9,en;q=0.8")
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "$endpoint HTTP ${resp.code}")
                    return null
                }
                val txt = resp.body?.string().orEmpty()
                if (txt.isBlank()) null else JSONObject(txt)
            }
        } catch (e: Exception) {
            Log.w(TAG, "$endpoint error: ${e.message}")
            null
        }
    }

    suspend fun searchVideos(query: String, limit: Int = 12): List<YtEntry> =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.isEmpty() || limit <= 0) return@withContext emptyList()
            val body = JSONObject()
                .put("context", buildContext())
                .put("query", clean)
            val root = postJson("search", body) ?: return@withContext emptyList()
            val out = mutableListOf<YtEntry>()
            val seen = HashSet<String>()
            extractVideosRecursive(root, out, seen, limit, 0)
            out.map { mapOf("id" to it["id"].orEmpty(), "title" to it["title"].orEmpty(), "thumbnail" to it["thumbnail"].orEmpty()) }
        }

    suspend fun searchChannels(query: String, maxResults: Int = 3): List<YtEntry> =
        withContext(Dispatchers.IO) {
            findChannelCandidates(query, maxResults).map {
                mapOf(
                    "title" to it.title,
                    "url" to it.url,
                    "thumbnail" to it.avatarUrl
                )
            }
        }

    private fun findChannelCandidates(query: String, maxResults: Int): List<ChannelCandidate> {
        val clean = query.trim()
        if (clean.isEmpty() || maxResults <= 0) return emptyList()
        val body = JSONObject()
            .put("context", buildContext())
            .put("query", clean)
            .put("params", "EgIQAg==")
        val root = postJson("search", body) ?: return emptyList()
        val out = mutableListOf<ChannelCandidate>()
        val seen = HashSet<String>()
        extractChannelsRecursive(root, out, seen, maxResults, 0)
        return out
    }

    private fun findFallbackChannelId(query: String): Pair<String, String>? {
        val body = JSONObject()
            .put("context", buildContext())
            .put("query", query.trim())
        val root = postJson("search", body) ?: return null
        return findFirstVideoOwnerChannel(root, 0)
    }

    suspend fun fetchPlaylist(playlistUrl: String, limit: Int = 0): Pair<String, List<YtEntry>> =
        withContext(Dispatchers.IO) {
            val listId = LIST_ID_REGEX.find(playlistUrl)?.groupValues?.getOrNull(1).orEmpty()
            if (listId.isBlank()) return@withContext Pair("Playlist Descargada", emptyList())
            val browseId = if (listId.startsWith("VL")) listId else "VL$listId"
            val body = JSONObject()
                .put("context", buildContext())
                .put("browseId", browseId)
            val root = postJson("browse", body) ?: return@withContext Pair("Playlist Descargada", emptyList())

            val title = root.optJSONObject("metadata")
                ?.optJSONObject("playlistMetadataRenderer")
                ?.optString("title", "")
                .orEmpty()
                .ifBlank {
                    extractText(
                        root.optJSONObject("header")
                            ?.optJSONObject("playlistHeaderRenderer")
                            ?.opt("title")
                    )
                }
                .ifBlank {
                    root.optJSONObject("header")
                        ?.optJSONObject("pageHeaderRenderer")
                        ?.optString("pageTitle", "")
                        .orEmpty()
                }
                .ifBlank { "Playlist Descargada" }

            val cap = if (limit > 0) limit else 200
            val out = mutableListOf<YtEntry>()
            val seen = HashSet<String>()
            extractVideosRecursive(root, out, seen, cap, 0)
            Pair(title, out)
        }

    suspend fun resolveArtistChannel(artistName: String): YouTubeArtistChannel? =
        withContext(Dispatchers.IO) {
            val cleanArtist = artistName.trim()
            if (cleanArtist.isEmpty()) return@withContext null

            val candidate = findChannelCandidates(cleanArtist, 3).firstOrNull()
            var browseId = candidate?.browseId.orEmpty()
            var channelTitle = candidate?.title.orEmpty().ifBlank { cleanArtist }
            var channelUrl = candidate?.url.orEmpty()
            var avatarUrl = candidate?.avatarUrl.orEmpty()

            if (browseId.isBlank()) {
                val fb = findFallbackChannelId(cleanArtist) ?: return@withContext null
                browseId = fb.first
                if (channelTitle == cleanArtist && fb.second.isNotBlank()) {
                    channelTitle = fb.second
                }
            }

            val root = postJson(
                "browse",
                JSONObject().put("context", buildContext()).put("browseId", browseId)
            ) ?: return@withContext null

            val meta = root.optJSONObject("metadata")?.optJSONObject("channelMetadataRenderer")
            val metaTitle = meta?.optString("title", "").orEmpty()
            if (metaTitle.isNotBlank()) channelTitle = metaTitle

            val vanity = meta?.optString("vanityChannelUrl", "").orEmpty().replace(TRAILING_SLASHES, "")
            if (vanity.isNotBlank()) {
                channelUrl = vanity
            } else if (channelUrl.isBlank()) {
                channelUrl = "https://www.youtube.com/channel/$browseId"
            }

            val metaAvatar = pickBestThumb(meta?.optJSONObject("avatar")?.optJSONArray("thumbnails"))
            val pageAvatar = pickBestThumb(
                root.optJSONObject("header")
                    ?.optJSONObject("pageHeaderRenderer")
                    ?.optJSONObject("content")
                    ?.optJSONObject("pageHeaderViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONObject("decoratedAvatarViewModel")
                    ?.optJSONObject("avatar")
                    ?.optJSONObject("avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
            )
            val c4Avatar = pickBestThumb(
                root.optJSONObject("header")
                    ?.optJSONObject("c4TabbedHeaderRenderer")
                    ?.optJSONObject("avatar")
                    ?.optJSONArray("thumbnails")
            )
            avatarUrl = metaAvatar.ifBlank { pageAvatar }.ifBlank { c4Avatar }.ifBlank { avatarUrl }

            val tabInfo = extractChannelTabs(root)

            suspend fun fetchTabJson(key: String): JSONObject? {
                val info = tabInfo[key] ?: return null
                if (info.second != null) return info.second
                if (info.first.isBlank()) return null
                return postJson(
                    "browse",
                    JSONObject()
                        .put("context", buildContext())
                        .put("browseId", browseId)
                        .put("params", info.first)
                )
            }

            val (videosRoot, releasesRoot, playlistsRoot) = coroutineScope {
                val vDef = async(Dispatchers.IO) { fetchTabJson("videos") }
                val rDef = async(Dispatchers.IO) { fetchTabJson("releases") }
                val pDef = async(Dispatchers.IO) { fetchTabJson("playlists") }
                Triple(vDef.await(), rDef.await(), pDef.await())
            }

            val seenVids = HashSet<String>()
            val uploads = mutableListOf<YtEntry>()
            if (videosRoot != null) {
                extractVideosRecursive(videosRoot, uploads, seenVids, 50, 0)
            }
            if (uploads.isEmpty() && tabInfo.containsKey("streams")) {
                val streamsRoot = fetchTabJson("streams")
                if (streamsRoot != null) {
                    extractVideosRecursive(streamsRoot, uploads, seenVids, 50, 0)
                }
            }
            if (uploads.isEmpty()) {
                extractVideosRecursive(root, uploads, seenVids, 30, 0)
            }

            val seenPls = HashSet<String>()
            val playlists = mutableListOf<YtEntry>()
            if (releasesRoot != null) {
                extractPlaylistsRecursive(releasesRoot, playlists, seenPls, 25, 0)
            }
            if (playlistsRoot != null) {
                extractPlaylistsRecursive(playlistsRoot, playlists, seenPls, 25, 0)
            }

            if (uploads.isEmpty() && playlists.isEmpty()) return@withContext null

            YouTubeArtistChannel(
                artistQuery = cleanArtist,
                channelTitle = channelTitle,
                channelUrl = channelUrl.replace(TRAILING_SLASHES, ""),
                avatarUrl = avatarUrl,
                uploads = uploads,
                playlists = playlists
            )
        }

    private fun extractChannelTabs(root: JSONObject): Map<String, Pair<String, JSONObject?>> {
        val result = mutableMapOf<String, Pair<String, JSONObject?>>()
        val tabs = root.optJSONObject("contents")
            ?.optJSONObject("twoColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs") ?: return result
        for (i in 0 until tabs.length()) {
            val tab = tabs.optJSONObject(i)?.optJSONObject("tabRenderer") ?: continue
            val endpoint = tab.optJSONObject("endpoint")
            val url = endpoint?.optJSONObject("commandMetadata")
                ?.optJSONObject("webCommandMetadata")
                ?.optString("url", "")
                .orEmpty()
                .lowercase()
            val params = endpoint?.optJSONObject("browseEndpoint")?.optString("params", "").orEmpty()
            val selectedContent = if (tab.optBoolean("selected", false) && tab.has("content")) {
                JSONObject().put("content", tab.opt("content"))
            } else null

            when {
                url.endsWith("/videos") -> result["videos"] = Pair(params, selectedContent)
                url.endsWith("/streams") -> result["streams"] = Pair(params, selectedContent)
                url.endsWith("/releases") -> result["releases"] = Pair(params, selectedContent)
                url.endsWith("/playlists") -> result["playlists"] = Pair(params, selectedContent)
            }
        }
        return result
    }

    private fun extractVideosRecursive(
        node: Any?,
        out: MutableList<YtEntry>,
        seen: MutableSet<String>,
        limit: Int,
        depth: Int
    ) {
        if (node == null || depth > 22 || out.size >= limit) return
        when (node) {
            is JSONObject -> {
                for (key in arrayOf("videoRenderer", "gridVideoRenderer", "compactVideoRenderer", "playlistVideoRenderer")) {
                    val v = node.optJSONObject(key)
                    if (v != null) {
                        val id = v.optString("videoId", "")
                        if (id.length == 11 && seen.add(id)) {
                            val title = extractText(v.opt("title")).ifBlank { "Sin titulo" }
                            val thumb = extractThumbFromObj(v).ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }
                            out.add(
                                mapOf(
                                    "id" to id,
                                    "title" to title,
                                    "thumbnail" to thumb,
                                    "url" to "https://www.youtube.com/watch?v=$id"
                                )
                            )
                        }
                        return
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractVideosRecursive(node.opt(keys.next()), out, seen, limit, depth + 1)
                    if (out.size >= limit) return
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractVideosRecursive(node.opt(i), out, seen, limit, depth + 1)
                    if (out.size >= limit) return
                }
            }
        }
    }

    private fun extractChannelsRecursive(
        node: Any?,
        out: MutableList<ChannelCandidate>,
        seen: MutableSet<String>,
        limit: Int,
        depth: Int
    ) {
        if (node == null || depth > 20 || out.size >= limit) return
        when (node) {
            is JSONObject -> {
                val c = node.optJSONObject("channelRenderer")
                if (c != null) {
                    val browseId = c.optString("channelId", "")
                    val title = extractText(c.opt("title"))
                    val canonical = c.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("canonicalBaseUrl", "")
                        .orEmpty()
                    val url = when {
                        canonical.startsWith("http") -> canonical
                        canonical.isNotBlank() -> "https://www.youtube.com$canonical"
                        browseId.isNotBlank() -> "https://www.youtube.com/channel/$browseId"
                        else -> ""
                    }.replace(TRAILING_SLASHES, "")
                    val avatar = extractThumbFromObj(c)
                    val dedupKey = browseId.ifBlank { url.lowercase() }
                    if (browseId.isNotBlank() && seen.add(dedupKey)) {
                        out.add(ChannelCandidate(title, url, avatar, browseId))
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractChannelsRecursive(node.opt(keys.next()), out, seen, limit, depth + 1)
                    if (out.size >= limit) return
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractChannelsRecursive(node.opt(i), out, seen, limit, depth + 1)
                    if (out.size >= limit) return
                }
            }
        }
    }

    private fun extractPlaylistsRecursive(
        node: Any?,
        out: MutableList<YtEntry>,
        seen: MutableSet<String>,
        limit: Int,
        depth: Int
    ) {
        if (node == null || depth > 22 || out.size >= limit) return
        when (node) {
            is JSONObject -> {
                for (key in arrayOf("gridPlaylistRenderer", "playlistRenderer")) {
                    val p = node.optJSONObject(key)
                    if (p != null) {
                        val pid = p.optString("playlistId", "")
                        if (pid.isNotBlank() && seen.add(pid)) {
                            val title = extractText(p.opt("title")).ifBlank { "Playlist" }
                            val thumb = extractPlaylistThumb(p)
                            out.add(
                                mapOf(
                                    "id" to pid,
                                    "title" to title,
                                    "thumbnail" to thumb,
                                    "url" to "https://www.youtube.com/playlist?list=$pid"
                                )
                            )
                        }
                        return
                    }
                }
                val lv = node.optJSONObject("lockupViewModel")
                if (lv != null) {
                    val cmd = lv.optJSONObject("rendererContext")
                        ?.optJSONObject("commandContext")
                        ?.optJSONObject("onTap")
                        ?.optJSONObject("innertubeCommand")
                    val pid = lv.optString("contentId", "").ifBlank {
                        cmd?.optJSONObject("watchEndpoint")?.optString("playlistId", "").orEmpty()
                            .ifBlank {
                                cmd?.optJSONObject("browseEndpoint")?.optString("browseId", "").orEmpty().removePrefix("VL")
                            }
                    }
                    val cType = lv.optString("contentType", "").uppercase()
                    val isPl = cType.contains("PLAYLIST") || cType.contains("ALBUM") ||
                        pid.startsWith("PL") || pid.startsWith("OLAK") || pid.startsWith("RD")
                    if (isPl && pid.isNotBlank() && seen.add(pid)) {
                        val title = lv.optJSONObject("metadata")
                            ?.optJSONObject("lockupMetadataViewModel")
                            ?.optJSONObject("title")
                            ?.optString("content", "")
                            .orEmpty()
                            .ifBlank { "Playlist" }
                        val thumb = extractLockupThumb(lv)
                        out.add(
                            mapOf(
                                "id" to pid,
                                "title" to title,
                                "thumbnail" to thumb,
                                "url" to "https://www.youtube.com/playlist?list=$pid"
                            )
                        )
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractPlaylistsRecursive(node.opt(keys.next()), out, seen, limit, depth + 1)
                    if (out.size >= limit) return
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractPlaylistsRecursive(node.opt(i), out, seen, limit, depth + 1)
                    if (out.size >= limit) return
                }
            }
        }
    }

    private fun findFirstVideoOwnerChannel(node: Any?, depth: Int): Pair<String, String>? {
        if (node == null || depth > 20) return null
        when (node) {
            is JSONObject -> {
                val v = node.optJSONObject("videoRenderer")
                if (v != null) {
                    val runs = v.optJSONObject("ownerText")?.optJSONArray("runs")
                        ?: v.optJSONObject("longBylineText")?.optJSONArray("runs")
                    val first = runs?.optJSONObject(0)
                    val browseId = first?.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("browseId", "")
                        .orEmpty()
                    if (browseId.startsWith("UC")) {
                        return Pair(browseId, first?.optString("text", "").orEmpty())
                    }
                    return null
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findFirstVideoOwnerChannel(node.opt(keys.next()), depth + 1)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findFirstVideoOwnerChannel(node.opt(i), depth + 1)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun extractText(node: Any?): String = when (node) {
        is JSONObject -> {
            val simple = node.optString("simpleText", "")
            if (simple.isNotBlank()) simple
            else {
                val content = node.optString("content", "")
                if (content.isNotBlank()) content
                else {
                    val runs = node.optJSONArray("runs")
                    if (runs != null) {
                        buildString {
                            for (i in 0 until runs.length()) {
                                append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
                            }
                        }
                    } else ""
                }
            }
        }
        is String -> node
        else -> ""
    }

    private fun normalizeUrl(raw: String): String {
        val s = raw.trim()
        return if (s.startsWith("//")) "https:$s" else s
    }

    private fun pickBestThumb(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        var fallback = ""
        for (i in arr.length() - 1 downTo 0) {
            val u = normalizeUrl(arr.optJSONObject(i)?.optString("url", "").orEmpty())
            if (u.isNotBlank()) {
                if (!u.contains(".webp")) return u
                if (fallback.isBlank()) fallback = u
            }
        }
        return fallback
    }

    private fun extractThumbFromObj(obj: JSONObject): String {
        val tObj = obj.optJSONObject("thumbnail")
        if (tObj != null) {
            val hit = pickBestThumb(tObj.optJSONArray("thumbnails"))
            if (hit.isNotBlank()) return hit
        }
        val arr = obj.optJSONArray("thumbnails")
        if (arr != null) {
            val hit = pickBestThumb(arr)
            if (hit.isNotBlank()) return hit
        }
        return ""
    }

    private fun extractPlaylistThumb(p: JSONObject): String {
        val direct = extractThumbFromObj(p)
        if (direct.isNotBlank()) return direct
        val outer = p.optJSONArray("thumbnails")
        if (outer != null && outer.length() > 0) {
            val firstObj = outer.optJSONObject(0)
            if (firstObj != null) {
                val nested = pickBestThumb(firstObj.optJSONArray("thumbnails"))
                if (nested.isNotBlank()) return nested
            }
        }
        return ""
    }

    private fun extractLockupThumb(lv: JSONObject): String {
        val ci = lv.optJSONObject("contentImage") ?: return ""
        val colSources = ci.optJSONObject("collectionThumbnailViewModel")
            ?.optJSONObject("primaryThumbnail")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
        val hit = pickBestThumb(colSources)
        if (hit.isNotBlank()) return hit
        val singleSources = ci.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
        return pickBestThumb(singleSources)
    }
}
