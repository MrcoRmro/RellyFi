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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class ChannelTabKey(val wireKey: String, val displayLabel: String) {
    HOME("home", "Inicio"),
    VIDEOS("videos", "Videos"),
    RELEASES("releases", "Lanzamientos"),
    PLAYLISTS("playlists", "Playlists"),
    STREAMS("streams", "En vivo")
}

data class ChannelTabMeta(
    val key: ChannelTabKey,
    val title: String,
    val params: String,
    val selectedByDefault: Boolean
)

data class ChannelHeaderInfo(
    val channelId: String,
    val title: String,
    val handle: String,
    val subscriberCountText: String,
    val videoCountText: String,
    val avatarUrl: String,
    val bannerUrl: String,
    val channelUrl: String,
    val isVerifiedArtist: Boolean = false
)

data class ChannelSortChip(
    val key: String,
    val label: String,
    val continuationToken: String,
    val selected: Boolean
)

data class ChannelVideoItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val durationText: String,
    val thumbnailUrl: String,
    val url: String
)

data class ChannelCollectionItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val badgeText: String,
    val thumbnailUrl: String,
    val playlistUrl: String,
    val isRelease: Boolean
)

data class ChannelHomeCard(
    val isCollection: Boolean,
    val video: ChannelVideoItem? = null,
    val collection: ChannelCollectionItem? = null
)

data class ChannelHomeShelf(
    val title: String,
    val playlistId: String?,
    val items: List<ChannelHomeCard>
)

data class ChannelTabPayload(
    val tabKey: ChannelTabKey,
    val sortKey: String,
    val sortChips: List<ChannelSortChip> = emptyList(),
    val featuredVideo: ChannelVideoItem? = null,
    val homeShelves: List<ChannelHomeShelf> = emptyList(),
    val videos: List<ChannelVideoItem> = emptyList(),
    val collections: List<ChannelCollectionItem> = emptyList(),
    val continuationToken: String? = null,
    val fetchedAtMs: Long = System.currentTimeMillis()
)

data class ChannelInitialData(
    val header: ChannelHeaderInfo,
    val tabs: List<ChannelTabMeta>,
    val initialTabKey: ChannelTabKey,
    val initialPayload: ChannelTabPayload
)

data class ChannelCollectionDetail(
    val id: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String,
    val playlistUrl: String,
    val tracks: List<ChannelVideoItem>,
    val continuationToken: String? = null,
    val fetchedAtMs: Long = System.currentTimeMillis()
)

object YouTubeInnerTubeClient {
    private const val TAG = "InnerTube"
    private const val CLIENT_VERSION = "2.20260101.00.00"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"
    private const val CHANNEL_CACHE_TTL_MS = 10L * 60L * 1000L

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val LIST_ID_REGEX = Regex("[?&]list=([a-zA-Z0-9_-]+)")
    private val CHANNEL_ID_REGEX = Regex("/channel/(UC[a-zA-Z0-9_-]{20,})")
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

    private data class TabCacheKey(
        val channelId: String,
        val tabKey: String,
        val sortKey: String
    )

    private data class CachedChannelShell(
        val header: ChannelHeaderInfo,
        val tabs: List<ChannelTabMeta>,
        val defaultTabKey: ChannelTabKey,
        val fetchedAtMs: Long
    )

    private val channelAliasCache = ConcurrentHashMap<String, Pair<String, Long>>()
    private val channelShellCache = ConcurrentHashMap<String, CachedChannelShell>()
    private val channelTabCache = ConcurrentHashMap<TabCacheKey, ChannelTabPayload>()
    private val collectionDetailCache = ConcurrentHashMap<String, ChannelCollectionDetail>()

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
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "$endpoint HTTP ${resp.code}")
                    return null
                }
                val text = resp.body?.string().orEmpty()
                if (text.isBlank()) null else JSONObject(text)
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
            val out = mutableListOf<ChannelVideoItem>()
            val seen = HashSet<String>()
            extractVideosRecursive(root, out, seen, limit, 0)
            out.map { mapOf("id" to it.id, "title" to it.title, "thumbnail" to it.thumbnailUrl) }
        }

    suspend fun searchChannels(query: String, maxResults: Int = 3): List<YtEntry> =
        withContext(Dispatchers.IO) {
            findChannelCandidates(query, maxResults).map {
                mapOf(
                    "title" to it.title,
                    "url" to it.url,
                    "thumbnail" to it.avatarUrl,
                    "browseId" to it.browseId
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

    private fun resolveBrowseIdByUrl(rawUrl: String): String? {
        val url = rawUrl.trim()
        if (url.isBlank()) return null
        CHANNEL_ID_REGEX.find(url)?.groupValues?.getOrNull(1)?.let { return it }
        val normalized = if (url.startsWith("http")) url else "https://www.youtube.com/${url.trimStart('/')}"
        val root = postJson(
            "navigation/resolve_url",
            JSONObject().put("context", buildContext()).put("url", normalized)
        ) ?: return null
        val bid = root.optJSONObject("endpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optString("browseId", "")
            .orEmpty()
        return if (bid.startsWith("UC")) bid else null
    }

    suspend fun resolveChannelAvatarQuick(artistName: String, channelUrlHint: String = ""): String? =
        withContext(Dispatchers.IO) {
            val aliasKey = (channelUrlHint.ifBlank { artistName }).trim().lowercase()
            val cachedId = channelAliasCache[aliasKey]?.takeIf { !isExpired(it.second) }?.first
            if (!cachedId.isNullOrBlank()) {
                channelShellCache[cachedId]?.takeIf { !isExpired(it.fetchedAtMs) }?.header?.avatarUrl
                    ?.takeIf { it.isNotBlank() }?.let { return@withContext it }
            }
            val hit = findChannelCandidates(artistName.trim(), 1).firstOrNull()?.avatarUrl.orEmpty()
            hit.ifBlank { null }
        }

    fun getCachedTab(channelId: String, tabKey: ChannelTabKey, sortKey: String = "default"): ChannelTabPayload? {
        val entry = channelTabCache[TabCacheKey(channelId, tabKey.wireKey, sortKey)] ?: return null
        return if (isExpired(entry.fetchedAtMs)) {
            channelTabCache.remove(TabCacheKey(channelId, tabKey.wireKey, sortKey))
            null
        } else {
            entry
        }
    }

    private fun putCachedTab(channelId: String, payload: ChannelTabPayload) {
        channelTabCache[TabCacheKey(channelId, payload.tabKey.wireKey, payload.sortKey)] = payload
    }

    suspend fun openChannelInitial(
        channelQuery: String,
        channelUrlHint: String = "",
        avatarHint: String = "",
        forceRefresh: Boolean = false
    ): ChannelInitialData? = withContext(Dispatchers.IO) {
        val cleanQuery = channelQuery.trim()
        if (cleanQuery.isEmpty() && channelUrlHint.isBlank()) return@withContext null

        val aliasKey = "${cleanQuery.lowercase()}|${channelUrlHint.trim().lowercase()}"
        var candidate: ChannelCandidate? = null
        var browseId: String? = null

        if (!forceRefresh) {
            channelAliasCache[aliasKey]?.takeIf { !isExpired(it.second) }?.let { browseId = it.first }
        }

        if (browseId.isNullOrBlank() && channelUrlHint.isNotBlank()) {
            browseId = resolveBrowseIdByUrl(channelUrlHint)
        }
        if (browseId.isNullOrBlank()) {
            val handleHint = channelUrlHint.substringAfter("youtube.com/", "").substringBefore("/")
            if (handleHint.startsWith("@")) {
                candidate = findChannelCandidates(handleHint, 2).firstOrNull()
                browseId = candidate?.browseId
            }
        }
        if (browseId.isNullOrBlank() && cleanQuery.isNotBlank()) {
            candidate = findChannelCandidates(cleanQuery, 3).firstOrNull()
            browseId = candidate?.browseId
        }
        if (browseId.isNullOrBlank() && cleanQuery.isNotBlank()) {
            val fb = findFallbackChannelId(cleanQuery)
            if (fb != null) {
                browseId = fb.first
                candidate = ChannelCandidate(fb.second, "", avatarHint, fb.first)
            }
        }

        val resolvedId = browseId?.takeIf { it.isNotBlank() } ?: return@withContext null
        channelAliasCache[aliasKey] = Pair(resolvedId, System.currentTimeMillis())

        if (!forceRefresh) {
            val shell = channelShellCache[resolvedId]?.takeIf { !isExpired(it.fetchedAtMs) }
            if (shell != null) {
                val cachedPayload = getCachedTab(resolvedId, shell.defaultTabKey, defaultSortKey(shell.defaultTabKey))
                if (cachedPayload != null) {
                    return@withContext ChannelInitialData(shell.header, shell.tabs, shell.defaultTabKey, cachedPayload)
                }
            }
        }

        val root = postJson(
            "browse",
            JSONObject().put("context", buildContext()).put("browseId", resolvedId)
        ) ?: return@withContext null

        val header = extractChannelHeader(
            root = root,
            browseId = resolvedId,
            fallbackTitle = candidate?.title.orEmpty().ifBlank { cleanQuery },
            fallbackUrl = candidate?.url.orEmpty().ifBlank { channelUrlHint },
            fallbackAvatar = avatarHint.ifBlank { candidate?.avatarUrl.orEmpty() }
        )

        val tabs = extractChannelTabsMeta(root)
        val homeSelectedNode = findSelectedTabContent(root, "/featured") ?: findAnySelectedTabContent(root)
        var initialKey = when {
            tabs.any { it.key == ChannelTabKey.HOME } && homeSelectedNode != null -> ChannelTabKey.HOME
            tabs.any { it.key == ChannelTabKey.VIDEOS } -> ChannelTabKey.VIDEOS
            tabs.isNotEmpty() -> tabs.first().key
            else -> ChannelTabKey.VIDEOS
        }

        var initialPayload = when (initialKey) {
            ChannelTabKey.HOME -> parseHomePayload(homeSelectedNode)
            else -> {
                val tabMeta = tabs.firstOrNull { it.key == initialKey }
                if (tabMeta?.params?.isNotBlank() == true) {
                    loadChannelTab(resolvedId, tabMeta.key, tabMeta.params, forceRefresh = true)
                } else {
                    ChannelTabPayload(initialKey, defaultSortKey(initialKey))
                }
            }
        } ?: ChannelTabPayload(initialKey, defaultSortKey(initialKey))

        // Si Inicio no trajo contenido usable pero el canal tiene Videos, mostramos Videos directo
        if (initialKey == ChannelTabKey.HOME &&
            initialPayload.featuredVideo == null &&
            initialPayload.homeShelves.isEmpty()
        ) {
            val videosMeta = tabs.firstOrNull { it.key == ChannelTabKey.VIDEOS }
                ?: tabs.firstOrNull { it.key != ChannelTabKey.HOME }
            if (videosMeta != null) {
                val alt = loadChannelTab(resolvedId, videosMeta.key, videosMeta.params, forceRefresh = true)
                if (alt != null) {
                    initialKey = videosMeta.key
                    initialPayload = alt
                }
            }
        }

        putCachedTab(resolvedId, initialPayload)
        channelShellCache[resolvedId] = CachedChannelShell(
            header = header,
            tabs = tabs,
            defaultTabKey = initialKey,
            fetchedAtMs = System.currentTimeMillis()
        )

        ChannelInitialData(header, tabs, initialKey, initialPayload)
    }

    suspend fun loadChannelTab(
        channelId: String,
        tabKey: ChannelTabKey,
        params: String,
        forceRefresh: Boolean = false
    ): ChannelTabPayload? = withContext(Dispatchers.IO) {
        val sortKey = defaultSortKey(tabKey)
        if (!forceRefresh) {
            getCachedTab(channelId, tabKey, sortKey)?.let { return@withContext it }
        }
        val body = JSONObject()
            .put("context", buildContext())
            .put("browseId", channelId)
        if (params.isNotBlank()) body.put("params", params)

        val root = postJson("browse", body) ?: return@withContext null
        val contentNode = findSelectedTabContent(root, null) ?: root

        val payload = when (tabKey) {
            ChannelTabKey.HOME -> parseHomePayload(contentNode)
            ChannelTabKey.VIDEOS, ChannelTabKey.STREAMS -> parseVideosPayload(tabKey, sortKey, contentNode)
            ChannelTabKey.RELEASES -> parseReleasesPayload(contentNode)
            ChannelTabKey.PLAYLISTS -> parsePlaylistsPayload(contentNode)
        }
        putCachedTab(channelId, payload)
        payload
    }

    suspend fun loadVideosSortChip(
        channelId: String,
        tabKey: ChannelTabKey,
        chip: ChannelSortChip,
        forceRefresh: Boolean = false
    ): ChannelTabPayload? = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            getCachedTab(channelId, tabKey, chip.key)?.let { return@withContext it }
        }
        if (chip.continuationToken.isBlank()) return@withContext null
        val root = postJson(
            "browse",
            JSONObject()
                .put("context", buildContext())
                .put("continuation", chip.continuationToken)
        ) ?: return@withContext null

        val headerChips = extractChipsFromActions(root).ifEmpty { listOf(chip.copy(selected = true)) }
        val normalizedChips = if (headerChips.any { it.selected }) {
            headerChips
        } else {
            headerChips.map { it.copy(selected = it.key == chip.key) }
        }
        val bodyItems = extractContinuationBodyItems(root)
        val parsed = parseVideoItemsArray(bodyItems)

        val payload = ChannelTabPayload(
            tabKey = tabKey,
            sortKey = chip.key,
            sortChips = normalizedChips,
            videos = parsed.first,
            continuationToken = parsed.second
        )
        putCachedTab(channelId, payload)
        payload
    }

    suspend fun loadNextTabPage(
        channelId: String,
        current: ChannelTabPayload
    ): ChannelTabPayload? = withContext(Dispatchers.IO) {
        val token = current.continuationToken?.takeIf { it.isNotBlank() } ?: return@withContext null
        val root = postJson(
            "browse",
            JSONObject()
                .put("context", buildContext())
                .put("continuation", token)
        ) ?: return@withContext null

        val bodyItems = extractContinuationBodyItems(root) ?: return@withContext null
        val updated = when (current.tabKey) {
            ChannelTabKey.VIDEOS, ChannelTabKey.STREAMS -> {
                val existingIds = current.videos.mapTo(HashSet()) { it.id }
                val (nextItems, nextToken) = parseVideoItemsArray(bodyItems, existingIds)
                current.copy(
                    videos = current.videos + nextItems,
                    continuationToken = nextToken,
                    fetchedAtMs = System.currentTimeMillis()
                )
            }
            ChannelTabKey.RELEASES -> {
                val existingIds = current.collections.mapTo(HashSet()) { it.id }
                val (nextItems, nextToken) = parseCollectionItemsArray(bodyItems, isRelease = true, existingIds = existingIds)
                current.copy(
                    collections = current.collections + nextItems,
                    continuationToken = nextToken,
                    fetchedAtMs = System.currentTimeMillis()
                )
            }
            ChannelTabKey.PLAYLISTS -> {
                val existingIds = current.collections.mapTo(HashSet()) { it.id }
                val (nextItems, nextToken) = parseCollectionItemsArray(bodyItems, isRelease = false, existingIds = existingIds)
                current.copy(
                    collections = current.collections + nextItems,
                    continuationToken = nextToken,
                    fetchedAtMs = System.currentTimeMillis()
                )
            }
            else -> return@withContext null
        }
        putCachedTab(channelId, updated)
        updated
    }

    suspend fun fetchChannelCollectionDetail(
        playlistIdOrUrl: String,
        titleHint: String = "",
        coverHint: String = ""
    ): ChannelCollectionDetail? = withContext(Dispatchers.IO) {
        val rawId = extractPlaylistId(playlistIdOrUrl)
        if (rawId.isBlank()) return@withContext null
        val cleanId = rawId.removePrefix("VL")

        collectionDetailCache[cleanId]?.takeIf { !isExpired(it.fetchedAtMs) }?.let { return@withContext it }

        val browseId = "VL$cleanId"
        val root = postJson(
            "browse",
            JSONObject().put("context", buildContext()).put("browseId", browseId)
        ) ?: return@withContext null

        val headerObj = root.optJSONObject("header")?.optJSONObject("playlistHeaderRenderer")
        val title = root.optJSONObject("metadata")
            ?.optJSONObject("playlistMetadataRenderer")
            ?.optString("title", "")
            .orEmpty()
            .ifBlank { extractText(headerObj?.opt("title")) }
            .ifBlank {
                root.optJSONObject("header")
                    ?.optJSONObject("pageHeaderRenderer")
                    ?.optString("pageTitle", "")
                    .orEmpty()
            }
            .ifBlank { titleHint.ifBlank { "Playlist" } }

        val numVideos = extractText(headerObj?.opt("numVideosText"))
        val viewCount = extractText(headerObj?.opt("viewCountText"))
        val subtitle = listOf(numVideos, viewCount).filter { it.isNotBlank() }.joinToString(" · ")

        val heroCover = pickThumbForWidth(
            headerObj?.optJSONObject("playlistHeaderBanner")
                ?.optJSONObject("heroPlaylistThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails"),
            640
        )

        val tracks = mutableListOf<ChannelVideoItem>()
        val seen = HashSet<String>()
        val contHolder = arrayOf<String?>(null)
        extractCollectionTracksFromBrowse(root, tracks, seen, contHolder, 200)

        val finalCover = heroCover
            .ifBlank { coverHint }
            .ifBlank { tracks.firstOrNull()?.thumbnailUrl.orEmpty() }

        val detail = ChannelCollectionDetail(
            id = cleanId,
            title = title,
            subtitle = subtitle.ifBlank { "${tracks.size} canciones" },
            coverUrl = finalCover,
            playlistUrl = "https://www.youtube.com/playlist?list=$cleanId",
            tracks = tracks,
            continuationToken = contHolder[0]
        )
        collectionDetailCache[cleanId] = detail
        detail
    }

    suspend fun loadNextCollectionTracksPage(current: ChannelCollectionDetail): ChannelCollectionDetail? =
        withContext(Dispatchers.IO) {
            val token = current.continuationToken?.takeIf { it.isNotBlank() } ?: return@withContext null
            val root = postJson(
                "browse",
                JSONObject().put("context", buildContext()).put("continuation", token)
            ) ?: return@withContext null
            val bodyItems = extractContinuationBodyItems(root) ?: return@withContext null
            val seen = current.tracks.mapTo(HashSet()) { it.id }
            val extra = mutableListOf<ChannelVideoItem>()
            val contHolder = arrayOf<String?>(null)
            extractCollectionTracksArray(bodyItems, extra, seen, contHolder, 200)
            val updated = current.copy(
                tracks = current.tracks + extra,
                continuationToken = contHolder[0],
                fetchedAtMs = System.currentTimeMillis()
            )
            collectionDetailCache[current.id] = updated
            updated
        }

    suspend fun fetchPlaylist(playlistUrl: String, limit: Int = 0): Pair<String, List<YtEntry>> =
        withContext(Dispatchers.IO) {
            val listId = extractPlaylistId(playlistUrl).removePrefix("VL")
            if (listId.isBlank()) return@withContext Pair("Playlist Descargada", emptyList())
            val detail = fetchChannelCollectionDetail(listId)
                ?: return@withContext Pair("Playlist Descargada", emptyList())
            val cap = if (limit > 0) limit else 200
            val tracks = detail.tracks.toMutableList()
            var nextTok = detail.continuationToken
            var pages = 0
            while (!nextTok.isNullOrBlank() && tracks.size < cap && pages < 4) {
                pages++
                val contRoot = postJson(
                    "browse",
                    JSONObject().put("context", buildContext()).put("continuation", nextTok)
                ) ?: break
                val bodyItems = extractContinuationBodyItems(contRoot) ?: break
                val seen = tracks.mapTo(HashSet()) { it.id }
                val nextHolder = arrayOf<String?>(null)
                extractCollectionTracksArray(bodyItems, tracks, seen, nextHolder, cap)
                nextTok = nextHolder[0]
            }
            val entries = tracks.take(cap).map {
                mapOf(
                    "id" to it.id,
                    "title" to it.title,
                    "thumbnail" to it.thumbnailUrl,
                    "url" to it.url
                )
            }
            Pair(detail.title, entries)
        }

    suspend fun resolveArtistChannel(artistName: String): YouTubeArtistChannel? =
        withContext(Dispatchers.IO) {
            val cleanArtist = artistName.trim()
            if (cleanArtist.isEmpty()) return@withContext null
            val init = openChannelInitial(cleanArtist) ?: return@withContext null

            val videosTab = init.tabs.firstOrNull { it.key == ChannelTabKey.VIDEOS }
                ?: init.tabs.firstOrNull { it.key == ChannelTabKey.STREAMS }
            val releasesTab = init.tabs.firstOrNull { it.key == ChannelTabKey.RELEASES }
            val playlistsTab = init.tabs.firstOrNull { it.key == ChannelTabKey.PLAYLISTS }

            val (videosPayload, releasesPayload, playlistsPayload) = coroutineScope {
                val vDef = async(Dispatchers.IO) {
                    videosTab?.let { loadChannelTab(init.header.channelId, it.key, it.params) }
                }
                val rDef = async(Dispatchers.IO) {
                    releasesTab?.let { loadChannelTab(init.header.channelId, it.key, it.params) }
                }
                val pDef = async(Dispatchers.IO) {
                    playlistsTab?.let { loadChannelTab(init.header.channelId, it.key, it.params) }
                }
                Triple(vDef.await(), rDef.await(), pDef.await())
            }

            val uploads = videosPayload?.videos.orEmpty().map {
                mapOf("id" to it.id, "title" to it.title, "thumbnail" to it.thumbnailUrl, "url" to it.url)
            }
            val playlists = (releasesPayload?.collections.orEmpty() + playlistsPayload?.collections.orEmpty()).map {
                mapOf("id" to it.id, "title" to it.title, "thumbnail" to it.thumbnailUrl, "url" to it.playlistUrl)
            }
            if (uploads.isEmpty() && playlists.isEmpty()) return@withContext null

            YouTubeArtistChannel(
                artistQuery = cleanArtist,
                channelTitle = init.header.title,
                channelUrl = init.header.channelUrl,
                avatarUrl = init.header.avatarUrl,
                uploads = uploads,
                playlists = playlists
            )
        }

    // ---- Helpers internos ----

    private fun isExpired(ts: Long): Boolean = (System.currentTimeMillis() - ts) > CHANNEL_CACHE_TTL_MS

    private fun defaultSortKey(tabKey: ChannelTabKey): String =
        if (tabKey == ChannelTabKey.VIDEOS || tabKey == ChannelTabKey.STREAMS) "latest" else "default"

    private fun extractPlaylistId(raw: String): String {
        val trimmed = raw.trim()
        LIST_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        if (trimmed.startsWith("PL") || trimmed.startsWith("OLAK") || trimmed.startsWith("UU") ||
            trimmed.startsWith("RD") || trimmed.startsWith("VL")
        ) {
            return trimmed
        }
        return ""
    }

    private fun extractChannelHeader(
        root: JSONObject,
        browseId: String,
        fallbackTitle: String,
        fallbackUrl: String,
        fallbackAvatar: String
    ): ChannelHeaderInfo {
        val headerObj = root.optJSONObject("header")
        val metaObj = root.optJSONObject("metadata")?.optJSONObject("channelMetadataRenderer")
        val pageRenderer = headerObj?.optJSONObject("pageHeaderRenderer")
        val pvm = pageRenderer?.optJSONObject("content")?.optJSONObject("pageHeaderViewModel")
        val c4 = headerObj?.optJSONObject("c4TabbedHeaderRenderer")

        val title = pvm?.optJSONObject("title")?.optJSONObject("dynamicTextViewModel")
            ?.optJSONObject("text")?.optString("content", "").orEmpty()
            .ifBlank { pageRenderer?.optString("pageTitle", "").orEmpty() }
            .ifBlank { c4?.optString("title", "").orEmpty() }
            .ifBlank { metaObj?.optString("title", "").orEmpty() }
            .ifBlank { fallbackTitle }

        var handle = ""
        var subscribers = ""
        var videoCount = ""
        var isArtist = false

        val a11yTitle = pvm?.optJSONObject("title")?.optJSONObject("dynamicTextViewModel")
            ?.optJSONObject("text")?.optJSONObject("rendererContext")
            ?.optJSONObject("accessibilityContext")?.optString("label", "").orEmpty()
        if (a11yTitle.contains("artista", ignoreCase = true) || a11yTitle.contains("artist", ignoreCase = true)) {
            isArtist = true
        }

        val rows = pvm?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
        if (rows != null) {
            for (r in 0 until rows.length()) {
                val parts = rows.optJSONObject(r)?.optJSONArray("metadataParts") ?: continue
                for (p in 0 until parts.length()) {
                    val partText = parts.optJSONObject(p)?.optJSONObject("text")?.optString("content", "").orEmpty().trim()
                    if (partText.isBlank()) continue
                    when {
                        partText.startsWith("@") && handle.isBlank() -> handle = partText
                        (partText.contains("suscriptor", true) || partText.contains("subscriber", true)) && subscribers.isBlank() -> {
                            subscribers = partText
                        }
                        partText.contains("video", true) && videoCount.isBlank() -> videoCount = partText
                    }
                }
            }
        }

        if (handle.isBlank()) handle = extractText(c4?.opt("channelHandleText"))
        if (subscribers.isBlank()) subscribers = extractText(c4?.opt("subscriberCountText"))
        if (videoCount.isBlank()) videoCount = extractText(c4?.opt("videosCountText"))

        val pvmAvatar = pickThumbForWidth(
            pvm?.optJSONObject("image")
                ?.optJSONObject("decoratedAvatarViewModel")
                ?.optJSONObject("avatar")
                ?.optJSONObject("avatarViewModel")
                ?.optJSONObject("image")
                ?.optJSONArray("sources"),
            targetWidth = 240
        )
        val c4Avatar = pickThumbForWidth(c4?.optJSONObject("avatar")?.optJSONArray("thumbnails"), 240)
        val metaAvatar = pickThumbForWidth(metaObj?.optJSONObject("avatar")?.optJSONArray("thumbnails"), 320)
        val avatarUrl = pvmAvatar.ifBlank { c4Avatar }.ifBlank { metaAvatar }.ifBlank { fallbackAvatar }

        val pvmBanner = pickThumbForWidth(
            pvm?.optJSONObject("banner")
                ?.optJSONObject("imageBannerViewModel")
                ?.optJSONObject("image")
                ?.optJSONArray("sources"),
            targetWidth = 1280
        )
        val c4Banner = pickThumbForWidth(c4?.optJSONObject("banner")?.optJSONArray("thumbnails"), 1280)
        val bannerUrl = pvmBanner.ifBlank { c4Banner }

        val metaUrl = metaObj?.optString("channelUrl", "").orEmpty()
        val channelUrl = when {
            fallbackUrl.isNotBlank() -> fallbackUrl
            metaUrl.isNotBlank() -> metaUrl
            handle.isNotBlank() -> "https://www.youtube.com/$handle"
            else -> "https://www.youtube.com/channel/$browseId"
        }.replace(TRAILING_SLASHES, "")

        return ChannelHeaderInfo(
            channelId = browseId,
            title = title,
            handle = handle,
            subscriberCountText = subscribers,
            videoCountText = videoCount,
            avatarUrl = avatarUrl,
            bannerUrl = bannerUrl,
            channelUrl = channelUrl,
            isVerifiedArtist = isArtist
        )
    }

    private fun extractChannelTabsMeta(root: JSONObject): List<ChannelTabMeta> {
        val out = mutableListOf<ChannelTabMeta>()
        val seenKeys = HashSet<ChannelTabKey>()
        val tabs = root.optJSONObject("contents")
            ?.optJSONObject("twoColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs") ?: return out

        var streamsMeta: ChannelTabMeta? = null

        for (i in 0 until tabs.length()) {
            val tab = tabs.optJSONObject(i)?.optJSONObject("tabRenderer") ?: continue
            val endpoint = tab.optJSONObject("endpoint")
            val url = endpoint?.optJSONObject("commandMetadata")
                ?.optJSONObject("webCommandMetadata")
                ?.optString("url", "")
                .orEmpty()
                .lowercase()
            val params = endpoint?.optJSONObject("browseEndpoint")?.optString("params", "").orEmpty()
            val selected = tab.optBoolean("selected", false)
            val key = when {
                url.endsWith("/featured") -> ChannelTabKey.HOME
                url.endsWith("/videos") -> ChannelTabKey.VIDEOS
                url.endsWith("/releases") -> ChannelTabKey.RELEASES
                url.endsWith("/playlists") -> ChannelTabKey.PLAYLISTS
                url.endsWith("/streams") -> {
                    streamsMeta = ChannelTabMeta(ChannelTabKey.STREAMS, "En vivo", params, selected)
                    null
                }
                else -> null
            }
            if (key != null && seenKeys.add(key)) {
                out.add(ChannelTabMeta(key, key.displayLabel, params, selected))
            }
        }
        // Solo agregar En vivo como fallback si el canal no posee pestaña Videos
        if (!seenKeys.contains(ChannelTabKey.VIDEOS) && streamsMeta != null) {
            out.add(1.coerceAtMost(out.size), streamsMeta)
        }
        return out
    }

    private fun findSelectedTabContent(root: JSONObject, requiredUrlSuffix: String?): JSONObject? {
        val tabs = root.optJSONObject("contents")
            ?.optJSONObject("twoColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs") ?: return null
        for (i in 0 until tabs.length()) {
            val tr = tabs.optJSONObject(i)?.optJSONObject("tabRenderer") ?: continue
            val url = tr.optJSONObject("endpoint")?.optJSONObject("commandMetadata")
                ?.optJSONObject("webCommandMetadata")?.optString("url", "").orEmpty().lowercase()
            if (requiredUrlSuffix != null && !url.endsWith(requiredUrlSuffix)) continue
            if (tr.optBoolean("selected", false) || requiredUrlSuffix != null) {
                tr.optJSONObject("content")?.let { return it }
            }
        }
        return null
    }

    private fun findAnySelectedTabContent(root: JSONObject): JSONObject? = findSelectedTabContent(root, null)

    private fun parseHomePayload(contentNode: JSONObject?): ChannelTabPayload {
        if (contentNode == null) return ChannelTabPayload(ChannelTabKey.HOME, "default")
        var featured: ChannelVideoItem? = null
        val shelves = mutableListOf<ChannelHomeShelf>()

        val sections = contentNode.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
            ?: return ChannelTabPayload(ChannelTabKey.HOME, "default")

        for (i in 0 until sections.length()) {
            val sec = sections.optJSONObject(i)?.optJSONObject("itemSectionRenderer")?.optJSONArray("contents") ?: continue
            for (j in 0 until sec.length()) {
                val obj = sec.optJSONObject(j) ?: continue
                val cvp = obj.optJSONObject("channelVideoPlayerRenderer")
                if (cvp != null && featured == null) {
                    val vid = cvp.optString("videoId", "")
                    if (vid.length == 11) {
                        val title = extractText(cvp.opt("title")).ifBlank { "Video destacado" }
                        val thumb = "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                        val views = extractText(cvp.opt("viewCountText"))
                        val pub = extractText(cvp.opt("publishedTimeText"))
                        val sub = listOf(views, pub).filter { it.isNotBlank() }.joinToString(" · ")
                        featured = ChannelVideoItem(
                            id = vid,
                            title = title,
                            subtitle = sub,
                            durationText = "",
                            thumbnailUrl = thumb,
                            url = "https://www.youtube.com/watch?v=$vid"
                        )
                    }
                    continue
                }

                val shelf = obj.optJSONObject("shelfRenderer")
                if (shelf != null) {
                    val shelfTitle = extractText(shelf.opt("title"))
                    val browseEp = shelf.optJSONObject("endpoint")?.optJSONObject("browseEndpoint")?.optString("browseId", "").orEmpty()
                    val shelfPlaylistId = browseEp.removePrefix("VL").takeIf {
                        browseEp.startsWith("VL") && it.isNotBlank()
                    }
                    val shelfContent = shelf.optJSONObject("content")
                    val rawItems = shelfContent?.optJSONObject("horizontalListRenderer")?.optJSONArray("items")
                        ?: shelfContent?.optJSONObject("expandedShelfContentsRenderer")?.optJSONArray("items")
                    if (rawItems != null) {
                        val cards = mutableListOf<ChannelHomeCard>()
                        val seenIds = HashSet<String>()
                        for (k in 0 until rawItems.length()) {
                            val itemObj = rawItems.optJSONObject(k) ?: continue
                            val card = parseHomeCardItem(itemObj, seenIds)
                            if (card != null) cards.add(card)
                            if (cards.size >= 16) break
                        }
                        if (cards.isNotEmpty() && shelfTitle.isNotBlank()) {
                            shelves.add(ChannelHomeShelf(shelfTitle, shelfPlaylistId, cards))
                        }
                    }
                }
            }
        }

        return ChannelTabPayload(
            tabKey = ChannelTabKey.HOME,
            sortKey = "default",
            featuredVideo = featured,
            homeShelves = shelves
        )
    }

    private fun parseHomeCardItem(itemObj: JSONObject, seenIds: MutableSet<String>): ChannelHomeCard? {
        val lv = itemObj.optJSONObject("lockupViewModel")
        if (lv != null) {
            val cType = lv.optString("contentType", "").uppercase()
            val cid = lv.optString("contentId", "")
            val isCol = cType.contains("PLAYLIST") || cType.contains("ALBUM") ||
                cid.startsWith("PL") || cid.startsWith("OLAK") || cid.startsWith("RD")
            return if (isCol) {
                val col = parseCollectionLockup(lv, isRelease = cType.contains("ALBUM") || cid.startsWith("OLAK"))
                    ?: return null
                if (!seenIds.add("col:${col.id}")) return null
                ChannelHomeCard(isCollection = true, collection = col)
            } else {
                val vid = parseVideoLockup(lv) ?: return null
                if (!seenIds.add("vid:${vid.id}")) return null
                ChannelHomeCard(isCollection = false, video = vid)
            }
        }
        val vr = itemObj.optJSONObject("gridVideoRenderer") ?: itemObj.optJSONObject("videoRenderer")
        if (vr != null) {
            val vid = parseVideoRenderer(vr) ?: return null
            if (!seenIds.add("vid:${vid.id}")) return null
            return ChannelHomeCard(isCollection = false, video = vid)
        }
        val pr = itemObj.optJSONObject("gridPlaylistRenderer") ?: itemObj.optJSONObject("playlistRenderer")
        if (pr != null) {
            val col = parseCollectionPlaylistRenderer(pr, isRelease = false) ?: return null
            if (!seenIds.add("col:${col.id}")) return null
            return ChannelHomeCard(isCollection = true, collection = col)
        }
        return null
    }

    private fun parseVideosPayload(tabKey: ChannelTabKey, sortKey: String, contentNode: JSONObject): ChannelTabPayload {
        val rg = contentNode.optJSONObject("richGridRenderer")
            ?: contentNode.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents")?.optJSONObject(0)
                ?.optJSONObject("itemSectionRenderer")?.optJSONArray("contents")?.optJSONObject(0)
                ?.optJSONObject("gridRenderer")

        val chips = extractSortChipsFromHeader(rg?.optJSONObject("header"))
        val itemsArr = rg?.optJSONArray("contents") ?: rg?.optJSONArray("items")
        val (videos, cont) = parseVideoItemsArray(itemsArr)
        return ChannelTabPayload(
            tabKey = tabKey,
            sortKey = sortKey,
            sortChips = chips,
            videos = videos,
            continuationToken = cont
        )
    }

    private fun parseReleasesPayload(contentNode: JSONObject): ChannelTabPayload {
        val itemsArr = contentNode.optJSONObject("richGridRenderer")?.optJSONArray("contents")
            ?: contentNode.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents")?.optJSONObject(0)
                ?.optJSONObject("itemSectionRenderer")?.optJSONArray("contents")?.optJSONObject(0)
                ?.optJSONObject("gridRenderer")?.optJSONArray("items")
        val (collections, cont) = parseCollectionItemsArray(itemsArr, isRelease = true)
        return ChannelTabPayload(
            tabKey = ChannelTabKey.RELEASES,
            sortKey = "default",
            collections = collections,
            continuationToken = cont
        )
    }

    private fun parsePlaylistsPayload(contentNode: JSONObject): ChannelTabPayload {
        val itemsArr = contentNode.optJSONObject("richGridRenderer")?.optJSONArray("contents")
            ?: contentNode.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents")?.optJSONObject(0)
                ?.optJSONObject("itemSectionRenderer")?.optJSONArray("contents")?.optJSONObject(0)
                ?.optJSONObject("gridRenderer")?.optJSONArray("items")
        val (collections, cont) = parseCollectionItemsArray(itemsArr, isRelease = false)
        return ChannelTabPayload(
            tabKey = ChannelTabKey.PLAYLISTS,
            sortKey = "default",
            collections = collections,
            continuationToken = cont
        )
    }

    private fun extractSortChipsFromHeader(headerObj: JSONObject?): List<ChannelSortChip> {
        if (headerObj == null) return emptyList()
        val out = mutableListOf<ChannelSortChip>()

        val barChips = headerObj.optJSONObject("chipBarViewModel")?.optJSONArray("chips")
        if (barChips != null) {
            for (i in 0 until barChips.length()) {
                val cvm = barChips.optJSONObject(i)?.optJSONObject("chipViewModel") ?: continue
                val rawText = cvm.optString("text", "").trim()
                if (rawText.isBlank()) continue
                val label = normalizeSortLabel(rawText)
                val token = cvm.optJSONObject("tapCommand")
                    ?.optJSONObject("innertubeCommand")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token", "")
                    .orEmpty()
                val selected = cvm.optBoolean("selected", false)
                out.add(ChannelSortChip(normalizeSortKey(rawText), label, token, selected))
            }
            if (out.isNotEmpty()) return out
        }

        val cloudChips = headerObj.optJSONObject("feedFilterChipBarRenderer")?.optJSONArray("contents")
        if (cloudChips != null) {
            for (i in 0 until cloudChips.length()) {
                val cc = cloudChips.optJSONObject(i)?.optJSONObject("chipCloudChipRenderer") ?: continue
                val rawText = extractText(cc.opt("text")).trim()
                if (rawText.isBlank()) continue
                val token = cc.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token", "")
                    .orEmpty()
                val selected = cc.optBoolean("isSelected", false)
                out.add(ChannelSortChip(normalizeSortKey(rawText), normalizeSortLabel(rawText), token, selected))
            }
        }
        return out
    }

    private fun extractChipsFromActions(root: JSONObject): List<ChannelSortChip> {
        val actions = root.optJSONArray("onResponseReceivedActions") ?: return emptyList()
        for (i in 0 until actions.length()) {
            val reload = actions.optJSONObject(i)?.optJSONObject("reloadContinuationItemsCommand") ?: continue
            if (reload.optString("slot") == "RELOAD_CONTINUATION_SLOT_HEADER") {
                val items = reload.optJSONArray("continuationItems") ?: continue
                for (j in 0 until items.length()) {
                    val obj = items.optJSONObject(j) ?: continue
                    val chips = extractSortChipsFromHeader(obj)
                    if (chips.isNotEmpty()) return chips
                }
            }
        }
        return emptyList()
    }

    private fun extractContinuationBodyItems(root: JSONObject): JSONArray? {
        val actions = root.optJSONArray("onResponseReceivedActions") ?: return null
        for (i in 0 until actions.length()) {
            val act = actions.optJSONObject(i) ?: continue
            act.optJSONObject("appendContinuationItemsAction")?.optJSONArray("continuationItems")?.let {
                return it
            }
            val reload = act.optJSONObject("reloadContinuationItemsCommand")
            if (reload != null && reload.optString("slot") != "RELOAD_CONTINUATION_SLOT_HEADER") {
                reload.optJSONArray("continuationItems")?.let { return it }
            }
        }
        return null
    }

    private fun normalizeSortLabel(raw: String): String =
        if (raw.equals("Popular", ignoreCase = true)) "Populares" else raw

    private fun normalizeSortKey(raw: String): String {
        val low = raw.lowercase()
        return when {
            low.contains("recient") || low.contains("latest") || low.contains("new") -> "latest"
            low.contains("popular") -> "popular"
            low.contains("antigu") || low.contains("oldest") -> "oldest"
            else -> low.replace(Regex("[^a-z0-9]+"), "_")
        }
    }

    private fun parseVideoItemsArray(
        arr: JSONArray?,
        existingIds: MutableSet<String> = HashSet()
    ): Pair<List<ChannelVideoItem>, String?> {
        if (arr == null) return Pair(emptyList(), null)
        val out = mutableListOf<ChannelVideoItem>()
        var continuation: String? = null
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val contTok = obj.optJSONObject("continuationItemRenderer")
                ?.optJSONObject("continuationEndpoint")
                ?.optJSONObject("continuationCommand")
                ?.optString("token", "")
                .orEmpty()
            if (contTok.isNotBlank()) {
                continuation = contTok
                continue
            }
            val content = obj.optJSONObject("richItemRenderer")?.optJSONObject("content") ?: obj
            val item = content.optJSONObject("lockupViewModel")?.let { parseVideoLockup(it) }
                ?: (content.optJSONObject("gridVideoRenderer") ?: content.optJSONObject("videoRenderer"))
                    ?.let { parseVideoRenderer(it) }
            if (item != null && existingIds.add(item.id)) {
                out.add(item)
            }
        }
        return Pair(out, continuation)
    }

    private fun parseCollectionItemsArray(
        arr: JSONArray?,
        isRelease: Boolean,
        existingIds: MutableSet<String> = HashSet()
    ): Pair<List<ChannelCollectionItem>, String?> {
        if (arr == null) return Pair(emptyList(), null)
        val out = mutableListOf<ChannelCollectionItem>()
        var continuation: String? = null
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val contTok = obj.optJSONObject("continuationItemRenderer")
                ?.optJSONObject("continuationEndpoint")
                ?.optJSONObject("continuationCommand")
                ?.optString("token", "")
                .orEmpty()
            if (contTok.isNotBlank()) {
                continuation = contTok
                continue
            }
            val content = obj.optJSONObject("richItemRenderer")?.optJSONObject("content") ?: obj
            val col = content.optJSONObject("lockupViewModel")?.let { parseCollectionLockup(it, isRelease) }
                ?: (content.optJSONObject("playlistRenderer") ?: content.optJSONObject("gridPlaylistRenderer"))
                    ?.let { parseCollectionPlaylistRenderer(it, isRelease) }
            if (col != null && existingIds.add(col.id)) {
                out.add(col)
            }
        }
        return Pair(out, continuation)
    }

    private fun parseVideoLockup(lv: JSONObject): ChannelVideoItem? {
        val cmd = lv.optJSONObject("rendererContext")
            ?.optJSONObject("commandContext")
            ?.optJSONObject("onTap")
            ?.optJSONObject("innertubeCommand")
        val id = lv.optString("contentId", "").ifBlank {
            cmd?.optJSONObject("watchEndpoint")?.optString("videoId", "").orEmpty()
        }
        if (id.length != 11) return null

        val metaVm = lv.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
        val title = metaVm?.optJSONObject("title")?.optString("content", "").orEmpty().ifBlank { "Sin título" }

        val metaParts = mutableListOf<String>()
        val rows = metaVm?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
        if (rows != null) {
            for (r in 0 until rows.length()) {
                val parts = rows.optJSONObject(r)?.optJSONArray("metadataParts") ?: continue
                for (p in 0 until parts.length()) {
                    val txt = parts.optJSONObject(p)?.optJSONObject("text")?.optString("content", "").orEmpty().trim()
                    if (txt.isNotBlank()) metaParts.add(txt)
                }
            }
        }

        val duration = extractLockupBadgeText(lv)
        val thumb = extractLockupThumb(lv, 480).ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }
        return ChannelVideoItem(
            id = id,
            title = title,
            subtitle = metaParts.joinToString(" · "),
            durationText = duration,
            thumbnailUrl = thumb,
            url = "https://www.youtube.com/watch?v=$id"
        )
    }

    private fun parseVideoRenderer(v: JSONObject): ChannelVideoItem? {
        val id = v.optString("videoId", "")
        if (id.length != 11) return null
        val title = extractText(v.opt("title")).ifBlank { "Sin título" }
        val duration = extractText(v.opt("lengthText"))
        val views = extractText(v.opt("shortViewCountText")).ifBlank { extractText(v.opt("viewCountText")) }
        val pub = extractText(v.opt("publishedTimeText"))
        val owner = extractText(v.opt("shortBylineText")).ifBlank { extractText(v.opt("ownerText")) }
        val sub = listOf(owner, views, pub).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        val thumb = pickThumbForWidth(v.optJSONObject("thumbnail")?.optJSONArray("thumbnails"), 480)
            .ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }
        return ChannelVideoItem(
            id = id,
            title = title,
            subtitle = sub,
            durationText = duration,
            thumbnailUrl = thumb,
            url = "https://www.youtube.com/watch?v=$id"
        )
    }

    private fun parseCollectionLockup(lv: JSONObject, isRelease: Boolean): ChannelCollectionItem? {
        val cmd = lv.optJSONObject("rendererContext")
            ?.optJSONObject("commandContext")
            ?.optJSONObject("onTap")
            ?.optJSONObject("innertubeCommand")
        val pid = lv.optString("contentId", "").ifBlank {
            cmd?.optJSONObject("watchEndpoint")?.optString("playlistId", "").orEmpty()
                .ifBlank { cmd?.optJSONObject("browseEndpoint")?.optString("browseId", "").orEmpty().removePrefix("VL") }
        }
        val cleanPid = pid.removePrefix("VL")
        if (cleanPid.isBlank()) return null

        val metaVm = lv.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
        val title = metaVm?.optJSONObject("title")?.optString("content", "").orEmpty()
            .ifBlank { if (isRelease) "Lanzamiento" else "Playlist" }

        var badgeText = extractLockupBadgeText(lv)
        val metaParts = mutableListOf<String>()
        val rows = metaVm?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
        if (rows != null) {
            for (r in 0 until rows.length()) {
                val parts = rows.optJSONObject(r)?.optJSONArray("metadataParts") ?: continue
                for (p in 0 until parts.length()) {
                    val txt = parts.optJSONObject(p)?.optJSONObject("text")?.optString("content", "").orEmpty().trim()
                    if (txt.isBlank()) continue
                    if (txt.equals("Ver playlist completa", true) || txt.equals("Playlist", true)) continue
                    metaParts.add(txt)
                }
            }
        }
        if (badgeText.isBlank()) {
            badgeText = metaParts.firstOrNull {
                it.contains("video", true) || it.contains("canci", true) || it.contains("episodio", true)
            }.orEmpty()
        }
        val subtitle = metaParts.filter { it != badgeText }.joinToString(" · ")
            .ifBlank { if (isRelease) "Lanzamiento" else "Playlist pública" }

        val thumb = extractLockupThumb(lv, 640)
        return ChannelCollectionItem(
            id = cleanPid,
            title = title,
            subtitle = subtitle,
            badgeText = badgeText.ifBlank { if (isRelease) "Álbum" else "Playlist" },
            thumbnailUrl = thumb,
            playlistUrl = "https://www.youtube.com/playlist?list=$cleanPid",
            isRelease = isRelease
        )
    }

    private fun parseCollectionPlaylistRenderer(p: JSONObject, isRelease: Boolean): ChannelCollectionItem? {
        val pid = p.optString("playlistId", "").removePrefix("VL")
        if (pid.isBlank()) return null
        val title = extractText(p.opt("title")).ifBlank { if (isRelease) "Lanzamiento" else "Playlist" }
        val vcRaw = p.optString("videoCount", "").trim()
        val vcShort = extractText(p.opt("videoCountShortText")).ifBlank { extractText(p.opt("videoCountText")) }
        val byline = extractText(p.opt("shortBylineText")).trim()
        val pub = extractText(p.opt("publishedTimeText")).trim()

        val releaseKind = when {
            byline.contains("EP", ignoreCase = false) -> "EP"
            byline.contains("Sencillo", true) || byline.contains("Single", true) -> "Sencillo"
            byline.contains("Álbum", true) || byline.contains("Album", true) -> "Álbum"
            vcRaw == "1" -> "Sencillo"
            else -> if (isRelease) "Álbum" else "Playlist"
        }

        val countPill = when {
            vcShort.isNotBlank() -> vcShort
            vcRaw.isNotBlank() -> {
                val n = vcRaw.toIntOrNull()
                when {
                    isRelease && n == 1 -> "1 tema"
                    isRelease && n != null -> "$n temas"
                    n == 1 -> "1 video"
                    n != null -> "$n videos"
                    else -> vcRaw
                }
            }
            else -> if (isRelease) releaseKind else "Playlist"
        }

        val subParts = mutableListOf<String>()
        if (isRelease) {
            subParts.add(releaseKind)
            if (pub.isNotBlank()) subParts.add(pub)
            if (vcRaw.isNotBlank() && !countPill.contains("Sencillo")) {
                val n = vcRaw.toIntOrNull()
                if (n != null) subParts.add(if (n == 1) "1 tema" else "$n temas")
            }
        } else {
            if (byline.isNotBlank()) subParts.add(byline)
            if (pub.isNotBlank()) subParts.add(pub)
        }

        val thumb = extractPlaylistThumb(p, 540)
        return ChannelCollectionItem(
            id = pid,
            title = title,
            subtitle = subParts.distinct().joinToString(" · ").ifBlank { if (isRelease) "Álbum" else "Playlist pública" },
            badgeText = countPill,
            thumbnailUrl = thumb,
            playlistUrl = "https://www.youtube.com/playlist?list=$pid",
            isRelease = isRelease
        )
    }

    private fun extractCollectionTracksFromBrowse(
        root: JSONObject,
        out: MutableList<ChannelVideoItem>,
        seen: MutableSet<String>,
        contHolder: Array<String?>,
        limit: Int
    ) {
        val tabs = root.optJSONObject("contents")
            ?.optJSONObject("twoColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs") ?: return
        for (t in 0 until tabs.length()) {
            val content = tabs.optJSONObject(t)?.optJSONObject("tabRenderer")?.optJSONObject("content") ?: continue
            val sections = content.optJSONObject("sectionListRenderer")?.optJSONArray("contents") ?: continue
            for (s in 0 until sections.length()) {
                val itemSec = sections.optJSONObject(s)?.optJSONObject("itemSectionRenderer")?.optJSONArray("contents") ?: continue
                for (c in 0 until itemSec.length()) {
                    val obj = itemSec.optJSONObject(c) ?: continue
                    val pvl = obj.optJSONObject("playlistVideoListRenderer")?.optJSONArray("contents")
                    if (pvl != null) {
                        extractCollectionTracksArray(pvl, out, seen, contHolder, limit)
                    } else {
                        val rg = obj.optJSONObject("richGridRenderer")?.optJSONArray("contents")
                        if (rg != null) {
                            extractCollectionTracksArray(rg, out, seen, contHolder, limit)
                        } else {
                            extractCollectionTracksArray(itemSec, out, seen, contHolder, limit)
                            break
                        }
                    }
                    if (out.size >= limit) return
                }
            }
        }
    }

    private fun extractCollectionTracksArray(
        arr: JSONArray,
        out: MutableList<ChannelVideoItem>,
        seen: MutableSet<String>,
        contHolder: Array<String?>,
        limit: Int
    ) {
        for (i in 0 until arr.length()) {
            if (out.size >= limit) return
            val obj = arr.optJSONObject(i) ?: continue
            val contTok = obj.optJSONObject("continuationItemRenderer")
                ?.optJSONObject("continuationEndpoint")
                ?.optJSONObject("continuationCommand")
                ?.optString("token", "")
                .orEmpty()
            if (contTok.isNotBlank()) {
                contHolder[0] = contTok
                continue
            }
            val content = obj.optJSONObject("richItemRenderer")?.optJSONObject("content") ?: obj
            val pvr = content.optJSONObject("playlistVideoRenderer")
            if (pvr != null) {
                parseVideoRenderer(pvr)?.let { v ->
                    if (seen.add(v.id)) out.add(v)
                }
                continue
            }
            val lv = content.optJSONObject("lockupViewModel")
            if (lv != null) {
                parseVideoLockup(lv)?.let { v ->
                    if (seen.add(v.id)) out.add(v)
                }
                continue
            }
            val slv = content.optJSONObject("shortsLockupViewModel")
            if (slv != null) {
                val rwe = slv.optJSONObject("onTap")?.optJSONObject("innertubeCommand")?.optJSONObject("reelWatchEndpoint")
                val vid = rwe?.optString("videoId", "").orEmpty()
                if (vid.length == 11 && seen.add(vid)) {
                    val rawA11y = slv.optString("accessibilityText", "")
                    val title = rawA11y.substringBefore(",").trim().ifBlank { "Short" }
                    val thumb = pickThumbForWidth(rwe?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"), 480)
                        .ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }
                    out.add(ChannelVideoItem(vid, title, "Short", "", thumb, "https://www.youtube.com/watch?v=$vid"))
                }
            }
        }
    }

    private fun extractVideosRecursive(
        node: Any?,
        out: MutableList<ChannelVideoItem>,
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
                        parseVideoRenderer(v)?.let { if (seen.add(it.id)) out.add(it) }
                        return
                    }
                }
                val lv = node.optJSONObject("lockupViewModel")
                if (lv != null) {
                    parseVideoLockup(lv)?.let { if (seen.add(it.id)) out.add(it) }
                    return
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
                    val avatar = pickThumbForWidth(c.optJSONObject("thumbnail")?.optJSONArray("thumbnails"), 240)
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

    private fun extractLockupBadgeText(lv: JSONObject): String {
        val ci = lv.optJSONObject("contentImage") ?: return ""
        val thumbVm = ci.optJSONObject("collectionThumbnailViewModel")
            ?.optJSONObject("primaryThumbnail")
            ?.optJSONObject("thumbnailViewModel")
            ?: ci.optJSONObject("thumbnailViewModel")
            ?: return ""
        val overlays = thumbVm.optJSONArray("overlays") ?: return ""
        for (i in 0 until overlays.length()) {
            val ov = overlays.optJSONObject(i) ?: continue
            val bot = ov.optJSONObject("thumbnailBottomOverlayViewModel")?.optJSONArray("badges")
            if (bot != null) {
                for (b in 0 until bot.length()) {
                    val t = bot.optJSONObject(b)?.optJSONObject("thumbnailBadgeViewModel")?.optString("text", "").orEmpty().trim()
                    if (t.isNotBlank()) return t
                }
            }
            val badgeOv = ov.optJSONObject("thumbnailOverlayBadgeViewModel")?.optJSONArray("thumbnailBadges")
            if (badgeOv != null) {
                for (b in 0 until badgeOv.length()) {
                    val t = badgeOv.optJSONObject(b)?.optJSONObject("thumbnailBadgeViewModel")?.optString("text", "").orEmpty().trim()
                    if (t.isNotBlank()) return t
                }
            }
        }
        return ""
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

    private fun pickThumbForWidth(arr: JSONArray?, targetWidth: Int): String {
        if (arr == null || arr.length() == 0) return ""
        var bestGe: Pair<Int, String>? = null
        var largestAny: Pair<Int, String>? = null
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val u = normalizeUrl(item.optString("url", ""))
            if (u.isBlank() || u.contains(".webp")) continue
            val w = item.optInt("width", 0)
            if (largestAny == null || w >= largestAny.first) {
                largestAny = Pair(w, u)
            }
            if (w >= targetWidth && (bestGe == null || w < bestGe.first)) {
                bestGe = Pair(w, u)
            }
        }
        if (bestGe != null) return bestGe.second
        if (largestAny != null) return largestAny.second
        // Ultimo recurso si todas eran webp
        for (i in arr.length() - 1 downTo 0) {
            val u = normalizeUrl(arr.optJSONObject(i)?.optString("url", "").orEmpty())
            if (u.isNotBlank()) return u
        }
        return ""
    }

    private fun extractPlaylistThumb(p: JSONObject, targetWidth: Int): String {
        val direct = pickThumbForWidth(p.optJSONObject("thumbnail")?.optJSONArray("thumbnails"), targetWidth)
        if (direct.isNotBlank()) return direct
        val arr = p.optJSONArray("thumbnails") ?: return ""
        val firstObj = arr.optJSONObject(0)
        if (firstObj != null && firstObj.has("thumbnails")) {
            val nested = pickThumbForWidth(firstObj.optJSONArray("thumbnails"), targetWidth)
            if (nested.isNotBlank()) return nested
        }
        return pickThumbForWidth(arr, targetWidth)
    }

    private fun extractLockupThumb(lv: JSONObject, targetWidth: Int): String {
        val ci = lv.optJSONObject("contentImage") ?: return ""
        val colSources = ci.optJSONObject("collectionThumbnailViewModel")
            ?.optJSONObject("primaryThumbnail")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
        val hit = pickThumbForWidth(colSources, targetWidth)
        if (hit.isNotBlank()) return hit
        val singleSources = ci.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
        return pickThumbForWidth(singleSources, targetWidth)
    }
}
