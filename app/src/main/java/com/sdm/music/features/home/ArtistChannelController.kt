package com.sdm.music

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

class ArtistChannelController(
    private val context: Context,
    private val scope: LifecycleCoroutineScope,
    private val dp: (Int) -> Int,
    @Suppress("unused") private val getGlassDrawable: (Boolean) -> GradientDrawable,
    private val coverArtManager: CoverArtManager,
    private val statsManager: UsageStatsManager,
    private val hasCustomArtistCover: (String) -> Boolean,
    private val onEditArtistCover: (artistName: String, onUpdated: (Bitmap?) -> Unit) -> Unit,
    private val onPlayLocalTracks: (File, List<File>, String) -> Unit,
    private val onPlayYtQueue: (entries: List<YtEntry>, startIndex: Int, label: String) -> Unit,
    private val onDownloadPlaylistUrl: (String) -> Unit,
    private val onClosed: () -> Unit,
    private val getCurrentPlayingPath: () -> String? = { null },
    private val onDownloadTrack: (ytUrl: String, title: String) -> Unit = { _, _ -> },
    private val onAddTrackToQueue: (entry: YtEntry) -> Unit = {}
) {
    private val collectionCoverCache = ConcurrentHashMap<String, String>()
    private val bitmapCache = LruCache<String, Bitmap>(128)
    private val thumbSemaphore = Semaphore(4)
    private val avatarIndex by lazy { ArtistAvatarIndex(context) }

    private var rootOverlay: FrameLayout? = null
    private var waveBackground: WaveMeshGradientView? = null
    private var cavaBackground: AudioCavaBackgroundView? = null
    private var recyclerView: RecyclerView? = null
    private var activeTheme: ThemeColors? = null
    private var activeArtist: UsageStatsManager.ArtistStat? = null
    private var activeChannelUrlHint: String = ""
    private var activeAvatarHint: String = ""
    private var activeTopInsetPx: Int = 0

    private var channelHeader: ChannelHeaderInfo? = null
    private var channelTabs: List<ChannelTabMeta> = emptyList()
    private var activeTabKey: ChannelTabKey = ChannelTabKey.HOME
    private var isLocalTabSelected: Boolean = false
    private var activePayload: ChannelTabPayload? = null
    private var isInitialLoading: Boolean = false
    private var isTabLoading: Boolean = false
    private var isLoadingMorePage: Boolean = false
    private var errorMessage: String? = null

    private var isCollectionMode: Boolean = false
    private var activeCollectionDetail: ChannelCollectionDetail? = null
    private var isLoadingCollectionDetail: Boolean = false
    private var isLoadingMoreCollectionTracks: Boolean = false
    private var fallbackCollectionTitle: String = ""
    private var fallbackCollectionUrl: String = ""
    private var fallbackCollectionCover: String = ""

    private var channelLoadJob: Job? = null
    private var tabLoadJob: Job? = null
    private var nextPageJob: Job? = null
    private var collectionJob: Job? = null
    private var diffJob: Job? = null
    private var diffGeneration: Long = 0L

    private var adapterRef: ChannelAdapter? = null

    val overlayView: FrameLayout?
        get() = rootOverlay

    val isOpen: Boolean
        get() = rootOverlay != null

    fun open(
        hostContainer: FrameLayout,
        artist: UsageStatsManager.ArtistStat,
        theme: ThemeColors,
        topInsetPx: Int,
        channelUrlHint: String = "",
        avatarHint: String = ""
    ) {
        close(notifyHost = false)
        activeArtist = artist
        activeTheme = theme
        activeChannelUrlHint = channelUrlHint
        activeAvatarHint = avatarHint
        activeTopInsetPx = topInsetPx
        resetChannelState()

        val root = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            elevation = 18f
            isClickable = true
            isFocusable = true
            markSkipMonoTree()
        }

        val wave = WaveMeshGradientView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            this.theme = theme
        }
        waveBackground = wave
        root.addView(wave)

        val cava = AudioCavaBackgroundView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            this.theme = theme
        }
        cavaBackground = cava
        AudioSpectrumBus.addListener(cava)
        root.addView(cava)
        syncBackgroundAnimationMode()

        val rv = RecyclerView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply { setMargins(0, 0, 0, dp(164)) }
            layoutManager = LinearLayoutManager(context)
            clipToPadding = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(20))
            setPadding(dp(16), topInsetPx + dp(8), dp(16), dp(20))
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
            setHasFixedSize(false)
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0) return
                    val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return
                    val total = lm.itemCount
                    if (total == 0) return
                    val lastVisible = lm.findLastVisibleItemPosition()
                    if (lastVisible >= total - 5) {
                        maybeLoadNextPage()
                    }
                }
            })
        }
        recyclerView = rv
        root.addView(rv)

        rootOverlay = root
        hostContainer.addView(root)

        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        val focused = (context as? Activity)?.currentFocus
        if (focused != null) {
            focused.clearFocus()
            imm?.hideSoftInputFromWindow(focused.windowToken, 0)
        } else {
            imm?.hideSoftInputFromWindow(hostContainer.windowToken, 0)
        }

        isInitialLoading = true
        rebuildRows()

        channelLoadJob = scope.launch {
            val init = YouTubeInnerTubeClient.openChannelInitial(
                channelQuery = artist.artistName,
                channelUrlHint = channelUrlHint,
                avatarHint = avatarHint
            )
            if (activeArtist?.artistName != artist.artistName || rootOverlay == null) return@launch

            isInitialLoading = false
            if (init == null) {
                if (artist.tracks.isNotEmpty()) {
                    isLocalTabSelected = true
                    errorMessage = "Mostrando pistas locales de ${artist.artistName}"
                } else {
                    errorMessage = "No se pudo cargar este canal en YouTube"
                }
                rebuildRows()
                return@launch
            }

            channelHeader = init.header
            channelTabs = init.tabs
            activeTabKey = init.initialTabKey
            activePayload = init.initialPayload
            isLocalTabSelected = false
            errorMessage = null

            val artistKey = statsManager.normalizeArtistKey(artist.artistName)
            if (init.header.avatarUrl.isNotBlank()) {
                avatarIndex.put(artistKey, init.header.avatarUrl)
            }
            if (!isCollectionMode) {
                rebuildRows()
            }
        }
    }

    private fun resetChannelState() {
        channelHeader = null
        channelTabs = emptyList()
        activeTabKey = ChannelTabKey.HOME
        isLocalTabSelected = false
        activePayload = null
        isInitialLoading = false
        isTabLoading = false
        isLoadingMorePage = false
        errorMessage = null
        isCollectionMode = false
        activeCollectionDetail = null
        isLoadingCollectionDetail = false
        isLoadingMoreCollectionTracks = false
        fallbackCollectionTitle = ""
        fallbackCollectionUrl = ""
        fallbackCollectionCover = ""
    }

    fun updateTopInset(topInsetPx: Int) {
        if (activeTopInsetPx == topInsetPx) return
        activeTopInsetPx = topInsetPx
        recyclerView?.setPadding(dp(16), topInsetPx + dp(8), dp(16), dp(20))
    }

    fun applyTheme(theme: ThemeColors) {
        activeTheme = theme
        waveBackground?.theme = theme
        cavaBackground?.theme = theme
        syncBackgroundAnimationMode()
        val rv = recyclerView ?: return
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i) ?: continue
            val vh = rv.getChildViewHolder(child)
            if (vh is ThemeBindableVH) {
                vh.applyThemeColors(theme)
            }
        }
    }

    fun syncBackgroundAnimationMode() {
        val mode = RellyAppearanceConfig.backgroundAnimationMode
        waveBackground?.let { w ->
            w.visibility = if (mode == BackgroundAnimationMode.CAVA) View.GONE else View.VISIBLE
            w.animationsEnabled = (mode == BackgroundAnimationMode.WAVES)
        }
        cavaBackground?.visibility = if (mode == BackgroundAnimationMode.CAVA) View.VISIBLE else View.GONE
    }

    fun refreshPlayingHighlight() {
        val t = activeTheme ?: return
        applyTheme(t)
    }

    fun handleBackPressed(): Boolean {
        if (rootOverlay == null) return false
        if (isCollectionMode) {
            collectionJob?.cancel()
            nextPageJob?.cancel()
            isCollectionMode = false
            isLoadingCollectionDetail = false
            isLoadingMoreCollectionTracks = false
            activeCollectionDetail = null
            recyclerView?.scrollToPosition(0)
            rebuildRows()
            return true
        }
        close(notifyHost = true)
        return true
    }

    fun close(notifyHost: Boolean = true) {
        channelLoadJob?.cancel()
        tabLoadJob?.cancel()
        nextPageJob?.cancel()
        collectionJob?.cancel()
        diffJob?.cancel()
        diffGeneration++
        channelLoadJob = null
        tabLoadJob = null
        nextPageJob = null
        collectionJob = null
        diffJob = null
        rootOverlay?.let { ov ->
            (ov.parent as? ViewGroup)?.removeView(ov)
        }
        rootOverlay = null
        waveBackground = null
        cavaBackground?.let { AudioSpectrumBus.removeListener(it) }
        cavaBackground = null
        recyclerView = null
        adapterRef = null
        activeArtist = null
        resetChannelState()
        if (notifyHost) {
            onClosed()
        }
    }

    fun bindChannelAvatarInStrip(artistName: String, avatarView: ImageView, fallbackTrack: File?, sizePx: Int) {
        val key = statsManager.normalizeArtistKey(artistName)
        if (!hasCustomArtistCover(artistName)) {
            avatarIndex.get(key)?.let { url ->
                loadImageAsync(url, avatarView, targetMaxPx = 240)
                return
            }
        }
        scope.launch {
            val url = YouTubeInnerTubeClient.resolveChannelAvatarQuick(artistName)
            if (!url.isNullOrBlank()) {
                avatarIndex.put(key, url)
                if (!hasCustomArtistCover(artistName)) {
                    loadImageAsync(url, avatarView, targetMaxPx = 240)
                }
            } else if (fallbackTrack != null) {
                coverArtManager.bindArtistCover(artistName, fallbackTrack, avatarView, sizePx)
            }
        }
    }

    private fun selectTab(tabMeta: ChannelTabMeta) {
        val header = channelHeader ?: return
        if (!isLocalTabSelected && activeTabKey == tabMeta.key && activePayload != null) return

        tabLoadJob?.cancel()
        nextPageJob?.cancel()
        isLoadingMorePage = false
        isLocalTabSelected = false
        activeTabKey = tabMeta.key

        val sortKey = if (tabMeta.key == ChannelTabKey.VIDEOS || tabMeta.key == ChannelTabKey.STREAMS) "latest" else "default"
        val cached = YouTubeInnerTubeClient.getCachedTab(header.channelId, tabMeta.key, sortKey)
        if (cached != null) {
            isTabLoading = false
            activePayload = cached
            rebuildRows()
            return
        }

        isTabLoading = true
        activePayload = null
        rebuildRows()

        tabLoadJob = scope.launch {
            val loaded = YouTubeInnerTubeClient.loadChannelTab(
                channelId = header.channelId,
                tabKey = tabMeta.key,
                params = tabMeta.params
            )
            if (activeTabKey != tabMeta.key || isLocalTabSelected || channelHeader?.channelId != header.channelId) {
                return@launch
            }
            isTabLoading = false
            activePayload = loaded ?: ChannelTabPayload(tabMeta.key, sortKey)
            rebuildRows()
        }
    }

    private fun selectLocalTab() {
        tabLoadJob?.cancel()
        nextPageJob?.cancel()
        isLoadingMorePage = false
        isTabLoading = false
        isLocalTabSelected = true
        rebuildRows()
    }

    private fun selectSortChip(chip: ChannelSortChip) {
        val header = channelHeader ?: return
        val current = activePayload ?: return
        if (chip.selected || current.sortKey == chip.key) return

        tabLoadJob?.cancel()
        nextPageJob?.cancel()
        isLoadingMorePage = false

        val cached = YouTubeInnerTubeClient.getCachedTab(header.channelId, current.tabKey, chip.key)
        if (cached != null) {
            isTabLoading = false
            activePayload = cached
            rebuildRows()
            return
        }

        isTabLoading = true
        // Actualizamos visualmente la píldora seleccionada al instante mientras carga
        activePayload = current.copy(
            sortKey = chip.key,
            sortChips = current.sortChips.map { it.copy(selected = it.key == chip.key) },
            videos = emptyList(),
            continuationToken = null
        )
        rebuildRows()

        tabLoadJob = scope.launch {
            val loaded = YouTubeInnerTubeClient.loadVideosSortChip(
                channelId = header.channelId,
                tabKey = current.tabKey,
                chip = chip
            )
            if (isLocalTabSelected || channelHeader?.channelId != header.channelId) return@launch
            isTabLoading = false
            if (loaded != null) {
                activePayload = loaded
            }
            rebuildRows()
        }
    }

    private fun maybeLoadNextPage() {
        if (isCollectionMode) {
            val detail = activeCollectionDetail ?: return
            if (isLoadingMoreCollectionTracks || detail.continuationToken.isNullOrBlank()) return
            isLoadingMoreCollectionTracks = true
            rebuildRows(preserveScroll = true)
            nextPageJob = scope.launch {
                val updated = YouTubeInnerTubeClient.loadNextCollectionTracksPage(detail)
                if (!isCollectionMode || activeCollectionDetail?.id != detail.id) return@launch
                isLoadingMoreCollectionTracks = false
                if (updated != null) {
                    activeCollectionDetail = updated
                }
                rebuildRows(preserveScroll = true)
            }
            return
        }

        if (isLocalTabSelected || isTabLoading || isInitialLoading || isLoadingMorePage) return
        val header = channelHeader ?: return
        val current = activePayload ?: return
        if (current.continuationToken.isNullOrBlank()) return

        isLoadingMorePage = true
        rebuildRows(preserveScroll = true)

        nextPageJob = scope.launch {
            val updated = YouTubeInnerTubeClient.loadNextTabPage(header.channelId, current)
            if (channelHeader?.channelId != header.channelId ||
                activeTabKey != current.tabKey ||
                activePayload?.sortKey != current.sortKey ||
                isLocalTabSelected
            ) {
                return@launch
            }
            isLoadingMorePage = false
            if (updated != null) {
                activePayload = updated
            }
            rebuildRows(preserveScroll = true)
        }
    }

    private fun openCollectionDetail(id: String, title: String, initialCover: String, playlistUrl: String) {
        collectionJob?.cancel()
        nextPageJob?.cancel()
        isCollectionMode = true
        isLoadingMoreCollectionTracks = false
        isLoadingCollectionDetail = true
        activeCollectionDetail = null
        fallbackCollectionTitle = title
        fallbackCollectionUrl = playlistUrl
        fallbackCollectionCover = collectionCoverCache[id].orEmpty().ifBlank { initialCover }

        recyclerView?.scrollToPosition(0)
        rebuildRows()

        collectionJob = scope.launch {
            val fetchedDetail = YouTubeInnerTubeClient.fetchChannelCollectionDetail(
                playlistIdOrUrl = playlistUrl.ifBlank { id },
                titleHint = title,
                coverHint = fallbackCollectionCover
            )
            if (!isCollectionMode) return@launch
            isLoadingCollectionDetail = false
            val initialDetail: ChannelCollectionDetail = fetchedDetail ?: run {
                rebuildRows()
                return@launch
            }

            activeCollectionDetail = initialDetail
            if (initialDetail.coverUrl.isNotBlank()) {
                collectionCoverCache[initialDetail.id] = initialDetail.coverUrl
            }

            val hasMore = !initialDetail.continuationToken.isNullOrBlank()
            isLoadingMoreCollectionTracks = hasMore
            rebuildRows()

            if (!hasMore) return@launch

            var current: ChannelCollectionDetail = initialDetail
            val visitedTokens = HashSet<String>()
            var pages = current.continuationPagesLoaded
            while (
                isCollectionMode &&
                activeCollectionDetail?.id == initialDetail.id &&
                !current.continuationToken.isNullOrBlank() &&
                pages < YouTubeInnerTubeClient.MAX_PLAYLIST_PAGES &&
                current.tracks.size < YouTubeInnerTubeClient.MAX_PLAYLIST_TRACKS
            ) {
                val tok = current.continuationToken ?: break
                if (!visitedTokens.add(tok)) break
                val updated = YouTubeInnerTubeClient.loadNextCollectionTracksPage(current) ?: break
                pages++
                if (!isCollectionMode || activeCollectionDetail?.id != initialDetail.id) return@launch
                current = updated
                var idleWaits = 0
                while (recyclerView?.scrollState == RecyclerView.SCROLL_STATE_DRAGGING && idleWaits < 3) {
                    delay(50L)
                    idleWaits++
                }
                if (!isCollectionMode || activeCollectionDetail?.id != initialDetail.id) return@launch
                activeCollectionDetail = current
                rebuildRows(preserveScroll = true)
            }
            if (isCollectionMode && activeCollectionDetail?.id == initialDetail.id) {
                isLoadingMoreCollectionTracks = false
                rebuildRows(preserveScroll = true)
            }
        }
    }

    private fun playChannelVideosQueue(videos: List<ChannelVideoItem>, startIndex: Int, label: String) {
        if (videos.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, videos.lastIndex)
        val entries = videos.map {
            mapOf(
                "id" to it.id,
                "title" to it.title,
                "thumbnail" to it.thumbnailUrl,
                "url" to it.url
            )
        }
        onPlayYtQueue(entries, safeIdx, label)
    }

    private fun showVideoOptionsDialog(video: ChannelVideoItem, queueSource: List<ChannelVideoItem>, idxInQueue: Int, label: String) {
        val activity = context as? Activity ?: return
        val t = activeTheme ?: return
        val items = listOf(
            "Reproducir ahora",
            "Reproducir y seguir en cola",
            "Descargar canción",
            "Agregar a la cola"
        )
        showM3ExpressiveItemsDialog(
            activity = activity,
            t = t,
            dp = dp,
            title = video.title,
            items = items
        ) { selected ->
            when (selected) {
                0 -> playChannelVideosQueue(listOf(video), 0, label)
                1 -> playChannelVideosQueue(queueSource, idxInQueue, label)
                2 -> onDownloadTrack(video.url, video.title)
                3 -> onAddTrackToQueue(
                    mapOf(
                        "id" to video.id,
                        "title" to video.title,
                        "thumbnail" to video.thumbnailUrl,
                        "url" to video.url
                    )
                )
            }
        }
    }

    private fun showCollectionOptionsDialog(col: ChannelCollectionItem) {
        val activity = context as? Activity ?: return
        val t = activeTheme ?: return
        val noun = if (col.isRelease) "lanzamiento" else "playlist"
        val items = listOf(
            "Abrir $noun",
            "Reproducir todo",
            "Descargar $noun completo"
        )
        showM3ExpressiveItemsDialog(
            activity = activity,
            t = t,
            dp = dp,
            title = col.title,
            items = items
        ) { selected ->
            when (selected) {
                0 -> openCollectionDetail(col.id, col.title, col.thumbnailUrl, col.playlistUrl)
                1 -> scope.launch {
                    Toast.makeText(activity, "Cargando playlist completa...", Toast.LENGTH_SHORT).show()
                    val detail = YouTubeInnerTubeClient.fetchChannelCollectionDetailFull(
                        col.playlistUrl,
                        col.title,
                        col.thumbnailUrl
                    )
                    if (detail != null && detail.tracks.isNotEmpty()) {
                        playChannelVideosQueue(detail.tracks, 0, detail.title)
                    } else {
                        openCollectionDetail(col.id, col.title, col.thumbnailUrl, col.playlistUrl)
                    }
                }
                2 -> onDownloadPlaylistUrl(col.playlistUrl)
            }
        }
    }

    private fun rebuildRows(@Suppress("UNUSED_PARAMETER") preserveScroll: Boolean = false) {
        val rv = recyclerView ?: return
        val t = activeTheme ?: return
        val rows = buildDisplayRows()
        val adapter = adapterRef
        if (adapter == null) {
            val newAdapter = ChannelAdapter(rows, t)
            adapterRef = newAdapter
            rv.adapter = newAdapter
        } else {
            adapter.submit(rows, t)
        }
    }

    private fun buildDisplayRows(): List<ChannelRow> {
        val artist = activeArtist ?: return emptyList()
        val items = mutableListOf<ChannelRow>()

        if (isCollectionMode) {
            val detail = activeCollectionDetail
            val title = detail?.title?.ifBlank { fallbackCollectionTitle } ?: fallbackCollectionTitle
            val cover = detail?.coverUrl.orEmpty().ifBlank { fallbackCollectionCover }
            val plUrl = detail?.playlistUrl.orEmpty().ifBlank { fallbackCollectionUrl }
            val tracks = detail?.tracks.orEmpty()
            val artistName = channelHeader?.title ?: artist.artistName
            val subtitle = if (isLoadingCollectionDetail) {
                "$artistName · Cargando canciones..."
            } else {
                listOf(artistName, detail?.subtitle.orEmpty().ifBlank { "${tracks.size} canciones" })
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            }
            items.add(
                ChannelRow.CollectionHero(
                    collectionId = detail?.id ?: fallbackCollectionUrl,
                    title = title,
                    subtitle = subtitle,
                    coverUrl = cover,
                    playlistUrl = plUrl,
                    isLoading = isLoadingCollectionDetail,
                    trackCount = tracks.size,
                    hasContinuation = !detail?.continuationToken.isNullOrBlank()
                )
            )
            if (isLoadingCollectionDetail) {
                items.add(ChannelRow.StatusRow("Cargando canciones..."))
            } else if (tracks.isEmpty()) {
                items.add(ChannelRow.StatusRow("No se encontraron canciones en esta lista"))
            } else {
                tracks.forEachIndexed { idx, track ->
                    items.add(ChannelRow.CollectionTrack(track, idx, tracks.size))
                }
                if (isLoadingMoreCollectionTracks) {
                    items.add(ChannelRow.PaginationLoading)
                }
            }
            return items
        }

        items.add(
            ChannelRow.ChannelHero(
                header = channelHeader,
                artistName = artist.artistName,
                localTrackCount = artist.tracks.size,
                tabCount = channelTabs.size,
                activeTabKey = activeTabKey,
                isLocalTab = isLocalTabSelected,
                sortKey = activePayload?.sortKey.orEmpty(),
                sortChipCount = activePayload?.sortChips?.size ?: 0
            )
        )

        if (isInitialLoading && channelHeader == null) {
            items.add(ChannelRow.StatusRow("Cargando canal..."))
            return items
        }

        errorMessage?.let { msg ->
            if (!isLocalTabSelected || artist.tracks.isEmpty()) {
                items.add(ChannelRow.StatusRow(msg))
                return items
            }
        }

        if (isLocalTabSelected) {
            items.add(ChannelRow.SectionHeader("En este dispositivo (${artist.tracks.size})"))
            artist.tracks.forEachIndexed { idx, file ->
                items.add(ChannelRow.LocalTrack(file, idx, artist.tracks.size))
            }
            return items
        }

        if (isTabLoading) {
            items.add(ChannelRow.StatusRow("Cargando ${activeTabKey.displayLabel.lowercase()}..."))
            return items
        }

        val payload = activePayload ?: return items
        when (payload.tabKey) {
            ChannelTabKey.HOME -> {
                payload.featuredVideo?.let { fav ->
                    items.add(ChannelRow.SectionHeader("Video destacado"))
                    items.add(ChannelRow.FeaturedVideo(fav))
                }
                if (payload.homeShelves.isEmpty() && payload.featuredVideo == null) {
                    items.add(ChannelRow.StatusRow("Sin secciones destacadas en Inicio"))
                } else {
                    payload.homeShelves.forEach { shelf ->
                        items.add(ChannelRow.HomeShelf(shelf))
                    }
                }
            }
            ChannelTabKey.VIDEOS, ChannelTabKey.STREAMS -> {
                if (payload.videos.isEmpty()) {
                    items.add(ChannelRow.StatusRow("Este canal no tiene videos públicos"))
                } else {
                    payload.videos.forEachIndexed { idx, v ->
                        items.add(ChannelRow.VideoItem(v, idx, payload.videos.size))
                    }
                    if (isLoadingMorePage) {
                        items.add(ChannelRow.PaginationLoading)
                    }
                }
            }
            ChannelTabKey.RELEASES -> {
                if (payload.collections.isEmpty()) {
                    items.add(ChannelRow.StatusRow("Sin lanzamientos disponibles"))
                } else {
                    val pairs = payload.collections.chunked(2)
                    pairs.forEach { pair ->
                        items.add(ChannelRow.ReleasePair(pair[0], pair.getOrNull(1)))
                    }
                    if (isLoadingMorePage) {
                        items.add(ChannelRow.PaginationLoading)
                    }
                }
            }
            ChannelTabKey.PLAYLISTS -> {
                if (payload.collections.isEmpty()) {
                    items.add(ChannelRow.StatusRow("Este canal no tiene playlists públicas"))
                } else {
                    payload.collections.forEachIndexed { idx, pl ->
                        items.add(ChannelRow.PlaylistItem(pl, idx, payload.collections.size))
                    }
                    if (isLoadingMorePage) {
                        items.add(ChannelRow.PaginationLoading)
                    }
                }
            }
        }
        return items
    }

    // ---- Modelos de filas ----

    private sealed class ChannelRow {
        data class ChannelHero(
            val header: ChannelHeaderInfo?,
            val artistName: String,
            val localTrackCount: Int,
            val tabCount: Int,
            val activeTabKey: ChannelTabKey,
            val isLocalTab: Boolean,
            val sortKey: String,
            val sortChipCount: Int
        ) : ChannelRow()

        data class CollectionHero(
            val collectionId: String,
            val title: String,
            val subtitle: String,
            val coverUrl: String,
            val playlistUrl: String,
            val isLoading: Boolean,
            val trackCount: Int,
            val hasContinuation: Boolean
        ) : ChannelRow()

        data class SectionHeader(val text: String) : ChannelRow()
        data class FeaturedVideo(val video: ChannelVideoItem) : ChannelRow()
        data class HomeShelf(val shelf: ChannelHomeShelf) : ChannelRow()
        data class VideoItem(val video: ChannelVideoItem, val index: Int, val count: Int) : ChannelRow()
        data class ReleasePair(val left: ChannelCollectionItem, val right: ChannelCollectionItem?) : ChannelRow()
        data class PlaylistItem(val collection: ChannelCollectionItem, val index: Int, val count: Int) : ChannelRow()
        data class LocalTrack(val file: File, val index: Int, val count: Int) : ChannelRow()
        data class CollectionTrack(val video: ChannelVideoItem, val index: Int, val count: Int) : ChannelRow()
        data class StatusRow(val message: String) : ChannelRow()
        object PaginationLoading : ChannelRow()
    }

    private interface ThemeBindableVH {
        fun applyThemeColors(t: ThemeColors)
    }

    private class SquareImageView(context: Context) : ImageView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            if (w > 0) setMeasuredDimension(w, w) else super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private inner class ChannelAdapter(
        private var rows: List<ChannelRow>,
        private var theme: ThemeColors
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private val PAYLOAD_COLLECTION_SUBTITLE = "COLLECTION_SUBTITLE"
        private val TYPE_CHANNEL_HERO = 0
        private val TYPE_COLLECTION_HERO = 1
        private val TYPE_SECTION_HEADER = 2
        private val TYPE_FEATURED_VIDEO = 3
        private val TYPE_HOME_SHELF = 4
        private val TYPE_VIDEO_ITEM = 5
        private val TYPE_RELEASE_PAIR = 6
        private val TYPE_PLAYLIST_ITEM = 7
        private val TYPE_LOCAL_TRACK = 8
        private val TYPE_COLLECTION_TRACK = 9
        private val TYPE_STATUS = 10
        private val TYPE_PAGINATION = 11

        private fun createDiffCallback(
            oldList: List<ChannelRow>,
            newList: List<ChannelRow>,
            oldTheme: ThemeColors,
            newTheme: ThemeColors
        ): DiffUtil.Callback = object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldList.size
            override fun getNewListSize(): Int = newList.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val o = oldList[oldItemPosition]
                val n = newList[newItemPosition]
                return when {
                    o is ChannelRow.ChannelHero && n is ChannelRow.ChannelHero -> true
                    o is ChannelRow.CollectionHero && n is ChannelRow.CollectionHero -> o.collectionId == n.collectionId
                    o is ChannelRow.SectionHeader && n is ChannelRow.SectionHeader -> o.text == n.text
                    o is ChannelRow.FeaturedVideo && n is ChannelRow.FeaturedVideo -> o.video.id == n.video.id
                    o is ChannelRow.HomeShelf && n is ChannelRow.HomeShelf ->
                        o.shelf.title == n.shelf.title && o.shelf.playlistId == n.shelf.playlistId
                    o is ChannelRow.VideoItem && n is ChannelRow.VideoItem -> o.video.id == n.video.id
                    o is ChannelRow.ReleasePair && n is ChannelRow.ReleasePair ->
                        o.left.id == n.left.id && o.right?.id == n.right?.id
                    o is ChannelRow.PlaylistItem && n is ChannelRow.PlaylistItem -> o.collection.id == n.collection.id
                    o is ChannelRow.LocalTrack && n is ChannelRow.LocalTrack -> o.file.absolutePath == n.file.absolutePath
                    o is ChannelRow.CollectionTrack && n is ChannelRow.CollectionTrack -> o.video.id == n.video.id
                    o is ChannelRow.StatusRow && n is ChannelRow.StatusRow -> true
                    o is ChannelRow.PaginationLoading && n is ChannelRow.PaginationLoading -> true
                    else -> false
                }
            }

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                if (oldTheme != newTheme) return false
                val o = oldList[oldItemPosition]
                val n = newList[newItemPosition]
                return when {
                    o is ChannelRow.VideoItem && n is ChannelRow.VideoItem ->
                        o.video == n.video &&
                            o.index == n.index &&
                            (o.index == 0) == (n.index == 0) &&
                            (o.index == o.count - 1) == (n.index == n.count - 1)
                    o is ChannelRow.CollectionTrack && n is ChannelRow.CollectionTrack ->
                        o.video == n.video &&
                            o.index == n.index &&
                            (o.index == 0) == (n.index == 0) &&
                            (o.index == o.count - 1) == (n.index == n.count - 1)
                    o is ChannelRow.PlaylistItem && n is ChannelRow.PlaylistItem ->
                        o.collection == n.collection &&
                            o.index == n.index &&
                            (o.index == 0) == (n.index == 0) &&
                            (o.index == o.count - 1) == (n.index == n.count - 1)
                    o is ChannelRow.LocalTrack && n is ChannelRow.LocalTrack ->
                        o.file.absolutePath == n.file.absolutePath &&
                            o.index == n.index &&
                            (o.index == 0) == (n.index == 0) &&
                            (o.index == o.count - 1) == (n.index == n.count - 1)
                    else -> o == n
                }
            }

            override fun getChangePayload(oldItemPosition: Int, newItemPosition: Int): Any? {
                if (oldTheme != newTheme) return null
                val o = oldList[oldItemPosition]
                val n = newList[newItemPosition]
                if (o is ChannelRow.CollectionHero && n is ChannelRow.CollectionHero &&
                    o.title == n.title &&
                    o.coverUrl == n.coverUrl &&
                    o.playlistUrl == n.playlistUrl &&
                    o.isLoading == n.isLoading
                ) {
                    return PAYLOAD_COLLECTION_SUBTITLE
                }
                return null
            }
        }

        fun submit(newRows: List<ChannelRow>, newTheme: ThemeColors) {
            diffJob?.cancel()
            val gen = ++diffGeneration
            val oldRows = rows
            val oldTheme = theme

            if (oldRows.size + newRows.size <= 80) {
                val result = DiffUtil.calculateDiff(createDiffCallback(oldRows, newRows, oldTheme, newTheme), false)
                rows = newRows
                theme = newTheme
                result.dispatchUpdatesTo(this)
                return
            }

            diffJob = scope.launch(Dispatchers.Default) {
                val result = DiffUtil.calculateDiff(createDiffCallback(oldRows, newRows, oldTheme, newTheme), false)
                withContext(Dispatchers.Main) {
                    if (gen != diffGeneration || adapterRef !== this@ChannelAdapter || rootOverlay == null) {
                        return@withContext
                    }
                    rows = newRows
                    theme = newTheme
                    result.dispatchUpdatesTo(this@ChannelAdapter)
                }
            }
        }

        override fun getItemCount(): Int = rows.size

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is ChannelRow.ChannelHero -> TYPE_CHANNEL_HERO
            is ChannelRow.CollectionHero -> TYPE_COLLECTION_HERO
            is ChannelRow.SectionHeader -> TYPE_SECTION_HEADER
            is ChannelRow.FeaturedVideo -> TYPE_FEATURED_VIDEO
            is ChannelRow.HomeShelf -> TYPE_HOME_SHELF
            is ChannelRow.VideoItem -> TYPE_VIDEO_ITEM
            is ChannelRow.ReleasePair -> TYPE_RELEASE_PAIR
            is ChannelRow.PlaylistItem -> TYPE_PLAYLIST_ITEM
            is ChannelRow.LocalTrack -> TYPE_LOCAL_TRACK
            is ChannelRow.CollectionTrack -> TYPE_COLLECTION_TRACK
            is ChannelRow.StatusRow -> TYPE_STATUS
            is ChannelRow.PaginationLoading -> TYPE_PAGINATION
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder = when (viewType) {
            TYPE_CHANNEL_HERO -> createChannelHeroVH()
            TYPE_COLLECTION_HERO -> createCollectionHeroVH()
            TYPE_SECTION_HEADER -> SectionHeaderVH(
                TextView(context).apply {
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(4), dp(14), dp(4), dp(6))
                }
            )
            TYPE_FEATURED_VIDEO -> createFeaturedVideoVH()
            TYPE_HOME_SHELF -> createHomeShelfVH()
            TYPE_VIDEO_ITEM -> createVideoRowVH(showNumber = false)
            TYPE_RELEASE_PAIR -> createReleasePairVH()
            TYPE_PLAYLIST_ITEM -> createPlaylistItemVH()
            TYPE_LOCAL_TRACK -> createLocalTrackVH()
            TYPE_COLLECTION_TRACK -> createVideoRowVH(showNumber = true)
            TYPE_STATUS -> createStatusVH()
            else -> createPaginationVH()
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
            val row = rows[position]
            if (row is ChannelRow.CollectionHero && payloads.contains(PAYLOAD_COLLECTION_SUBTITLE)) {
                (holder as CollectionHeroVH).bindSubtitleOnly(row)
                return
            }
            super.onBindViewHolder(holder, position, payloads)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is ChannelRow.ChannelHero -> (holder as ChannelHeroVH).bind(theme)
                is ChannelRow.CollectionHero -> (holder as CollectionHeroVH).bind(row, theme)
                is ChannelRow.SectionHeader -> (holder as SectionHeaderVH).bind(row.text, theme)
                is ChannelRow.FeaturedVideo -> (holder as FeaturedVideoVH).bind(row.video, theme)
                is ChannelRow.HomeShelf -> (holder as HomeShelfVH).bind(row.shelf, theme)
                is ChannelRow.VideoItem -> (holder as VideoRowVH).bindChannelVideo(row.video, row.index, row.count, theme)
                is ChannelRow.ReleasePair -> (holder as ReleasePairVH).bind(row.left, row.right, theme)
                is ChannelRow.PlaylistItem -> (holder as PlaylistItemVH).bind(row.collection, row.index, row.count, theme)
                is ChannelRow.LocalTrack -> (holder as LocalTrackVH).bind(row.file, row.index, row.count, theme)
                is ChannelRow.CollectionTrack -> (holder as VideoRowVH).bindCollectionTrack(row.video, row.index, row.count, theme)
                is ChannelRow.StatusRow -> (holder as StatusVH).bind(row.message, theme)
                is ChannelRow.PaginationLoading -> (holder as PaginationVH).bind(theme)
            }
        }

        // ---- Creación de ViewHolders ----

        private fun createChannelHeroVH(): ChannelHeroVH {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(4)) }
            }

            val topBar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(10)) }
            }

            val backBtn = TextView(context).apply {
                tag = "ch_back_btn"
                text = "← Volver"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(14), dp(8), dp(14), dp(8))
                attachElasticPressFeedback(0.94f)
            }
            val verifiedBadge = TextView(context).apply {
                tag = "ch_verified_badge"
                text = "Artista oficial"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), dp(5), dp(10), dp(5))
                visibility = View.GONE
            }
            topBar.addView(backBtn)
            topBar.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 0, 1f) })
            topBar.addView(verifiedBadge)
            box.addView(topBar)

            val bannerImg = ImageView(context).apply {
                tag = "ch_banner_img"
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(92)
                ).apply { setMargins(0, 0, 0, dp(12)) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.rounded(dp(20).toFloat())
                visibility = View.GONE
            }
            box.addView(bannerImg)

            val idRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(2), dp(4), dp(10))
            }

            val avatarImg = ImageView(context).apply {
                tag = "ch_avatar_img"
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(14) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.oval
                attachElasticPressFeedback(0.92f)
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleTv = TextView(context).apply {
                tag = "ch_title_tv"
                textSize = 21f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            val metaTv = TextView(context).apply {
                tag = "ch_meta_tv"
                textSize = 12.5f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            }
            textCol.addView(titleTv)
            textCol.addView(metaTv)

            idRow.addView(avatarImg)
            idRow.addView(textCol)
            box.addView(idRow)

            // Barra de pestañas reales del canal (Inicio, Videos, Lanzamientos, Playlists)
            val tabsScroll = HorizontalScrollView(context).apply {
                tag = "ch_tabs_scroll"
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(2), 0, dp(8)) }
            }
            val tabsRow = LinearLayout(context).apply {
                tag = "ch_tabs_row"
                orientation = LinearLayout.HORIZONTAL
            }
            tabsScroll.addView(tabsRow)
            box.addView(tabsScroll)

            // Chips rápidos de ordenamiento para Videos (Más recientes / Populares / Más antiguos)
            val sortScroll = HorizontalScrollView(context).apply {
                tag = "ch_sort_scroll"
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(6)) }
            }
            val sortRow = LinearLayout(context).apply {
                tag = "ch_sort_row"
                orientation = LinearLayout.HORIZONTAL
            }
            sortScroll.addView(sortRow)
            box.addView(sortScroll)

            return ChannelHeroVH(box)
        }

        private fun createCollectionHeroVH(): CollectionHeroVH {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(8)) }
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(12)) }
            }
            val backBtn = TextView(context).apply {
                tag = "pl_back_btn"
                text = "← Volver al canal"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(14), dp(8), dp(14), dp(8))
                attachElasticPressFeedback(0.94f)
            }
            topRow.addView(backBtn)
            box.addView(topRow)

            val heroCard = LinearLayout(context).apply {
                tag = "pl_hero_card"
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }

            val infoRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(12)) }
            }

            val coverImg = ImageView(context).apply {
                tag = "pl_cover_img"
                layoutParams = LinearLayout.LayoutParams(dp(92), dp(92)).apply { marginEnd = dp(14) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.rounded(dp(16).toFloat())
            }
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleTv = TextView(context).apply {
                tag = "pl_title_tv"
                textSize = 18.5f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            val subTv = TextView(context).apply {
                tag = "pl_sub_tv"
                textSize = 12.5f
                setPadding(0, dp(4), 0, 0)
            }
            textCol.addView(titleTv)
            textCol.addView(subTv)
            infoRow.addView(coverImg)
            infoRow.addView(textCol)
            heroCard.addView(infoRow)

            val actionsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val playBtn = TextView(context).apply {
                tag = "pl_play_btn"
                text = "▶ Reproducir todo"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
                attachElasticPressFeedback(0.95f)
            }
            val downloadBtn = TextView(context).apply {
                tag = "pl_download_btn"
                text = "↓ Descargar todo"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                attachElasticPressFeedback(0.95f)
            }
            actionsRow.addView(playBtn)
            actionsRow.addView(downloadBtn)
            heroCard.addView(actionsRow)

            box.addView(heroCard)
            return CollectionHeroVH(box)
        }

        private fun createFeaturedVideoVH(): FeaturedVideoVH {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(10), dp(10))
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(2), 0, dp(6)) }
                attachElasticPressFeedback(0.98f)
            }

            val thumb = ImageView(context).apply {
                tag = "fv_thumb"
                layoutParams = LinearLayout.LayoutParams(dp(136), dp(76)).apply { marginEnd = dp(12) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.rounded(dp(14).toFloat())
            }
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
            }
            val title = TextView(context).apply {
                tag = "fv_title"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            val sub = TextView(context).apply {
                tag = "fv_sub"
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            }
            col.addView(title)
            col.addView(sub)

            val moreBtn = TextView(context).apply {
                tag = "fv_more"
                text = "⋮"
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                attachElasticPressFeedback(0.88f)
            }

            row.addView(thumb)
            row.addView(col)
            row.addView(moreBtn)
            return FeaturedVideoVH(row)
        }

        private fun createHomeShelfVH(): HomeShelfVH {
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(10), 0, dp(6)) }
            }
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), 0, dp(4), dp(8))
            }
            val title = TextView(context).apply {
                tag = "hs_title"
                textSize = 15.5f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val moreChip = TextView(context).apply {
                tag = "hs_more_chip"
                text = "Ver todo ›"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), dp(5), dp(10), dp(5))
                visibility = View.GONE
                attachElasticPressFeedback(0.93f)
            }
            headerRow.addView(title)
            headerRow.addView(moreChip)
            col.addView(headerRow)

            val hRv = RecyclerView(context).apply {
                tag = "hs_rv"
                layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
                overScrollMode = View.OVER_SCROLL_NEVER
                clipToPadding = false
                itemAnimator = null
            }
            col.addView(hRv)
            return HomeShelfVH(col)
        }

        private fun createVideoRowVH(showNumber: Boolean): VideoRowVH {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(8), dp(9))
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(3)) }
                attachElasticPressFeedback(0.985f)
            }

            if (showNumber) {
                row.addView(TextView(context).apply {
                    tag = "vr_idx"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    fontFeatureSettings = "tnum"
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(24), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(8)
                    }
                })
            }

            val thumbSizeW = if (showNumber) dp(54) else dp(112)
            val thumbSizeH = if (showNumber) dp(54) else dp(64)
            val thumbFrame = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(thumbSizeW, thumbSizeH).apply { marginEnd = dp(12) }
            }
            val thumb = ImageView(context).apply {
                tag = "vr_thumb"
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.rounded(dp(12).toFloat())
            }
            val durationPill = TextView(context).apply {
                tag = "vr_duration"
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                fontFeatureSettings = "tnum"
                setTextColor(Color.WHITE)
                setPadding(dp(5), dp(1), dp(5), dp(1))
                background = GradientDrawable().apply {
                    cornerRadius = dp(6).toFloat()
                    setColor(Color.argb(210, 12, 12, 14))
                }
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END
                ).apply { setMargins(0, 0, dp(4), dp(4)) }
                visibility = View.GONE
            }
            thumbFrame.addView(thumb)
            thumbFrame.addView(durationPill)
            row.addView(thumbFrame)

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
            }
            val title = TextView(context).apply {
                tag = "vr_title"
                textSize = 13.8f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            val sub = TextView(context).apply {
                tag = "vr_sub"
                textSize = 11.8f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            }
            textCol.addView(title)
            textCol.addView(sub)
            row.addView(textCol)

            val moreBtn = TextView(context).apply {
                tag = "vr_more"
                text = "⋮"
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                attachElasticPressFeedback(0.88f)
            }
            row.addView(moreBtn)
            return VideoRowVH(row, showNumber)
        }

        private fun createReleasePairVH(): ReleasePairVH {
            val pairRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(10)) }
            }

            fun makeCard(prefix: String, addEndMargin: Boolean): LinearLayout {
                val card = LinearLayout(context).apply {
                    tag = "${prefix}_card"
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(10), dp(10), dp(12))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (addEndMargin) marginEnd = dp(10)
                    }
                    attachElasticPressFeedback(0.96f)
                }
                val cover = SquareImageView(context).apply {
                    tag = "${prefix}_cover"
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, 0, 0, dp(8)) }
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    outlineProvider = SharedOutlines.rounded(dp(16).toFloat())
                }
                val title = TextView(context).apply {
                    tag = "${prefix}_title"
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                val sub = TextView(context).apply {
                    tag = "${prefix}_sub"
                    textSize = 11.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(3), 0, 0)
                }
                card.addView(cover)
                card.addView(title)
                card.addView(sub)
                return card
            }

            pairRow.addView(makeCard("rl", addEndMargin = true))
            pairRow.addView(makeCard("rr", addEndMargin = false))
            return ReleasePairVH(pairRow)
        }

        private fun createPlaylistItemVH(): PlaylistItemVH {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(8), dp(10))
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(3)) }
                attachElasticPressFeedback(0.985f)
            }

            val thumb = ImageView(context).apply {
                tag = "pl_thumb"
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(62)).apply { marginEnd = dp(12) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.rounded(dp(14).toFloat())
            }
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
            }
            val title = TextView(context).apply {
                tag = "pl_title"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            val bottomRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, 0)
            }
            val pill = TextView(context).apply {
                tag = "pl_pill"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }
            val sub = TextView(context).apply {
                tag = "pl_sub"
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), 0, 0, 0)
            }
            bottomRow.addView(pill)
            bottomRow.addView(sub)
            textCol.addView(title)
            textCol.addView(bottomRow)

            val moreBtn = TextView(context).apply {
                tag = "pl_more"
                text = "⋮"
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                attachElasticPressFeedback(0.88f)
            }

            row.addView(thumb)
            row.addView(textCol)
            row.addView(moreBtn)
            return PlaylistItemVH(row)
        }

        private fun createLocalTrackVH(): LocalTrackVH {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(3)) }
                attachElasticPressFeedback(0.985f)
            }
            val cover = ImageView(context).apply {
                tag = "lt_cover"
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.rounded(dp(12).toFloat())
            }
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val title = TextView(context).apply {
                tag = "lt_title"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val folder = TextView(context).apply {
                tag = "lt_folder"
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            }
            col.addView(title)
            col.addView(folder)
            row.addView(cover)
            row.addView(col)
            return LocalTrackVH(row)
        }

        private fun createStatusVH(): StatusVH {
            val tv = TextView(context).apply {
                textSize = 13.5f
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(22), dp(16), dp(22))
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(8), 0, dp(8)) }
            }
            return StatusVH(tv)
        }

        private fun createPaginationVH(): PaginationVH {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(14), dp(12), dp(18))
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                )
            }
            val spinner = ProgressBar(context).apply {
                tag = "pg_spinner"
                isIndeterminate = true
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) }
            }
            val label = TextView(context).apply {
                tag = "pg_label"
                text = "Cargando más..."
                textSize = 12.5f
            }
            row.addView(spinner)
            row.addView(label)
            return PaginationVH(row)
        }

        // ---- Implementaciones de ViewHolders ----

        private inner class ChannelHeroVH(val box: LinearLayout) : RecyclerView.ViewHolder(box), ThemeBindableVH {
            private val backBtn: TextView = box.findViewWithTag("ch_back_btn")
            private val verifiedBadge: TextView = box.findViewWithTag("ch_verified_badge")
            private val bannerImg: ImageView = box.findViewWithTag("ch_banner_img")
            private val avatarImg: ImageView = box.findViewWithTag("ch_avatar_img")
            private val titleTv: TextView = box.findViewWithTag("ch_title_tv")
            private val metaTv: TextView = box.findViewWithTag("ch_meta_tv")
            private val tabsRow: LinearLayout = box.findViewWithTag("ch_tabs_row")
            private val sortScroll: HorizontalScrollView = box.findViewWithTag("ch_sort_scroll")
            private val sortRow: LinearLayout = box.findViewWithTag("ch_sort_row")

            private val tabChips = mutableListOf<Pair<String, ExpressiveMorphChip>>()
            private val sortChipsViews = mutableListOf<Pair<String, ExpressiveMorphChip>>()

            fun bind(t: ThemeColors) {
                val artist = activeArtist ?: return
                val hdr = channelHeader

                backBtn.setOnClickListener { close(notifyHost = true) }

                verifiedBadge.visibility = if (hdr?.isVerifiedArtist == true) View.VISIBLE else View.GONE

                val bannerUrl = hdr?.bannerUrl.orEmpty()
                if (bannerUrl.isNotBlank()) {
                    bannerImg.visibility = View.VISIBLE
                    bannerImg.setBackgroundColor(m3ChipBg(t, active = false))
                    loadImageAsync(bannerUrl, bannerImg, targetMaxPx = 1080)
                } else {
                    bannerImg.visibility = View.GONE
                }

                titleTv.text = hdr?.title?.ifBlank { artist.artistName } ?: artist.artistName
                val metaParts = mutableListOf<String>()
                hdr?.handle?.takeIf { it.isNotBlank() }?.let { metaParts.add(it) }
                hdr?.subscriberCountText?.takeIf { it.isNotBlank() }?.let { metaParts.add(it) }
                hdr?.videoCountText?.takeIf { it.isNotBlank() }?.let { metaParts.add(it) }
                if (metaParts.isEmpty() && artist.tracks.isNotEmpty()) {
                    metaParts.add("${artist.tracks.size} canciones en dispositivo")
                }
                metaTv.text = metaParts.joinToString(" · ").ifBlank { "Canal de YouTube" }

                avatarImg.setBackgroundColor(m3ChipBg(t, active = false))
                val fallbackTrack = artist.tracks.firstOrNull()
                val ytAvatar = hdr?.avatarUrl.orEmpty().ifBlank { activeAvatarHint }
                val hasCustom = hasCustomArtistCover(artist.artistName)
                if (hasCustom) {
                    coverArtManager.bindArtistCover(artist.artistName, fallbackTrack, avatarImg, dp(64))
                } else if (ytAvatar.isNotBlank()) {
                    loadImageAsync(ytAvatar, avatarImg, targetMaxPx = 256)
                } else if (fallbackTrack != null) {
                    coverArtManager.bindArtistCover(artist.artistName, fallbackTrack, avatarImg, dp(64))
                } else {
                    avatarImg.setImageResource(R.drawable.ic_rf_logo)
                }

                avatarImg.setOnClickListener {
                    if (artist.tracks.isNotEmpty() || hasCustom) {
                        onEditArtistCover(artist.artistName) { newBmp ->
                            if (newBmp != null) {
                                avatarImg.setImageBitmap(newBmp)
                            } else if (ytAvatar.isNotBlank()) {
                                loadImageAsync(ytAvatar, avatarImg, targetMaxPx = 256)
                            } else if (fallbackTrack != null) {
                                coverArtManager.bindArtistCover(artist.artistName, fallbackTrack, avatarImg, dp(64))
                            }
                        }
                    }
                }

                // Render pestañas reales del canal (Inicio, Videos, Lanzamientos, Playlists [+ En dispositivo])
                tabsRow.removeAllViews()
                tabChips.clear()
                channelTabs.forEach { tabMeta ->
                    val isSelected = !isLocalTabSelected && activeTabKey == tabMeta.key
                    val chip = ExpressiveMorphChip(context, dp(12).toFloat(), dp(20).toFloat()).apply {
                        text = tabMeta.title
                        textSize = 13f
                        setPadding(dp(14), dp(7), dp(14), dp(7))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(8) }
                        setSelectedState(isSelected, t, animate = false)
                        setOnClickListener { selectTab(tabMeta) }
                    }
                    tabChips.add(tabMeta.key.wireKey to chip)
                    tabsRow.addView(chip)
                }
                if (artist.tracks.isNotEmpty()) {
                    val localChip = ExpressiveMorphChip(context, dp(12).toFloat(), dp(20).toFloat()).apply {
                        text = "En dispositivo (${artist.tracks.size})"
                        textSize = 13f
                        setPadding(dp(14), dp(7), dp(14), dp(7))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(8) }
                        setSelectedState(isLocalTabSelected, t, animate = false)
                        setOnClickListener { selectLocalTab() }
                    }
                    tabChips.add("local" to localChip)
                    tabsRow.addView(localChip)
                }

                // Chips rápidos de ordenamiento para Videos (Más recientes / Populares / Más antiguos)
                val payload = activePayload
                val sortChips = if (!isLocalTabSelected &&
                    (activeTabKey == ChannelTabKey.VIDEOS || activeTabKey == ChannelTabKey.STREAMS)
                ) {
                    payload?.sortChips.orEmpty()
                } else {
                    emptyList()
                }

                sortRow.removeAllViews()
                sortChipsViews.clear()
                if (sortChips.isNotEmpty()) {
                    sortScroll.visibility = View.VISIBLE
                    sortChips.forEach { sc ->
                        val active = sc.selected || payload?.sortKey == sc.key
                        val chip = ExpressiveMorphChip(context, dp(10).toFloat(), dp(18).toFloat()).apply {
                            text = sc.label
                            textSize = 12f
                            setPadding(dp(12), dp(6), dp(12), dp(6))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { marginEnd = dp(8) }
                            setSelectedState(active, t, animate = false)
                            setOnClickListener { selectSortChip(sc) }
                        }
                        sortChipsViews.add(sc.key to chip)
                        sortRow.addView(chip)
                    }
                } else {
                    sortScroll.visibility = View.GONE
                }

                applyThemeColors(t)
            }

            override fun applyThemeColors(t: ThemeColors) {
                val primaryInk = neutralPrimaryInk(t)
                val secondaryInk = neutralSecondaryInk(t, 0.74f)
                applyFrostedGlassSurface(backBtn, t, dp, cornerDp = 20f, fillColor = m3SurfaceContainer(t))
                backBtn.setTextColor(primaryInk)

                applyFrostedGlassSurface(verifiedBadge, t, dp, cornerDp = 14f, fillColor = m3ChipBg(t, active = false))
                verifiedBadge.setTextColor(secondaryInk)

                titleTv.setTextColor(primaryInk)
                metaTv.setTextColor(secondaryInk)

                tabChips.forEach { (key, chip) ->
                    val selected = if (key == "local") isLocalTabSelected else (!isLocalTabSelected && activeTabKey.wireKey == key)
                    chip.setSelectedState(selected, t, animate = false)
                }
                val currentSort = activePayload?.sortKey
                sortChipsViews.forEach { (key, chip) ->
                    chip.setSelectedState(key == currentSort, t, animate = false)
                }
            }
        }

        private inner class CollectionHeroVH(val box: LinearLayout) : RecyclerView.ViewHolder(box), ThemeBindableVH {
            private val backBtn: TextView = box.findViewWithTag("pl_back_btn")
            private val heroCard: LinearLayout = box.findViewWithTag("pl_hero_card")
            private val coverImg: ImageView = box.findViewWithTag("pl_cover_img")
            private val titleTv: TextView = box.findViewWithTag("pl_title_tv")
            private val subTv: TextView = box.findViewWithTag("pl_sub_tv")
            private val playBtn: TextView = box.findViewWithTag("pl_play_btn")
            private val downloadBtn: TextView = box.findViewWithTag("pl_download_btn")

            fun bindSubtitleOnly(row: ChannelRow.CollectionHero) {
                subTv.text = row.subtitle
            }

            fun bind(row: ChannelRow.CollectionHero, t: ThemeColors) {
                val title = row.title
                val cover = row.coverUrl
                val plUrl = row.playlistUrl

                backBtn.setOnClickListener { handleBackPressed() }
                titleTv.text = title
                subTv.text = row.subtitle

                coverImg.setBackgroundColor(m3ChipBg(t, active = false))
                if (cover.isNotBlank()) {
                    loadImageAsync(cover, coverImg, targetMaxPx = 420)
                } else {
                    coverImg.setImageResource(R.drawable.ic_rf_logo)
                }

                playBtn.setOnClickListener {
                    val currentDetail = activeCollectionDetail
                    val currentTracks = currentDetail?.tracks.orEmpty()
                    if (currentDetail != null && !currentDetail.continuationToken.isNullOrBlank()) {
                        Toast.makeText(context, "Cargando playlist completa...", Toast.LENGTH_SHORT).show()
                        scope.launch {
                            val full = YouTubeInnerTubeClient.fetchChannelCollectionDetailFull(
                                playlistIdOrUrl = plUrl.ifBlank { currentDetail.id },
                                titleHint = title,
                                coverHint = cover
                            )
                            val finalTracks = full?.tracks?.takeIf { it.isNotEmpty() } ?: currentTracks
                            if (full != null && isCollectionMode && activeCollectionDetail?.id == currentDetail.id) {
                                activeCollectionDetail = full
                                isLoadingMoreCollectionTracks = false
                                rebuildRows(preserveScroll = true)
                            }
                            if (finalTracks.isNotEmpty()) {
                                playChannelVideosQueue(finalTracks, 0, full?.title ?: title)
                            }
                        }
                    } else if (currentTracks.isNotEmpty()) {
                        playChannelVideosQueue(currentTracks, 0, title)
                    }
                }
                downloadBtn.setOnClickListener {
                    if (plUrl.isNotBlank()) onDownloadPlaylistUrl(plUrl)
                }
                applyThemeColors(t)
            }

            override fun applyThemeColors(t: ThemeColors) {
                val primaryInk = neutralPrimaryInk(t)
                val secondaryInk = neutralSecondaryInk(t, 0.74f)
                applyFrostedGlassSurface(backBtn, t, dp, cornerDp = 20f, fillColor = m3SurfaceContainer(t))
                backBtn.setTextColor(primaryInk)

                applyFrostedGlassSurface(heroCard, t, dp, cornerDp = 24f, fillColor = m3SurfaceContainer(t))
                titleTv.setTextColor(primaryInk)
                subTv.setTextColor(secondaryInk)

                applyFrostedGlassSurface(playBtn, t, dp, cornerDp = 20f, fillColor = neutralInvertedBg(t))
                playBtn.setTextColor(neutralInvertedInk(t))

                applyFrostedGlassSurface(downloadBtn, t, dp, cornerDp = 20f, fillColor = m3ChipBg(t, active = false))
                downloadBtn.setTextColor(primaryInk)
            }
        }

        private inner class SectionHeaderVH(val tv: TextView) : RecyclerView.ViewHolder(tv), ThemeBindableVH {
            fun bind(text: String, t: ThemeColors) {
                tv.text = text
                applyThemeColors(t)
            }

            override fun applyThemeColors(t: ThemeColors) {
                tv.setTextColor(neutralPrimaryInk(t))
            }
        }

        private inner class FeaturedVideoVH(val row: LinearLayout) : RecyclerView.ViewHolder(row), ThemeBindableVH {
            private val thumb: ImageView = row.findViewWithTag("fv_thumb")
            private val title: TextView = row.findViewWithTag("fv_title")
            private val sub: TextView = row.findViewWithTag("fv_sub")
            private val moreBtn: TextView = row.findViewWithTag("fv_more")

            fun bind(video: ChannelVideoItem, t: ThemeColors) {
                title.text = video.title
                sub.text = video.subtitle.ifBlank { "Video destacado" }
                thumb.setBackgroundColor(m3ChipBg(t, active = false))
                loadImageAsync(video.thumbnailUrl, thumb, videoIdFallback = video.id, targetMaxPx = 480)

                val chTitle = channelHeader?.title ?: activeArtist?.artistName.orEmpty()
                row.setOnClickListener { playChannelVideosQueue(listOf(video), 0, chTitle) }
                moreBtn.setOnClickListener { showVideoOptionsDialog(video, listOf(video), 0, chTitle) }
                applyThemeColors(t)
            }

            override fun applyThemeColors(t: ThemeColors) {
                applyFrostedGlassSurface(row, t, dp, cornerDp = 20f, fillColor = m3SurfaceContainer(t))
                title.setTextColor(neutralPrimaryInk(t))
                sub.setTextColor(neutralSecondaryInk(t, 0.72f))
                applyFrostedGlassSurface(moreBtn, t, dp, cornerDp = 17f, fillColor = m3ChipBg(t, active = false))
                moreBtn.setTextColor(neutralPrimaryInk(t))
            }
        }

        private inner class HomeShelfVH(val col: LinearLayout) : RecyclerView.ViewHolder(col), ThemeBindableVH {
            private val title: TextView = col.findViewWithTag("hs_title")
            private val moreChip: TextView = col.findViewWithTag("hs_more_chip")
            private val hRv: RecyclerView = col.findViewWithTag("hs_rv")
            private var currentShelf: ChannelHomeShelf? = null

            fun bind(shelf: ChannelHomeShelf, t: ThemeColors) {
                currentShelf = shelf
                title.text = shelf.title
                val plId = shelf.playlistId
                if (!plId.isNullOrBlank()) {
                    moreChip.visibility = View.VISIBLE
                    moreChip.setOnClickListener {
                        openCollectionDetail(
                            id = plId,
                            title = shelf.title,
                            initialCover = shelf.items.firstOrNull()?.video?.thumbnailUrl
                                ?: shelf.items.firstOrNull()?.collection?.thumbnailUrl.orEmpty(),
                            playlistUrl = "https://www.youtube.com/playlist?list=$plId"
                        )
                    }
                } else {
                    moreChip.visibility = View.GONE
                }
                hRv.adapter = HomeShelfCardAdapter(shelf.items, t)
                applyThemeColors(t)
            }

            override fun applyThemeColors(t: ThemeColors) {
                title.setTextColor(neutralPrimaryInk(t))
                applyFrostedGlassSurface(moreChip, t, dp, cornerDp = 14f, fillColor = m3ChipBg(t, active = false))
                moreChip.setTextColor(neutralPrimaryInk(t))
                (hRv.adapter as? HomeShelfCardAdapter)?.updateTheme(t)
                for (i in 0 until hRv.childCount) {
                    val card = hRv.getChildAt(i) as? LinearLayout ?: continue
                    applyFrostedGlassSurface(card, t, dp, cornerDp = 18f, fillColor = m3SurfaceContainer(t))
                    (card.findViewWithTag<TextView>("sc_title"))?.setTextColor(neutralPrimaryInk(t))
                    (card.findViewWithTag<TextView>("sc_sub"))?.setTextColor(neutralSecondaryInk(t, 0.72f))
                }
            }
        }

        private inner class HomeShelfCardAdapter(
            private val cards: List<ChannelHomeCard>,
            private var theme: ThemeColors
        ) : RecyclerView.Adapter<HomeShelfCardAdapter.CardVH>() {

            fun updateTheme(newTheme: ThemeColors) {
                theme = newTheme
            }

            inner class CardVH(val card: LinearLayout) : RecyclerView.ViewHolder(card) {
                val img: ImageView = card.findViewWithTag("sc_img")
                val badge: TextView = card.findViewWithTag("sc_badge")
                val title: TextView = card.findViewWithTag("sc_title")
                val sub: TextView = card.findViewWithTag("sc_sub")
            }

            override fun getItemCount(): Int = cards.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardVH {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(9), dp(9), dp(9), dp(10))
                    layoutParams = RecyclerView.LayoutParams(dp(162), RecyclerView.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(10)
                    }
                    attachElasticPressFeedback(0.95f)
                }
                val thumbFrame = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(94)
                    ).apply { setMargins(0, 0, 0, dp(7)) }
                }
                val img = ImageView(context).apply {
                    tag = "sc_img"
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    outlineProvider = SharedOutlines.rounded(dp(12).toFloat())
                }
                val badge = TextView(context).apply {
                    tag = "sc_badge"
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    setPadding(dp(5), dp(1), dp(5), dp(1))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        setColor(Color.argb(210, 12, 12, 14))
                    }
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM or Gravity.END
                    ).apply { setMargins(0, 0, dp(5), dp(5)) }
                    visibility = View.GONE
                }
                thumbFrame.addView(img)
                thumbFrame.addView(badge)

                val title = TextView(context).apply {
                    tag = "sc_title"
                    textSize = 12.8f
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 2
                    minLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                val sub = TextView(context).apply {
                    tag = "sc_sub"
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                }

                card.addView(thumbFrame)
                card.addView(title)
                card.addView(sub)
                return CardVH(card)
            }

            override fun onBindViewHolder(holder: CardVH, position: Int) {
                val card = cards[position]
                applyFrostedGlassSurface(holder.card, theme, dp, cornerDp = 18f, fillColor = m3SurfaceContainer(theme))
                holder.img.setBackgroundColor(m3ChipBg(theme, active = false))
                holder.title.setTextColor(neutralPrimaryInk(theme))
                holder.sub.setTextColor(neutralSecondaryInk(theme, 0.72f))

                if (card.isCollection && card.collection != null) {
                    val col = card.collection
                    val lp = holder.card.layoutParams
                    lp.width = dp(138)
                    holder.card.layoutParams = lp
                    val imgParent = holder.img.parent as ViewGroup
                    imgParent.layoutParams = LinearLayout.LayoutParams(dp(120), dp(120)).apply {
                        setMargins(0, 0, 0, dp(7))
                    }
                    holder.title.text = col.title
                    holder.sub.text = col.subtitle
                    if (col.badgeText.isNotBlank()) {
                        holder.badge.text = col.badgeText
                        holder.badge.visibility = View.VISIBLE
                    } else {
                        holder.badge.visibility = View.GONE
                    }
                    loadImageAsync(col.thumbnailUrl, holder.img, targetMaxPx = 420)
                    holder.card.setOnClickListener {
                        openCollectionDetail(col.id, col.title, col.thumbnailUrl, col.playlistUrl)
                    }
                    holder.card.setOnLongClickListener {
                        showCollectionOptionsDialog(col)
                        true
                    }
                } else if (card.video != null) {
                    val vid = card.video
                    val lp = holder.card.layoutParams
                    lp.width = dp(164)
                    holder.card.layoutParams = lp
                    val imgParent = holder.img.parent as ViewGroup
                    imgParent.layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(92)
                    ).apply { setMargins(0, 0, 0, dp(7)) }
                    holder.title.text = vid.title
                    holder.sub.text = vid.subtitle
                    if (vid.durationText.isNotBlank()) {
                        holder.badge.text = vid.durationText
                        holder.badge.visibility = View.VISIBLE
                    } else {
                        holder.badge.visibility = View.GONE
                    }
                    loadImageAsync(vid.thumbnailUrl, holder.img, videoIdFallback = vid.id, targetMaxPx = 420)
                    val allShelfVideos = cards.mapNotNull { it.video }
                    val vIdx = allShelfVideos.indexOfFirst { it.id == vid.id }.coerceAtLeast(0)
                    val label = channelHeader?.title ?: activeArtist?.artistName.orEmpty()
                    holder.card.setOnClickListener { playChannelVideosQueue(allShelfVideos, vIdx, label) }
                    holder.card.setOnLongClickListener {
                        showVideoOptionsDialog(vid, allShelfVideos, vIdx, label)
                        true
                    }
                }
            }
        }

        private inner class VideoRowVH(val row: LinearLayout, private val showNumber: Boolean) :
            RecyclerView.ViewHolder(row), ThemeBindableVH {
            private val idxTv: TextView? = if (showNumber) row.findViewWithTag("vr_idx") else null
            private val thumb: ImageView = row.findViewWithTag("vr_thumb")
            private val durationPill: TextView = row.findViewWithTag("vr_duration")
            private val title: TextView = row.findViewWithTag("vr_title")
            private val sub: TextView = row.findViewWithTag("vr_sub")
            private val moreBtn: TextView = row.findViewWithTag("vr_more")
            private var rowPos = 0
            private var rowCount = 1

            fun bindChannelVideo(video: ChannelVideoItem, idx: Int, total: Int, t: ThemeColors) {
                val label = channelHeader?.title ?: activeArtist?.artistName.orEmpty()
                bindCommon(video, idx, total, label, t)
            }

            fun bindCollectionTrack(video: ChannelVideoItem, idx: Int, total: Int, t: ThemeColors) {
                val detail = activeCollectionDetail
                val label = detail?.title?.ifBlank { fallbackCollectionTitle } ?: fallbackCollectionTitle
                bindCommon(video, idx, total, label, t)
            }

            private fun bindCommon(
                video: ChannelVideoItem,
                idx: Int,
                total: Int,
                label: String,
                t: ThemeColors
            ) {
                rowPos = idx
                rowCount = total
                idxTv?.text = "${idx + 1}"
                title.text = video.title
                sub.text = video.subtitle.ifBlank { label }
                if (video.durationText.isNotBlank()) {
                    durationPill.text = video.durationText
                    durationPill.visibility = View.VISIBLE
                } else {
                    durationPill.visibility = View.GONE
                }
                thumb.setBackgroundColor(m3ChipBg(t, active = false))
                loadImageAsync(video.thumbnailUrl, thumb, videoIdFallback = video.id, targetMaxPx = 420)

                row.setOnClickListener {
                    val liveQueue = if (showNumber) activeCollectionDetail?.tracks.orEmpty() else activePayload?.videos.orEmpty()
                    val liveLabel = if (showNumber) {
                        activeCollectionDetail?.title?.ifBlank { fallbackCollectionTitle } ?: fallbackCollectionTitle
                    } else {
                        channelHeader?.title ?: activeArtist?.artistName.orEmpty()
                    }
                    playChannelVideosQueue(liveQueue, rowPos, liveLabel)
                }
                moreBtn.setOnClickListener {
                    val liveQueue = if (showNumber) activeCollectionDetail?.tracks.orEmpty() else activePayload?.videos.orEmpty()
                    val liveLabel = if (showNumber) {
                        activeCollectionDetail?.title?.ifBlank { fallbackCollectionTitle } ?: fallbackCollectionTitle
                    } else {
                        channelHeader?.title ?: activeArtist?.artistName.orEmpty()
                    }
                    showVideoOptionsDialog(video, liveQueue, rowPos, liveLabel)
                }
                applyThemeColors(t)
            }

            override fun applyThemeColors(t: ThemeColors) {
                applyM3SegmentedBackground(row, rowPos, rowCount, t, dp, isActive = false, outerDp = 20, innerDp = 8)
                idxTv?.setTextColor(neutralSecondaryInk(t, 0.7f))
                title.setTextColor(neutralPrimaryInk(t))
                sub.setTextColor(neutralSecondaryInk(t, 0.72f))
                applyFrostedGlassSurface(moreBtn, t, dp, cornerDp = 17f, fillColor = m3ChipBg(t, active = false))
                moreBtn.setTextColor(neutralPrimaryInk(t))
            }
        }

        private inner class ReleasePairVH(val pairRow: LinearLayout) :
            RecyclerView.ViewHolder(pairRow), ThemeBindableVH {
            private val leftCard: LinearLayout = pairRow.findViewWithTag("rl_card")
            private val leftCover: ImageView = pairRow.findViewWithTag("rl_cover")
            private val leftTitle: TextView = pairRow.findViewWithTag("rl_title")
            private val leftSub: TextView = pairRow.findViewWithTag("rl_sub")

            private val rightCard: LinearLayout = pairRow.findViewWithTag("rr_card")
            private val rightCover: ImageView = pairRow.findViewWithTag("rr_cover")
            private val rightTitle: TextView = pairRow.findViewWithTag("rr_title")
            private val rightSub: TextView = pairRow.findViewWithTag("rr_sub")

            fun bind(left: ChannelCollectionItem, right: ChannelCollectionItem?, t: ThemeColors) {
                bindCard(left, leftCard, leftCover, leftTitle, leftSub, t)
                if (right != null) {
                    rightCard.visibility = View.VISIBLE
                    bindCard(right, rightCard, rightCover, rightTitle, rightSub, t)
                } else {
                    rightCard.visibility = View.INVISIBLE
                    rightCard.setOnClickListener(null)
                    rightCard.setOnLongClickListener(null)
                }
                applyThemeColors(t)
            }

            private fun bindCard(
                item: ChannelCollectionItem,
                card: LinearLayout,
                cover: ImageView,
                title: TextView,
                sub: TextView,
                t: ThemeColors
            ) {
                title.text = item.title
                sub.text = item.subtitle
                cover.setBackgroundColor(m3ChipBg(t, active = false))
                loadImageAsync(item.thumbnailUrl, cover, targetMaxPx = 480)
                card.setOnClickListener { openCollectionDetail(item.id, item.title, item.thumbnailUrl, item.playlistUrl) }
                card.setOnLongClickListener {
                    showCollectionOptionsDialog(item)
                    true
                }
            }

            override fun applyThemeColors(t: ThemeColors) {
                val primary = neutralPrimaryInk(t)
                val secondary = neutralSecondaryInk(t, 0.72f)
                applyFrostedGlassSurface(leftCard, t, dp, cornerDp = 20f, fillColor = m3SurfaceContainer(t))
                leftTitle.setTextColor(primary)
                leftSub.setTextColor(secondary)
                if (rightCard.visibility == View.VISIBLE) {
                    applyFrostedGlassSurface(rightCard, t, dp, cornerDp = 20f, fillColor = m3SurfaceContainer(t))
                    rightTitle.setTextColor(primary)
                    rightSub.setTextColor(secondary)
                }
            }
        }

        private inner class PlaylistItemVH(val row: LinearLayout) :
            RecyclerView.ViewHolder(row), ThemeBindableVH {
            private val thumb: ImageView = row.findViewWithTag("pl_thumb")
            private val title: TextView = row.findViewWithTag("pl_title")
            private val pill: TextView = row.findViewWithTag("pl_pill")
            private val sub: TextView = row.findViewWithTag("pl_sub")
            private val moreBtn: TextView = row.findViewWithTag("pl_more")
            private var rowPos = 0
            private var rowCount = 1

            fun bind(col: ChannelCollectionItem, idx: Int, total: Int, t: ThemeColors) {
                rowPos = idx
                rowCount = total
                title.text = col.title
                pill.text = col.badgeText.ifBlank { "Playlist" }
                sub.text = if (col.subtitle.isNotBlank() && col.subtitle != col.badgeText) col.subtitle else ""
                sub.visibility = if (sub.text.isNotBlank()) View.VISIBLE else View.GONE

                thumb.setBackgroundColor(m3ChipBg(t, active = false))
                loadImageAsync(col.thumbnailUrl, thumb, targetMaxPx = 420)

                row.setOnClickListener { openCollectionDetail(col.id, col.title, col.thumbnailUrl, col.playlistUrl) }
                moreBtn.setOnClickListener { showCollectionOptionsDialog(col) }
                applyThemeColors(t)
            }

            override fun applyThemeColors(t: ThemeColors) {
                val primary = neutralPrimaryInk(t)
                val secondary = neutralSecondaryInk(t, 0.72f)
                applyM3SegmentedBackground(row, rowPos, rowCount, t, dp, isActive = false, outerDp = 20, innerDp = 8)
                title.setTextColor(primary)
                applyFrostedGlassSurface(pill, t, dp, cornerDp = 12f, fillColor = m3ChipBg(t, active = false))
                pill.setTextColor(primary)
                sub.setTextColor(secondary)
                applyFrostedGlassSurface(moreBtn, t, dp, cornerDp = 17f, fillColor = m3ChipBg(t, active = false))
                moreBtn.setTextColor(primary)
            }
        }

        private inner class LocalTrackVH(val row: LinearLayout) :
            RecyclerView.ViewHolder(row), ThemeBindableVH {
            private val cover: ImageView = row.findViewWithTag("lt_cover")
            private val title: TextView = row.findViewWithTag("lt_title")
            private val folder: TextView = row.findViewWithTag("lt_folder")
            private var rowFile: File? = null
            private var rowPos = 0
            private var rowCount = 1

            fun bind(file: File, idx: Int, count: Int, t: ThemeColors) {
                val artist = activeArtist ?: return
                rowFile = file
                rowPos = idx
                rowCount = count
                title.text = file.nameWithoutExtension
                val parentName = file.parentFile?.name.orEmpty().ifBlank { "Descargas" }
                folder.text = parentName
                cover.setBackgroundColor(m3ChipBg(t, active = false))
                coverArtManager.bindTrackCover(file, cover, dp(44))
                row.setOnClickListener { onPlayLocalTracks(file, artist.tracks, artist.artistName) }
                applyThemeColors(t)
            }

            override fun applyThemeColors(t: ThemeColors) {
                val isPlaying = rowFile != null && getCurrentPlayingPath() == rowFile?.absolutePath
                applyM3SegmentedBackground(row, rowPos, rowCount, t, dp, isActive = isPlaying, outerDp = 20, innerDp = 8)
                title.setTextColor(if (isPlaying) neutralInvertedInk(t) else neutralPrimaryInk(t))
                folder.setTextColor(
                    if (isPlaying) neutralInvertedInk(t) else neutralSecondaryInk(t, 0.72f)
                )
            }
        }

        private inner class StatusVH(val tv: TextView) : RecyclerView.ViewHolder(tv), ThemeBindableVH {
            fun bind(msg: String, t: ThemeColors) {
                tv.text = msg
                applyThemeColors(t)
            }

            override fun applyThemeColors(t: ThemeColors) {
                applyFrostedGlassSurface(tv, t, dp, cornerDp = 20f, fillColor = m3SurfaceContainer(t))
                tv.setTextColor(neutralSecondaryInk(t, 0.78f))
            }
        }

        private inner class PaginationVH(val row: LinearLayout) : RecyclerView.ViewHolder(row), ThemeBindableVH {
            private val label: TextView = row.findViewWithTag("pg_label")
            fun bind(t: ThemeColors) {
                applyThemeColors(t)
            }

            override fun applyThemeColors(t: ThemeColors) {
                label.setTextColor(neutralSecondaryInk(t, 0.74f))
            }
        }
    }

    // ---- Caché en memoria y decodificación liviana de miniaturas ----

    private fun loadImageAsync(
        url: String?,
        imageView: ImageView,
        videoIdFallback: String = "",
        targetMaxPx: Int = 480
    ) {
        val primary = url?.trim().orEmpty()
        val candidates = mutableListOf<String>()
        if (primary.isNotEmpty()) {
            candidates.add(primary)
            val webpId = Regex("/vi(?:_webp)?/([a-zA-Z0-9_-]{11})/").find(primary)?.groupValues?.getOrNull(1).orEmpty()
            if (webpId.isNotEmpty()) {
                candidates.add("https://i.ytimg.com/vi/$webpId/hqdefault.jpg")
            }
        }
        if (videoIdFallback.length == 11 && !videoIdFallback.startsWith("PL") && !videoIdFallback.startsWith("OL")) {
            candidates.add("https://i.ytimg.com/vi/$videoIdFallback/hqdefault.jpg")
            candidates.add("https://i.ytimg.com/vi/$videoIdFallback/mqdefault.jpg")
        }
        if (candidates.isEmpty()) return

        val reqKey = "$targetMaxPx|${candidates.first()}"
        imageView.tag = reqKey

        for (c in candidates) {
            val cacheKey = "$targetMaxPx|$c"
            val hit = bitmapCache.get(cacheKey)
            if (hit != null && !hit.isRecycled) {
                imageView.setImageBitmap(hit)
                return
            }
        }

        scope.launch(Dispatchers.IO) {
            var bmp: Bitmap? = null
            var winUrl = ""
            thumbSemaphore.acquire()
            try {
                for (c in candidates) {
                    val decoded = downloadSampledBitmap(c, targetMaxPx)
                    if (decoded != null) {
                        bmp = decoded
                        winUrl = c
                        break
                    }
                }
            } finally {
                thumbSemaphore.release()
            }
            val finalBmp = bmp ?: return@launch
            bitmapCache.put("$targetMaxPx|$winUrl", finalBmp)
            bitmapCache.put(reqKey, finalBmp)

            withContext(Dispatchers.Main) {
                if (imageView.tag == reqKey) {
                    imageView.setImageBitmap(finalBmp)
                }
            }
        }
    }

    private fun downloadSampledBitmap(rawUrl: String, targetMaxPx: Int): Bitmap? {
        var currentUrl = rawUrl.trim()
        if (currentUrl.startsWith("//")) currentUrl = "https:$currentUrl"
        if (!currentUrl.startsWith("http")) return null

        for (hop in 0..3) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    instanceFollowRedirects = true
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                    )
                    setRequestProperty("Accept", "image/jpeg,image/png,image/*;q=0.8,*/*;q=0.5")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location").orEmpty()
                    conn.disconnect()
                    if (loc.isBlank()) return null
                    currentUrl = if (loc.startsWith("http")) loc else URL(URL(currentUrl), loc).toString()
                    continue
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    return null
                }
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                if (bytes.isEmpty()) return null

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sampleSize = 1
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                if (maxSide > targetMaxPx && targetMaxPx > 0) {
                    while ((maxSide / sampleSize) > targetMaxPx * 2) {
                        sampleSize *= 2
                    }
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                    ?: BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (_: Exception) {
                try { conn?.disconnect() } catch (_: Exception) {}
                return null
            }
        }
        return null
    }
}
