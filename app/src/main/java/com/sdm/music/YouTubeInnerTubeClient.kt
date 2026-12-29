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
    val continuationPagesLoaded: Int = 0,
    val fetchedAtMs: Long = System.currentTimeMillis(),
    val expectedCount: Int? = null,
    val hadContinuationError: Boolean = false
)

data class PlaylistFetchResult(
    val title: String,
    val entries: List<YtEntry>,
    val expectedCount: Int?,
    val hadContinuationError: Boolean,
    val pagesLoaded: Int
)

object YouTubeInnerTubeClient {
    private const val TAG = "InnerTube"
    private const val CLIENT_VERSION = "2.20260101.00.00"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"
    private const val CHANNEL_CACHE_TTL_MS = 10L * 60L * 1000L
    const val MAX_PLAYLIST_PAGES = 100
    const val MAX_PLAYLIST_TRACKS = 5000

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val LIST_ID_REGEX = Regex("[?&]list=([a-zA-Z0-9_-]+)")
    private val CHANNEL_ID_REGEX = Regex("/channel/(UC[a-zA-Z0-9_-]{20,})")
    private val VIDEO_ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")
    private val TRAILING_SLASHES = Regex("/+$")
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

    private data class PostJsonOutcome(
        val json: JSONObject?,
        val transientError: Boolean = false
    )

    private fun postJsonAttempt(endpoint: String, body: JSONObject): PostJsonOutcome {
        return try {
            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
                .header("User-Agent", USER_AGENT)
                .header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val code = resp.code
                if (!resp.isSuccessful) {
                    Log.w(TAG, "$endpoint HTTP $code")
                    val transient = code == 408 || code == 429 || code in 500..599
                    return PostJsonOutcome(null, transientError = transient)
                }
                val text = resp.body?.string().orEmpty()
                if (text.isBlank()) {
                    PostJsonOutcome(null, transientError = true)
                } else {
                    PostJsonOutcome(JSONObject(text), transientError = false)
                }
            }
        } catch (e: java.io.IOException) {
            Log.w(TAG, "$endpoint IO error: ${e.message}")
            PostJsonOutcome(null, transientError = true)
        } catch (e: Exception) {
            Log.w(TAG, "$endpoint error: ${e.message}")
            PostJsonOutcome(null, transientError = false)
        }
    }

    private fun postJson(endpoint: String, body: JSONObject): JSONObject? =
        postJsonAttempt(endpoint, body).json

    private suspend fun postJsonWithRetry(
        endpoint: String,
        body: JSONObject,
        maxRetries: Int = 2,
        backoffMs: Long = 400L
    ): JSONObject? {
        for (attempt in 0..maxRetries) {
            val outcome = postJsonAttempt(endpoint, body)
            if (outcome.json != null) return outcome.json
            if (!outcome.transientError) return null
            if (attempt < maxRetries) {
                logRellyDl("INNERTUBE_RETRY endpoint=$endpoint attempt=${attempt + 1}/$maxRetries backoffMs=$backoffMs")
                kotlinx.coroutines.delay(backoffMs)
            }
        }
        return null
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
        coverHint: String = "",
        forceRefresh: Boolean = false
    ): ChannelCollectionDetail? = withContext(Dispatchers.IO) {
        val rawId = extractPlaylistId(playlistIdOrUrl)
        if (rawId.isBlank()) return@withContext null
        val cleanId = rawId.removePrefix("VL")

        if (!forceRefresh) {
            collectionDetailCache[cleanId]
                ?.takeIf { !isExpired(it.fetchedAtMs) && !it.hadContinuationError }
                ?.let { return@withContext it }
        }

        val browseId = "VL$cleanId"
        val root = postJsonWithRetry(
            endpoint = "browse",
            body = JSONObject().put("context", buildContext()).put("browseId", browseId),
            maxRetries = 2,
            backoffMs = 400L
        ) ?: return@withContext null

        val headerNode = root.optJSONObject("header")
        val headerObj = headerNode?.optJSONObject("playlistHeaderRenderer")
        val pageHeader = headerNode?.optJSONObject("pageHeaderRenderer")
        val pvm = pageHeader?.optJSONObject("content")?.optJSONObject("pageHeaderViewModel")

        val title = root.optJSONObject("metadata")
            ?.optJSONObject("playlistMetadataRenderer")
            ?.optString("title", "")
            .orEmpty()
            .ifBlank { extractText(headerObj?.opt("title")) }
            .ifBlank { pvm?.optJSONObject("title")?.optJSONObject("dynamicTextViewModel")?.optJSONObject("text")?.optString("content", "").orEmpty() }
            .ifBlank { pageHeader?.optString("pageTitle", "").orEmpty() }
            .ifBlank { titleHint.ifBlank { "Playlist" } }

        var numVideos = extractText(headerObj?.opt("numVideosText"))
        var viewCount = extractText(headerObj?.opt("viewCountText"))
        if (numVideos.isBlank() || viewCount.isBlank()) {
            val rows = pvm?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
            if (rows != null) {
                for (r in 0 until rows.length()) {
                    val parts = rows.optJSONObject(r)?.optJSONArray("metadataParts") ?: continue
                    for (p in 0 until parts.length()) {
                        val txt = parts.optJSONObject(p)?.optJSONObject("text")?.optString("content", "").orEmpty().trim()
                        if (txt.isBlank()) continue
                        when {
                            numVideos.isBlank() && (txt.contains("video", true) || txt.contains("canci", true) || txt.contains("tema", true) || txt.contains("pista", true)) -> {
                                numVideos = txt
                            }
                            viewCount.isBlank() && (txt.contains("vista", true) || txt.contains("view", true) || txt.contains("reproducci", true)) -> {
                                viewCount = txt
                            }
                        }
                    }
                }
            }
        }
        val expectedCount = extractExpectedPlaylistCount(root, headerObj, pvm, numVideos)
        val subtitle = listOf(numVideos, viewCount).filter { it.isNotBlank() }.joinToString(" · ")

        val heroCover = pickThumbForWidth(
            headerObj?.optJSONObject("playlistHeaderBanner")
                ?.optJSONObject("heroPlaylistThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails"),
            640
        ).ifBlank {
            pickThumbForWidth(
                pvm?.optJSONObject("heroImage")
                    ?.optJSONObject("contentPreviewImageViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources"),
                640
            )
        }

        val tracks = mutableListOf<ChannelVideoItem>()
        val seen = HashSet<String>()
        val contHolder = arrayOf<String?>(null)
        extractCollectionTracksFromBrowse(root, tracks, seen, contHolder, MAX_PLAYLIST_TRACKS)

        val finalCover = heroCover
            .ifBlank { coverHint }
            .ifBlank { tracks.firstOrNull()?.thumbnailUrl.orEmpty() }

        val detail = ChannelCollectionDetail(
            id = cleanId,
            title = title,
            subtitle = subtitle.ifBlank {
                if (contHolder[0].isNullOrBlank()) "${tracks.size} canciones" else "${tracks.size}+ canciones"
            },
            coverUrl = finalCover,
            playlistUrl = "https://www.youtube.com/playlist?list=$cleanId",
            tracks = tracks,
            continuationToken = contHolder[0],
            continuationPagesLoaded = 0,
            expectedCount = expectedCount,
            hadContinuationError = false
        )
        collectionDetailCache[cleanId] = detail
        detail
    }

    suspend fun loadNextCollectionTracksPage(current: ChannelCollectionDetail): ChannelCollectionDetail? =
        withContext(Dispatchers.IO) {
            val token = current.continuationToken?.takeIf { it.isNotBlank() } ?: return@withContext null
            val root = postJsonWithRetry(
                endpoint = "browse",
                body = JSONObject().put("context", buildContext()).put("continuation", token),
                maxRetries = 2,
                backoffMs = 400L
            ) ?: return@withContext null
            val seen = current.tracks.mapTo(HashSet()) { it.id }
            val extra = mutableListOf<ChannelVideoItem>()
            val contHolder = arrayOf<String?>(null)
            parseContinuationResponseTracks(root, extra, seen, contHolder, MAX_PLAYLIST_TRACKS)
            val nextTok = contHolder[0]?.takeIf { it.isNotBlank() && it != token }
            val newTracks = current.tracks + extra
            val updatedSubtitle = if (current.subtitle.endsWith("+ canciones") || current.subtitle.endsWith(" canciones")) {
                if (nextTok.isNullOrBlank()) "${newTracks.size} canciones" else "${newTracks.size}+ canciones"
            } else {
                current.subtitle
            }
            val updated = current.copy(
                subtitle = updatedSubtitle,
                tracks = newTracks,
                continuationToken = nextTok,
                continuationPagesLoaded = current.continuationPagesLoaded + 1,
                fetchedAtMs = System.currentTimeMillis()
            )
            collectionDetailCache[current.id] = updated
            updated
        }

    suspend fun fetchChannelCollectionDetailFull(
        playlistIdOrUrl: String,
        titleHint: String = "",
        coverHint: String = "",
        limit: Int = 0,
        forceRefresh: Boolean = false
    ): ChannelCollectionDetail? = withContext(Dispatchers.IO) {
        val initial = fetchChannelCollectionDetail(playlistIdOrUrl, titleHint, coverHint, forceRefresh)
            ?: return@withContext null
        val cap = if (limit > 0) minOf(limit, MAX_PLAYLIST_TRACKS) else MAX_PLAYLIST_TRACKS
        val tracks = initial.tracks.toMutableList()
        val seen = tracks.mapTo(HashSet()) { it.id }
        val visitedTokens = HashSet<String>()
        var nextTok = initial.continuationToken
        var pages = initial.continuationPagesLoaded
        var hadContinuationError = initial.hadContinuationError

        if (pages == 0) {
            logRellyDl(
                "PLAYLIST_PAGE page=1 pageItems=${initial.tracks.size} totalSoFar=${tracks.size} hasNext=${!nextTok.isNullOrBlank()}"
            )
        }

        while (!nextTok.isNullOrBlank() && tracks.size < cap && pages < MAX_PLAYLIST_PAGES) {
            if (!visitedTokens.add(nextTok)) break
            val contRoot = postJsonWithRetry(
                endpoint = "browse",
                body = JSONObject().put("context", buildContext()).put("continuation", nextTok),
                maxRetries = 2,
                backoffMs = 400L
            )
            if (contRoot == null) {
                hadContinuationError = true
                logRellyDl(
                    "PLAYLIST_PAGE_ERROR page=${pages + 2} totalSoFar=${tracks.size} error=continuation_failed_after_retries"
                )
                break
            }
            pages++
            val nextHolder = arrayOf<String?>(null)
            val beforeCount = tracks.size
            parseContinuationResponseTracks(contRoot, tracks, seen, nextHolder, cap)
            val pageAdded = tracks.size - beforeCount
            val candidateTok = nextHolder[0]
            if (candidateTok.isNullOrBlank() || (pageAdded == 0 && candidateTok in visitedTokens)) {
                nextTok = null
            } else {
                nextTok = candidateTok
            }
            val hasNext = !nextTok.isNullOrBlank() && nextTok !in visitedTokens && tracks.size < cap && pages < MAX_PLAYLIST_PAGES
            logRellyDl(
                "PLAYLIST_PAGE page=${pages + 1} pageItems=$pageAdded totalSoFar=${tracks.size} hasNext=$hasNext"
            )
            if (nextTok == null) break
        }

        val finalTracks = if (limit > 0 && tracks.size > cap) tracks.take(cap) else tracks
        val finalSubtitle = if (initial.subtitle.endsWith("+ canciones") || initial.subtitle.endsWith(" canciones")) {
            if (nextTok.isNullOrBlank()) "${finalTracks.size} canciones" else "${finalTracks.size}+ canciones"
        } else {
            initial.subtitle
        }
        val resolved = initial.copy(
            subtitle = finalSubtitle,
            tracks = finalTracks,
            continuationToken = nextTok,
            continuationPagesLoaded = pages,
            fetchedAtMs = System.currentTimeMillis(),
            hadContinuationError = hadContinuationError
        )
        if (limit <= 0) {
            val exp = resolved.expectedCount
            val seemsComplete = !hadContinuationError && (exp == null || exp <= 0 || finalTracks.size.toDouble() >= exp * 0.95)
            if (seemsComplete) {
                collectionDetailCache[initial.id] = resolved
            } else {
                collectionDetailCache.remove(initial.id)
            }
        }
        resolved
    }

    suspend fun fetchPlaylistWithMeta(playlistUrl: String, limit: Int = 0): PlaylistFetchResult =
        withContext(Dispatchers.IO) {
            val listId = extractPlaylistId(playlistUrl).removePrefix("VL")
            if (listId.isBlank()) {
                return@withContext PlaylistFetchResult("Playlist Descargada", emptyList(), null, false, 0)
            }
            val resolved = fetchChannelCollectionDetailFull(
                playlistIdOrUrl = listId,
                limit = limit,
                forceRefresh = (limit <= 0)
            )
                ?: return@withContext PlaylistFetchResult("Playlist Descargada", emptyList(), null, true, 0)
            val cap = if (limit > 0) minOf(limit, MAX_PLAYLIST_TRACKS) else MAX_PLAYLIST_TRACKS
            val entries = resolved.tracks.take(cap).map {
                mapOf(
                    "id" to it.id,
                    "title" to it.title,
                    "thumbnail" to it.thumbnailUrl,
                    "url" to it.url
                )
            }
            val totalPages = 1 + resolved.continuationPagesLoaded
            logRellyDl(
                "PLAYLIST_RESOLVED pages=$totalPages totalTracks=${entries.size} expected=${resolved.expectedCount ?: -1} playlistId=$listId"
            )
            PlaylistFetchResult(
                title = resolved.title,
                entries = entries,
                expectedCount = resolved.expectedCount,
                hadContinuationError = resolved.hadContinuationError,
                pagesLoaded = totalPages
            )
        }

    suspend fun fetchPlaylist(playlistUrl: String, limit: Int = 0): Pair<String, List<YtEntry>> =
        withContext(Dispatchers.IO) {
            val res = fetchPlaylistWithMeta(playlistUrl, limit)
            Pair(res.title, res.entries)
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

    private fun isExplicitlyUnavailableTitle(title: String): Boolean {
        val low = title.trim().lowercase()
        return low in UNAVAILABLE_TITLES
    }

    private fun isValidPlaylistVideo(id: String, title: String): Boolean {
        if (!VIDEO_ID_REGEX.matches(id)) return false
        return !isExplicitlyUnavailableTitle(title)
    }

    private fun parsePlaylistCountText(raw: String): Int? {
        val txt = raw.trim()
        if (txt.isBlank()) return null
        if (txt.contains("vista", true) || txt.contains("view", true) || txt.contains("reproducci", true)) {
            return null
        }
        if (Regex("""\d+(?:[.,]\d+)?\s*[kmb]\b""", RegexOption.IGNORE_CASE).containsMatchIn(txt)) {
            return null
        }
        val labeledMatch = Regex(
            """(\d[\d.,\s\u00A0]*)\s*(?:videos?|canciones|canci[oó]n|temas?|pistas?|tracks?)\b""",
            RegexOption.IGNORE_CASE
        ).find(txt)
        val rawDigits = labeledMatch?.groupValues?.getOrNull(1)
            ?: Regex("""\b(\d[\d.,\s\u00A0]*)\b""").find(txt)?.groupValues?.getOrNull(1)
            ?: return null
        val normalized = rawDigits.replace(Regex("[.,\\s\\u00A0]+"), "")
        return normalized.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun extractExpectedPlaylistCount(
        root: JSONObject,
        headerObj: JSONObject?,
        pvm: JSONObject?,
        numVideosText: String
    ): Int? {
        parsePlaylistCountText(numVideosText)?.let { return it }

        val bylineArr = headerObj?.optJSONArray("byline")
        if (bylineArr != null) {
            for (i in 0 until bylineArr.length()) {
                val t = extractText(bylineArr.optJSONObject(i)?.optJSONObject("playlistBylineRenderer")?.opt("text"))
                parsePlaylistCountText(t)?.let { return it }
            }
        }

        val rows = pvm?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
        if (rows != null) {
            for (r in 0 until rows.length()) {
                val parts = rows.optJSONObject(r)?.optJSONArray("metadataParts") ?: continue
                for (p in 0 until parts.length()) {
                    val txt = parts.optJSONObject(p)?.optJSONObject("text")?.optString("content", "").orEmpty()
                    parsePlaylistCountText(txt)?.let { return it }
                }
            }
        }

        val sidebarItems = root.optJSONObject("sidebar")
            ?.optJSONObject("playlistSidebarRenderer")
            ?.optJSONArray("items")
        if (sidebarItems != null) {
            for (i in 0 until sidebarItems.length()) {
                val stats = sidebarItems.optJSONObject(i)
                    ?.optJSONObject("playlistSidebarPrimaryInfoRenderer")
                    ?.optJSONArray("stats") ?: continue
                for (s in 0 until stats.length()) {
                    val statText = extractText(stats.opt(s))
                    parsePlaylistCountText(statText)?.let { return it }
                }
            }
        }
        return null
    }

    private fun extractVideoIdFromCommand(cmdObj: JSONObject?, depth: Int = 0): String {
        if (cmdObj == null || depth > 6) return ""
        cmdObj.optJSONObject("watchEndpoint")?.optString("videoId", "")?.trim()
            ?.takeIf { VIDEO_ID_REGEX.matches(it) }?.let { return it }
        cmdObj.optJSONObject("reelWatchEndpoint")?.optString("videoId", "")?.trim()
            ?.takeIf { VIDEO_ID_REGEX.matches(it) }?.let { return it }
        cmdObj.optJSONObject("innertubeCommand")?.let { inner ->
            val hit = extractVideoIdFromCommand(inner, depth + 1)
            if (hit.isNotEmpty()) return hit
        }
        cmdObj.optJSONObject("command")?.let { inner ->
            val hit = extractVideoIdFromCommand(inner, depth + 1)
            if (hit.isNotEmpty()) return hit
        }
        val nested = cmdObj.optJSONObject("commandExecutorCommand")?.optJSONArray("commands")
            ?: cmdObj.optJSONArray("commands")
        if (nested != null) {
            for (i in 0 until nested.length()) {
                val hit = extractVideoIdFromCommand(nested.optJSONObject(i), depth + 1)
                if (hit.isNotEmpty()) return hit
            }
        }
        return ""
    }

    private fun extractTokenFromCommand(cmdObj: JSONObject?, depth: Int = 0): String? {
        if (cmdObj == null || depth > 6) return null
        cmdObj.optJSONObject("continuationCommand")
            ?.optString("token", "")
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        for (key in arrayOf("innertubeCommand", "continuationEndpoint", "command", "navigationEndpoint", "onTap")) {
            cmdObj.optJSONObject(key)?.let { nestedObj ->
                extractTokenFromCommand(nestedObj, depth + 1)?.let { return it }
            }
        }

        val nestedCommands = cmdObj.optJSONObject("commandExecutorCommand")?.optJSONArray("commands")
            ?: cmdObj.optJSONArray("commands")
        if (nestedCommands != null) {
            for (i in 0 until nestedCommands.length()) {
                val inner = nestedCommands.optJSONObject(i) ?: continue
                extractTokenFromCommand(inner, depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun extractContinuationToken(obj: JSONObject?): String? {
        if (obj == null) return null

        val cir = obj.optJSONObject("continuationItemRenderer")
        if (cir != null) {
            extractTokenFromCommand(cir.optJSONObject("continuationEndpoint"))?.let { return it }
            val btn = cir.optJSONObject("button")
            extractTokenFromCommand(btn?.optJSONObject("buttonRenderer")?.optJSONObject("command"))?.let { return it }
            extractTokenFromCommand(btn?.optJSONObject("buttonRenderer")?.optJSONObject("navigationEndpoint"))?.let { return it }
            extractTokenFromCommand(btn?.optJSONObject("buttonViewModel")?.optJSONObject("onTap"))?.let { return it }
        }

        val civm = obj.optJSONObject("continuationItemViewModel")
        if (civm != null) {
            val cc = civm.optJSONObject("continuationCommand")
            extractTokenFromCommand(cc)?.let { return it }
            cc?.optString("token", "")?.takeIf { it.isNotBlank() }?.let { return it }
            extractTokenFromCommand(civm.optJSONObject("continuationEndpoint"))?.let { return it }
            extractTokenFromCommand(civm.optJSONObject("rendererContext")?.optJSONObject("commandContext")?.optJSONObject("onTap"))?.let { return it }
            extractTokenFromCommand(civm.optJSONObject("trigger"))?.let { return it }
        }

        extractTokenFromCommand(obj.optJSONObject("continuationEndpoint"))?.let { return it }
        obj.optJSONObject("richItemRenderer")?.optJSONObject("content")?.let { inner ->
            extractContinuationToken(inner)?.let { return it }
        }

        return null
    }

    private fun extractContinuationsArrayToken(continuations: JSONArray?): String? {
        if (continuations == null) return null
        for (i in 0 until continuations.length()) {
            val item = continuations.optJSONObject(i) ?: continue
            item.optJSONObject("nextContinuationData")
                ?.optString("continuation", "")
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
            item.optJSONObject("nextRadioContinuationData")
                ?.optString("continuation", "")
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
            item.optJSONObject("reloadContinuationData")
                ?.optString("continuation", "")
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }
        return null
    }

    private fun collectActionsArrays(actionObj: JSONObject?, out: MutableList<JSONArray>, depth: Int = 0) {
        if (actionObj == null || depth > 5) return
        actionObj.optJSONObject("appendContinuationItemsAction")
            ?.optJSONArray("continuationItems")
            ?.let { out.add(it) }
        val reload = actionObj.optJSONObject("reloadContinuationItemsCommand")
        if (reload != null && reload.optString("slot") != "RELOAD_CONTINUATION_SLOT_HEADER") {
            reload.optJSONArray("continuationItems")?.let { out.add(it) }
        }
        val nested = actionObj.optJSONObject("commandExecutorCommand")?.optJSONArray("commands")
        if (nested != null) {
            for (i in 0 until nested.length()) {
                collectActionsArrays(nested.optJSONObject(i), out, depth + 1)
            }
        }
    }

    private fun extractContinuationBodyItemsList(root: JSONObject): List<JSONArray> {
        val out = mutableListOf<JSONArray>()
        for (arrayKey in arrayOf("onResponseReceivedActions", "onResponseReceivedEndpoints")) {
            val actions = root.optJSONArray(arrayKey) ?: continue
            for (i in 0 until actions.length()) {
                collectActionsArrays(actions.optJSONObject(i), out)
            }
        }
        val contContents = root.optJSONObject("continuationContents")
        if (contContents != null) {
            for (key in arrayOf(
                "playlistVideoListContinuation",
                "richGridContinuation",
                "itemSectionContinuation",
                "musicPlaylistShelfContinuation",
                "sectionListContinuation"
            )) {
                contContents.optJSONObject(key)?.optJSONArray("contents")?.let { out.add(it) }
            }
        }
        return out
    }

    private fun extractContinuationBodyItems(root: JSONObject): JSONArray? =
        extractContinuationBodyItemsList(root).firstOrNull()

    private fun parseContinuationResponseTracks(
        root: JSONObject,
        out: MutableList<ChannelVideoItem>,
        seen: MutableSet<String>,
        contHolder: Array<String?>,
        limit: Int
    ) {
        val lists = extractContinuationBodyItemsList(root)
        for (arr in lists) {
            extractCollectionTracksArray(arr, out, seen, contHolder, limit)
            if (out.size >= limit) break
        }
        if (contHolder[0].isNullOrBlank()) {
            val contContents = root.optJSONObject("continuationContents")
            if (contContents != null) {
                for (key in arrayOf(
                    "playlistVideoListContinuation",
                    "richGridContinuation",
                    "itemSectionContinuation",
                    "musicPlaylistShelfContinuation",
                    "sectionListContinuation"
                )) {
                    val tok = extractContinuationsArrayToken(contContents.optJSONObject(key)?.optJSONArray("continuations"))
                    if (!tok.isNullOrBlank()) {
                        contHolder[0] = tok
                        break
                    }
                }
            }
        }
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
            val contTok = extractContinuationToken(obj)
            if (!contTok.isNullOrBlank()) {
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
            val contTok = extractContinuationToken(obj)
            if (!contTok.isNullOrBlank()) {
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

    private fun parseVideoLockup(lv: JSONObject, requirePlayablePlaylistItem: Boolean = false): ChannelVideoItem? {
        val onTapCmd = lv.optJSONObject("rendererContext")
            ?.optJSONObject("commandContext")
            ?.optJSONObject("onTap")
        val watchId = extractVideoIdFromCommand(onTapCmd)
        val id = lv.optString("contentId", "").trim().ifBlank { watchId }
        if (!VIDEO_ID_REGEX.matches(id)) return null

        val explicitUnplayable = (lv.has("isPlayable") && !lv.optBoolean("isPlayable", true)) ||
            extractText(lv.opt("unplayableText")).isNotBlank() ||
            lv.optString("playabilityStatus", "").contains("unplayable", ignoreCase = true)
        if (requirePlayablePlaylistItem && explicitUnplayable) return null

        val metaVm = lv.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
        val titleNode = metaVm?.opt("title")
        val rawTitle = extractText(titleNode).ifBlank {
            (titleNode as? JSONObject)?.optJSONObject("dynamicTextViewModel")?.let { extractText(it.opt("text")) }.orEmpty()
        }.ifBlank {
            lv.optJSONObject("rendererContext")?.optJSONObject("accessibilityContext")?.optString("label", "").orEmpty()
        }.trim()

        if (requirePlayablePlaylistItem) {
            if (!isValidPlaylistVideo(id, rawTitle)) return null
        } else if (isExplicitlyUnavailableTitle(rawTitle)) {
            return null
        }
        val title = rawTitle.ifBlank { if (requirePlayablePlaylistItem) "Video $id" else "Sin título" }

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

    private fun parseVideoRenderer(v: JSONObject, requirePlayablePlaylistItem: Boolean = false): ChannelVideoItem? {
        val id = v.optString("videoId", "").trim()
        if (!VIDEO_ID_REGEX.matches(id)) return null
        if (requirePlayablePlaylistItem) {
            // No descartar si falta el campo booleano `isPlayable`; solo descartar si es explícitamente no reproducible.
            val explicitUnplayable = (v.has("isPlayable") && !v.optBoolean("isPlayable", true)) ||
                extractText(v.opt("unplayableText")).isNotBlank() ||
                v.optString("playabilityStatus", "").contains("unplayable", ignoreCase = true)
            if (explicitUnplayable) return null
        }
        val rawTitle = extractText(v.opt("title")).ifBlank {
            v.optJSONObject("title")?.optJSONObject("accessibility")?.optJSONObject("accessibilityData")?.optString("label", "").orEmpty()
        }.trim()
        if (requirePlayablePlaylistItem) {
            if (!isValidPlaylistVideo(id, rawTitle)) return null
        } else if (isExplicitlyUnavailableTitle(rawTitle)) {
            return null
        }
        val title = rawTitle.ifBlank { if (requirePlayablePlaylistItem) "Video $id" else "Sin título" }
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

    private fun parseMusicResponsiveListItem(m: JSONObject): ChannelVideoItem? {
        val id = m.optJSONObject("playlistItemData")?.optString("videoId", "").orEmpty().trim()
            .ifBlank {
                extractVideoIdFromCommand(
                    m.optJSONObject("overlay")?.optJSONObject("musicItemThumbnailOverlayRenderer")
                        ?.optJSONObject("content")?.optJSONObject("musicPlayButtonRenderer")
                        ?.optJSONObject("playNavigationEndpoint")
                )
            }
        if (!VIDEO_ID_REGEX.matches(id)) return null
        val flex = m.optJSONArray("flexColumns")
        val rawTitle = flex?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.let { extractText(it.opt("text")) }
            .orEmpty()
            .trim()
        if (!isValidPlaylistVideo(id, rawTitle)) return null
        val sub = flex?.optJSONObject(1)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.let { extractText(it.opt("text")) }
            .orEmpty()
            .trim()
        val thumb = pickThumbForWidth(
            m.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"),
            480
        ).ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }
        return ChannelVideoItem(
            id = id,
            title = rawTitle.ifBlank { "Video $id" },
            subtitle = sub,
            durationText = "",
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
        val contentsNode = root.optJSONObject("contents") ?: return
        val tabs = contentsNode.optJSONObject("twoColumnBrowseResultsRenderer")?.optJSONArray("tabs")
            ?: contentsNode.optJSONObject("singleColumnBrowseResultsRenderer")?.optJSONArray("tabs")
            ?: return
        for (t in 0 until tabs.length()) {
            val content = tabs.optJSONObject(t)?.optJSONObject("tabRenderer")?.optJSONObject("content") ?: continue
            val sectionList = content.optJSONObject("sectionListRenderer") ?: continue
            val sections = sectionList.optJSONArray("contents") ?: continue
            for (s in 0 until sections.length()) {
                val secObj = sections.optJSONObject(s) ?: continue
                val itemSec = secObj.optJSONObject("itemSectionRenderer")?.optJSONArray("contents")
                if (itemSec == null) {
                    if (out.isNotEmpty() && contHolder[0].isNullOrBlank()) {
                        extractContinuationToken(secObj)?.let { contHolder[0] = it }
                    }
                    continue
                }
                val beforeTracks = out.size
                for (c in 0 until itemSec.length()) {
                    val obj = itemSec.optJSONObject(c) ?: continue
                    val pvlObj = obj.optJSONObject("playlistVideoListRenderer")
                    val rgObj = obj.optJSONObject("richGridRenderer")
                    val mpsObj = obj.optJSONObject("musicPlaylistShelfRenderer")
                    when {
                        pvlObj != null -> {
                            pvlObj.optJSONArray("contents")?.let {
                                extractCollectionTracksArray(it, out, seen, contHolder, limit)
                            }
                            if (contHolder[0].isNullOrBlank()) {
                                extractContinuationsArrayToken(pvlObj.optJSONArray("continuations"))?.let {
                                    contHolder[0] = it
                                }
                            }
                        }
                        rgObj != null -> {
                            rgObj.optJSONArray("contents")?.let {
                                extractCollectionTracksArray(it, out, seen, contHolder, limit)
                            }
                            if (contHolder[0].isNullOrBlank()) {
                                extractContinuationsArrayToken(rgObj.optJSONArray("continuations"))?.let {
                                    contHolder[0] = it
                                }
                            }
                        }
                        mpsObj != null -> {
                            mpsObj.optJSONArray("contents")?.let {
                                extractCollectionTracksArray(it, out, seen, contHolder, limit)
                            }
                            if (contHolder[0].isNullOrBlank()) {
                                extractContinuationsArrayToken(mpsObj.optJSONArray("continuations"))?.let {
                                    contHolder[0] = it
                                }
                            }
                        }
                        else -> {
                            extractCollectionTracksArray(itemSec, out, seen, contHolder, limit)
                            break
                        }
                    }
                    if (out.size >= limit) return
                }
                // Si esta sección aportó pistas de la playlist, evitar que secciones de recomendaciones posteriores sobrescriban el token.
                if (out.size > beforeTracks && !contHolder[0].isNullOrBlank()) {
                    return
                }
            }
            if (contHolder[0].isNullOrBlank()) {
                extractContinuationsArrayToken(sectionList.optJSONArray("continuations"))?.let {
                    contHolder[0] = it
                }
            }
        }
    }

    private fun extractCollectionTracksArray(
        arr: JSONArray,
        out: MutableList<ChannelVideoItem>,
        seen: MutableSet<String>,
        contHolder: Array<String?>,
        limit: Int,
        depth: Int = 0
    ) {
        if (depth > 6) return
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.has("shelfRenderer")) continue

            val contTok = extractContinuationToken(obj)
            if (!contTok.isNullOrBlank()) {
                contHolder[0] = contTok
                continue
            }

            // Soportar contenedores anidados en respuestas de continuación (itemSectionRenderer, playlistVideoListRenderer, richGridRenderer, etc.)
            val nestedRenderer = obj.optJSONObject("playlistVideoListRenderer")
                ?: obj.optJSONObject("richGridRenderer")
                ?: obj.optJSONObject("musicPlaylistShelfRenderer")
                ?: obj.optJSONObject("itemSectionRenderer")
            if (nestedRenderer != null) {
                nestedRenderer.optJSONArray("contents")?.let {
                    extractCollectionTracksArray(it, out, seen, contHolder, limit, depth + 1)
                }
                if (contHolder[0].isNullOrBlank()) {
                    extractContinuationsArrayToken(nestedRenderer.optJSONArray("continuations"))?.let {
                        contHolder[0] = it
                    }
                }
                continue
            }

            if (out.size >= limit) continue
            val content = obj.optJSONObject("richItemRenderer")?.optJSONObject("content")
                ?: obj.optJSONObject("richSectionRenderer")?.optJSONObject("content")
                ?: obj

            val pvr = content.optJSONObject("playlistVideoRenderer")
                ?: content.optJSONObject("playlistPanelVideoRenderer")
                ?: content.optJSONObject("gridVideoRenderer")
                ?: content.optJSONObject("videoRenderer")
                ?: content.optJSONObject("compactVideoRenderer")
            if (pvr != null) {
                parseVideoRenderer(pvr, requirePlayablePlaylistItem = true)?.let { v ->
                    if (seen.add(v.id)) out.add(v)
                }
                continue
            }
            val lv = content.optJSONObject("lockupViewModel")
            if (lv != null) {
                parseVideoLockup(lv, requirePlayablePlaylistItem = true)?.let { v ->
                    if (seen.add(v.id)) out.add(v)
                }
                continue
            }
            val mrli = content.optJSONObject("musicResponsiveListItemRenderer")
            if (mrli != null) {
                parseMusicResponsiveListItem(mrli)?.let { v ->
                    if (seen.add(v.id)) out.add(v)
                }
                continue
            }
            val slv = content.optJSONObject("shortsLockupViewModel")
            if (slv != null) {
                val rwe = slv.optJSONObject("onTap")?.optJSONObject("innertubeCommand")?.optJSONObject("reelWatchEndpoint")
                val vid = rwe?.optString("videoId", "").orEmpty().trim()
                val rawA11y = slv.optString("accessibilityText", "")
                val title = rawA11y.substringBefore(",").trim().ifBlank { "Short" }
                if (isValidPlaylistVideo(vid, title) && seen.add(vid)) {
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
