package com.sdm.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private val getGlassDrawable: (Boolean) -> GradientDrawable,
    private val coverArtManager: CoverArtManager,
    private val statsManager: UsageStatsManager,
    private val hasCustomArtistCover: (String) -> Boolean,
    private val onEditArtistCover: (artistName: String, onUpdated: (Bitmap?) -> Unit) -> Unit,
    private val onPlayLocalTracks: (File, List<File>, String) -> Unit,
    private val onPlayYtQueue: (entries: List<YtEntry>, startIndex: Int, label: String) -> Unit,
    private val onDownloadPlaylistUrl: (String) -> Unit,
    private val onClosed: () -> Unit
) {
    private val repository = YtDlpRepository(context)
    private val channelMemoryCache = ConcurrentHashMap<String, YouTubeArtistChannel>()
    private val playlistThumbCache = ConcurrentHashMap<String, String>()
    private val bitmapCache = LruCache<String, Bitmap>(110)
    private val thumbSemaphore = Semaphore(3)

    private var rootOverlay: FrameLayout? = null
    private var waveBackground: WaveMeshGradientView? = null
    private var recyclerView: RecyclerView? = null
    private var activeTheme: ThemeColors? = null
    private var activeArtist: UsageStatsManager.ArtistStat? = null
    private var activeChannelData: YouTubeArtistChannel? = null
    private var loadJob: Job? = null

    private var isPlaylistMode = false
    private var currentPlaylistTitle = ""
    private var currentPlaylistUrl = ""
    private var currentPlaylistCoverUrl = ""
    private var currentPlaylistItems: List<YtEntry> = emptyList()
    private var isLoadingPlaylistItems = false

    val overlayView: FrameLayout?
        get() = rootOverlay

    val isOpen: Boolean
        get() = rootOverlay != null

    private fun binaryTextColor(t: ThemeColors): Int =
        if (t.isDark) Color.WHITE else Color.BLACK

    fun open(
        hostContainer: FrameLayout,
        artist: UsageStatsManager.ArtistStat,
        theme: ThemeColors,
        topInsetPx: Int
    ) {
        close(notifyHost = false)
        activeArtist = artist
        activeTheme = theme
        isPlaylistMode = false
        currentPlaylistItems = emptyList()

        val root = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            elevation = 18f
            isClickable = true
            isFocusable = true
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

        val rv = RecyclerView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            layoutManager = LinearLayoutManager(context)
            clipToPadding = false
            setPadding(dp(16), topInsetPx + dp(12), dp(16), dp(170))
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
            setHasFixedSize(false)
        }
        recyclerView = rv
        root.addView(rv)

        rootOverlay = root
        hostContainer.addView(root)

        val key = statsManager.normalizeArtistKey(artist.artistName)
        val cached = channelMemoryCache[key]
        activeChannelData = cached
        rebuildAdapter()

        loadJob = scope.launch {
            val fresh = repository.resolveArtistChannel(artist.artistName)
            if (fresh != null && activeArtist?.artistName == artist.artistName) {
                channelMemoryCache[key] = fresh
                activeChannelData = fresh
                if (!isPlaylistMode) {
                    rebuildAdapter()
                }
            }
        }
    }

    private fun applyBinaryTextColorRecursively(view: View, textColor: Int) {
        if (view is TextView) {
            val rgb = view.currentTextColor and 0x00FFFFFF
            if (rgb == 0x00FFFFFF || rgb == 0x000000) {
                view.setTextColor(textColor)
            } else {
            }
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                applyBinaryTextColorRecursively(view.getChildAt(i), textColor)
            }
        }
    }

    fun applyTheme(theme: ThemeColors) {
        val prev = activeTheme
        activeTheme = theme
        waveBackground?.theme = theme
        val fgColor = binaryTextColor(theme)
        rootOverlay?.let { applyBinaryTextColorRecursively(it, fgColor) }
        if (prev == null || prev.isDark != theme.isDark || prev.accent != theme.accent) {
            recyclerView?.adapter?.notifyDataSetChanged()
        }
    }

    fun handleBackPressed(): Boolean {
        if (rootOverlay == null) return false
        if (isPlaylistMode) {
            isPlaylistMode = false
            currentPlaylistItems = emptyList()
            recyclerView?.scrollToPosition(0)
            rebuildAdapter()
            return true
        }
        close(notifyHost = true)
        return true
    }

    fun close(notifyHost: Boolean = true) {
        loadJob?.cancel()
        loadJob = null
        rootOverlay?.let { ov ->
            (ov.parent as? ViewGroup)?.removeView(ov)
        }
        rootOverlay = null
        waveBackground = null
        recyclerView = null
        activeArtist = null
        activeChannelData = null
        isPlaylistMode = false
        if (notifyHost) {
            onClosed()
        }
    }

    private val avatarIndex by lazy { ArtistAvatarIndex(context) }

    fun bindChannelAvatarInStrip(artistName: String, avatarView: ImageView, fallbackTrack: File?, sizePx: Int) {
        val key = statsManager.normalizeArtistKey(artistName)
        val cached = channelMemoryCache[key]
        if (cached != null && cached.avatarUrl.isNotBlank() && !hasCustomArtistCover(artistName)) {
            loadImageAsync(cached.avatarUrl, avatarView)
            return
        }
        // Indice persistente (TTL 24 h): evita lanzar yt-dlp en cada arranque
        if (!hasCustomArtistCover(artistName)) {
            avatarIndex.get(key)?.let { url ->
                loadImageAsync(url, avatarView)
                return
            }
        }
        scope.launch {
            // Diferido 1800 ms + maximo 2 procesos de fondo simultaneos
            YtDlpConcurrencyGuard.awaitBackgroundReady()
            val ch = YtDlpConcurrencyGuard.background { repository.resolveArtistChannel(artistName) }
            if (ch != null) {
                channelMemoryCache[key] = ch
                if (ch.avatarUrl.isNotBlank()) avatarIndex.put(key, ch.avatarUrl)
                if (ch.avatarUrl.isNotBlank() && !hasCustomArtistCover(artistName)) {
                    loadImageAsync(ch.avatarUrl, avatarView)
                }
            } else if (fallbackTrack != null) {
                coverArtManager.bindArtistCover(artistName, fallbackTrack, avatarView, sizePx)
            }
        }
    }

    private fun openPlaylistSection(plId: String, plTitle: String, initialThumb: String, plUrl: String) {
        val artist = activeArtist ?: return
        isPlaylistMode = true
        currentPlaylistTitle = plTitle
        currentPlaylistUrl = plUrl
        currentPlaylistCoverUrl = playlistThumbCache[plId].orEmpty().ifBlank { initialThumb }
        currentPlaylistItems = emptyList()
        isLoadingPlaylistItems = true

        recyclerView?.scrollToPosition(0)
        rebuildAdapter()

        loadJob?.cancel()
        loadJob = scope.launch {
            val items = repository.extractChannelPlaylistItems(plUrl, limit = 0)
            if (!isPlaylistMode || activeArtist?.artistName != artist.artistName) return@launch
            isLoadingPlaylistItems = false
            currentPlaylistItems = items
            if (currentPlaylistCoverUrl.isBlank()) {
                val firstVid = items.firstOrNull()?.get("id").orEmpty()
                val firstThumb = items.firstOrNull()?.get("thumbnail").orEmpty().ifBlank {
                    if (firstVid.length == 11) "https://i.ytimg.com/vi/$firstVid/hqdefault.jpg" else ""
                }
                if (firstThumb.isNotBlank()) {
                    currentPlaylistCoverUrl = firstThumb
                    if (plId.isNotBlank()) playlistThumbCache[plId] = firstThumb
                }
            }
            rebuildAdapter()
        }
    }

    private sealed class RowItem {
        object ChannelHero : RowItem()
        data class SectionHeader(val title: String) : RowItem()
        data class YtTrack(val index: Int, val entry: YtEntry, val queueSource: List<YtEntry>, val label: String) : RowItem()
        data class LocalTrack(val index: Int, val file: File, val allLocal: List<File>, val artistName: String) : RowItem()
        object PlaylistHero : RowItem()
        data class EmptyMessage(val message: String) : RowItem()
    }

    private fun rebuildAdapter() {
        val rv = recyclerView ?: return
        val artist = activeArtist ?: return
        val rows = ArrayList<RowItem>()

        if (isPlaylistMode) {
            rows.add(RowItem.PlaylistHero)
            rows.add(RowItem.SectionHeader("CANCIONES DE LA PLAYLIST (${currentPlaylistItems.size})"))
            if (isLoadingPlaylistItems) {
                rows.add(RowItem.EmptyMessage("Cargando todas las canciones de la playlist..."))
            } else if (currentPlaylistItems.isEmpty()) {
                rows.add(RowItem.EmptyMessage("No se encontraron canciones en esta playlist"))
            } else {
                val displayChannel = activeChannelData?.channelTitle?.ifBlank { artist.artistName } ?: artist.artistName
                val label = "$displayChannel · $currentPlaylistTitle"
                currentPlaylistItems.forEachIndexed { idx, entry ->
                    rows.add(RowItem.YtTrack(idx, entry, currentPlaylistItems, label))
                }
            }
        } else {
            rows.add(RowItem.ChannelHero)
            val ch = activeChannelData
            val displayChannel = ch?.channelTitle?.ifBlank { artist.artistName } ?: artist.artistName
            val uploads = ch?.uploads.orEmpty()
            rows.add(RowItem.SectionHeader("TODOS LOS VIDEOS Y CANCIONES (${uploads.size})"))
            if (ch == null) {
                rows.add(RowItem.EmptyMessage("Cargando catálogo completo del canal..."))
            } else if (uploads.isEmpty()) {
                rows.add(RowItem.EmptyMessage("No se encontraron videos en este canal"))
            } else {
                uploads.forEachIndexed { idx, entry ->
                    rows.add(RowItem.YtTrack(idx, entry, uploads, displayChannel))
                }
            }

            if (artist.tracks.isNotEmpty()) {
                rows.add(RowItem.SectionHeader("DESCARGADAS EN TU DISPOSITIVO (${artist.tracks.size})"))
                artist.tracks.forEachIndexed { idx, file ->
                    rows.add(RowItem.LocalTrack(idx, file, artist.tracks, artist.artistName))
                }
            }
        }

        rv.adapter = ChannelAdapter(rows)
    }

    private inner class ChannelAdapter(
        private val items: List<RowItem>
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private val TYPE_CHANNEL_HERO = 0
        private val TYPE_SECTION = 1
        private val TYPE_YT_TRACK = 2
        private val TYPE_LOCAL_TRACK = 3
        private val TYPE_PLAYLIST_HERO = 4
        private val TYPE_EMPTY = 5

        override fun getItemViewType(position: Int): Int = when (items[position]) {
            is RowItem.ChannelHero -> TYPE_CHANNEL_HERO
            is RowItem.SectionHeader -> TYPE_SECTION
            is RowItem.YtTrack -> TYPE_YT_TRACK
            is RowItem.LocalTrack -> TYPE_LOCAL_TRACK
            is RowItem.PlaylistHero -> TYPE_PLAYLIST_HERO
            is RowItem.EmptyMessage -> TYPE_EMPTY
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return when (viewType) {
                TYPE_CHANNEL_HERO -> ChannelHeroVH(createChannelHeroView())
                TYPE_PLAYLIST_HERO -> PlaylistHeroVH(createPlaylistHeroView())
                TYPE_SECTION -> SectionVH(createSectionTextView())
                TYPE_YT_TRACK -> YtTrackVH(createTrackRowView(withThumb = true))
                TYPE_LOCAL_TRACK -> LocalTrackVH(createTrackRowView(withThumb = false))
                else -> EmptyVH(createEmptyTextView())
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val t = activeTheme ?: return
            when (val item = items[position]) {
                is RowItem.ChannelHero -> (holder as ChannelHeroVH).bind(t)
                is RowItem.PlaylistHero -> (holder as PlaylistHeroVH).bind(t)
                is RowItem.SectionHeader -> (holder as SectionVH).bind(item.title, t)
                is RowItem.YtTrack -> (holder as YtTrackVH).bind(item, t)
                is RowItem.LocalTrack -> (holder as LocalTrackVH).bind(item, t)
                is RowItem.EmptyMessage -> (holder as EmptyVH).bind(item.message, t)
            }
        }

        private inner class ChannelHeroVH(val box: LinearLayout) : RecyclerView.ViewHolder(box) {
            val backBtn: TextView = box.findViewWithTag("back_btn")
            val heroImg: ImageView = box.findViewWithTag("hero_img")
            val titleTv: TextView = box.findViewWithTag("title_tv")
            val statusTv: TextView = box.findViewWithTag("status_tv")
            val playAllBtn: TextView = box.findViewWithTag("play_all_btn")
            val plHeader: TextView = box.findViewWithTag("pl_header")
            val plRecycler: RecyclerView = box.findViewWithTag("pl_recycler")

            fun bind(t: ThemeColors) {
                val artist = activeArtist ?: return
                val ch = activeChannelData
                val displayChannel = ch?.channelTitle?.ifBlank { artist.artistName } ?: artist.artistName
                val fgColor = binaryTextColor(t)

                backBtn.setTextColor(fgColor)
                backBtn.background = getGlassDrawable(t.isDark)
                backBtn.setOnClickListener { close(notifyHost = true) }

                titleTv.text = displayChannel
                titleTv.setTextColor(fgColor)

                val uploads = ch?.uploads.orEmpty()
                val playlists = ch?.playlists.orEmpty()
                statusTv.text = if (ch == null) {
                    "Cargando todo el canal..."
                } else {
                    "${uploads.size} videos/canciones · ${playlists.size} álbumes y playlists"
                }
                statusTv.setTextColor(fgColor)

                playAllBtn.text = if (uploads.isNotEmpty()) "▶  REPRODUCIR TODO (${uploads.size})" else "▶  REPRODUCIR TODO"
                playAllBtn.setTextColor(fgColor)
                (playAllBtn.background as? GradientDrawable)?.setColor(t.accent)
                playAllBtn.setOnClickListener {
                    if (uploads.isNotEmpty()) {
                        onPlayYtQueue(uploads, 0, displayChannel)
                    } else if (artist.tracks.isNotEmpty()) {
                        onPlayLocalTracks(artist.tracks.first(), artist.tracks, artist.artistName)
                    }
                }

                coverArtManager.bindArtistCover(artist.artistName, artist.tracks.firstOrNull(), heroImg, dp(132))
                if (ch != null && ch.avatarUrl.isNotBlank() && !hasCustomArtistCover(artist.artistName)) {
                    loadImageAsync(ch.avatarUrl, heroImg)
                }
                heroImg.setOnLongClickListener {
                    onEditArtistCover(artist.artistName) { bmp ->
                        if (bmp != null) {
                            heroImg.setImageBitmap(bmp)
                        } else {
                            coverArtManager.bindArtistCover(artist.artistName, artist.tracks.firstOrNull(), heroImg, dp(132))
                        }
                    }
                    true
                }

                plHeader.text = "ÁLBUMES Y PLAYLISTS (${playlists.size})"
                plHeader.setTextColor(fgColor)
                plRecycler.visibility = if (playlists.isEmpty() && ch != null) View.GONE else View.VISIBLE
                plRecycler.adapter = HorizontalPlaylistAdapter(playlists, t)
            }
        }

        private inner class PlaylistHeroVH(val box: LinearLayout) : RecyclerView.ViewHolder(box) {
            val backBtn: TextView = box.findViewWithTag("pl_back_btn")
            val coverImg: ImageView = box.findViewWithTag("pl_cover_img")
            val titleTv: TextView = box.findViewWithTag("pl_title_tv")
            val subTv: TextView = box.findViewWithTag("pl_sub_tv")
            val playBtn: TextView = box.findViewWithTag("pl_play_btn")
            val downloadBtn: TextView = box.findViewWithTag("pl_download_btn")

            fun bind(t: ThemeColors) {
                val artist = activeArtist ?: return
                val displayChannel = activeChannelData?.channelTitle?.ifBlank { artist.artistName } ?: artist.artistName
                val fgColor = binaryTextColor(t)

                backBtn.setTextColor(fgColor)
                backBtn.background = getGlassDrawable(t.isDark)
                backBtn.setOnClickListener { handleBackPressed() }

                titleTv.text = currentPlaylistTitle
                titleTv.setTextColor(fgColor)

                subTv.text = if (isLoadingPlaylistItems) {
                    "$displayChannel · Cargando canciones..."
                } else {
                    "$displayChannel · ${currentPlaylistItems.size} canciones"
                }
                subTv.setTextColor(fgColor)

                coverImg.setBackgroundColor(if (t.isDark) Color.parseColor("#24242E") else Color.parseColor("#E0E0E8"))
                if (currentPlaylistCoverUrl.isNotBlank()) {
                    loadImageAsync(currentPlaylistCoverUrl, coverImg)
                } else {
                    coverImg.setImageDrawable(null)
                }

                playBtn.setTextColor(fgColor)
                (playBtn.background as? GradientDrawable)?.setColor(t.accent)
                playBtn.setOnClickListener {
                    if (currentPlaylistItems.isNotEmpty()) {
                        onPlayYtQueue(currentPlaylistItems, 0, "$displayChannel · $currentPlaylistTitle")
                    }
                }

                downloadBtn.setTextColor(fgColor)
                downloadBtn.background = getGlassDrawable(t.isDark).apply {
                    setStroke(dp(1), t.accent)
                }
                downloadBtn.setOnClickListener {
                    if (currentPlaylistUrl.isNotBlank()) {
                        onDownloadPlaylistUrl(currentPlaylistUrl)
                    }
                }
            }
        }

        private inner class SectionVH(val tv: TextView) : RecyclerView.ViewHolder(tv) {
            fun bind(title: String, t: ThemeColors) {
                tv.text = title
                tv.setTextColor(binaryTextColor(t))
            }
        }

        private inner class EmptyVH(val tv: TextView) : RecyclerView.ViewHolder(tv) {
            fun bind(msg: String, t: ThemeColors) {
                tv.text = msg
                tv.setTextColor(binaryTextColor(t))
            }
        }

        private inner class YtTrackVH(val row: LinearLayout) : RecyclerView.ViewHolder(row) {
            val numTv: TextView = row.findViewWithTag("num_tv")
            val thumbImg: ImageView = row.findViewWithTag("thumb_img")
            val titleTv: TextView = row.findViewWithTag("row_title_tv")

            fun bind(item: RowItem.YtTrack, t: ThemeColors) {
                val fgColor = binaryTextColor(t)
                row.background = getGlassDrawable(t.isDark)
                numTv.text = "${item.index + 1}"
                numTv.setTextColor(fgColor)
                titleTv.text = item.entry["title"].orEmpty()
                titleTv.setTextColor(fgColor)

                val vid = item.entry["id"].orEmpty()
                val vThumb = item.entry["thumbnail"].orEmpty().ifBlank { currentPlaylistCoverUrl }
                thumbImg.setImageDrawable(null)
                thumbImg.setBackgroundColor(if (t.isDark) Color.parseColor("#24242E") else Color.parseColor("#E0E0E8"))
                loadImageAsync(vThumb, thumbImg, vid)

                row.setOnClickListener {
                    onPlayYtQueue(item.queueSource, item.index, item.label)
                }
            }
        }

        private inner class LocalTrackVH(val row: LinearLayout) : RecyclerView.ViewHolder(row) {
            val numTv: TextView = row.findViewWithTag("num_tv")
            val titleTv: TextView = row.findViewWithTag("row_title_tv")

            fun bind(item: RowItem.LocalTrack, t: ThemeColors) {
                val fgColor = binaryTextColor(t)
                row.background = getGlassDrawable(t.isDark)
                numTv.text = "${item.index + 1}"
                numTv.setTextColor(fgColor)
                val (_, cleanTitle) = statsManager.resolveArtistAndTitle(item.file.nameWithoutExtension, item.artistName)
                titleTv.text = cleanTitle
                titleTv.setTextColor(fgColor)
                row.setOnClickListener {
                    onPlayLocalTracks(item.file, item.allLocal, item.artistName)
                }
            }
        }
    }

    private inner class HorizontalPlaylistAdapter(
        private val playlists: List<YtEntry>,
        private val theme: ThemeColors
    ) : RecyclerView.Adapter<HorizontalPlaylistAdapter.PlCardVH>() {

        override fun getItemCount(): Int = playlists.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PlCardVH {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(10))
                layoutParams = RecyclerView.LayoutParams(dp(136), RecyclerView.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                }
            }
            val cover = ImageView(context).apply {
                tag = "card_cover"
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(120), dp(120))
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, dp(120), dp(120), dp(12).toFloat())
                    }
                }
            }
            val title = TextView(context).apply {
                tag = "card_title"
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(2), dp(8), dp(2), 0)
            }
            card.addView(cover)
            card.addView(title)
            return PlCardVH(card, cover, title)
        }

        override fun onBindViewHolder(holder: PlCardVH, position: Int) {
            val pl = playlists[position]
            val plId = pl["id"].orEmpty()
            val plTitle = pl["title"].orEmpty().ifBlank { "Playlist" }
            val plUrl = pl["url"].orEmpty().ifBlank { "https://www.youtube.com/playlist?list=$plId" }
            val knownThumb = playlistThumbCache[plId].orEmpty().ifBlank { pl["thumbnail"].orEmpty() }

            holder.card.background = getGlassDrawable(theme.isDark)
            holder.title.text = plTitle
            holder.title.setTextColor(binaryTextColor(theme))
            holder.cover.setImageDrawable(null)
            holder.cover.setBackgroundColor(if (theme.isDark) Color.parseColor("#24242E") else Color.parseColor("#E0E0E8"))

            if (knownThumb.isNotBlank()) {
                loadImageAsync(knownThumb, holder.cover)
            } else {
                val reqTag = "pl_card_${plId.ifBlank { plUrl }}"
                holder.cover.tag = reqTag
                scope.launch(Dispatchers.IO) {
                    thumbSemaphore.acquire()
                    val resolved = try {
                        repository.resolvePlaylistThumbnail(plUrl, plId)
                    } finally {
                        thumbSemaphore.release()
                    }
                    if (resolved.isNotBlank()) {
                        if (plId.isNotBlank()) playlistThumbCache[plId] = resolved
                        withContext(Dispatchers.Main) {
                            if (holder.cover.tag == reqTag) {
                                loadImageAsync(resolved, holder.cover)
                            }
                        }
                    }
                }
            }

            holder.card.setOnClickListener {
                openPlaylistSection(plId, plTitle, knownThumb, plUrl)
            }
        }

        inner class PlCardVH(
            val card: LinearLayout,
            val cover: ImageView,
            val title: TextView
        ) : RecyclerView.ViewHolder(card)
    }

    private fun createChannelHeroView(): LinearLayout {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.MATCH_PARENT,
                RecyclerView.LayoutParams.WRAP_CONTENT
            )
        }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val backBtn = TextView(context).apply {
            tag = "back_btn"
            text = "← Volver"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        topBar.addView(backBtn)
        box.addView(topBar)

        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6), 0, dp(16))
        }
        val heroImg = ImageView(context).apply {
            tag = "hero_img"
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(132), dp(132))
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, dp(132), dp(132))
                }
            }
        }
        val titleTv = TextView(context).apply {
            tag = "title_tv"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(2))
        }
        val statusTv = TextView(context).apply {
            tag = "status_tv"
            textSize = 12f
            gravity = Gravity.CENTER
        }
        val playAllBtn = TextView(context).apply {
            tag = "play_all_btn"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(22), dp(10), dp(22), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        hero.addView(heroImg)
        hero.addView(titleTv)
        hero.addView(statusTv)
        hero.addView(playAllBtn)
        box.addView(hero)

        val plHeader = TextView(context).apply {
            tag = "pl_header"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(8)
                marginStart = dp(2)
            }
        }
        box.addView(plHeader)

        val plRecycler = RecyclerView(context).apply {
            tag = "pl_recycler"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
        }
        box.addView(plRecycler)

        return box
    }

    private fun createPlaylistHeroView(): LinearLayout {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.MATCH_PARENT,
                RecyclerView.LayoutParams.WRAP_CONTENT
            )
        }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val backBtn = TextView(context).apply {
            tag = "pl_back_btn"
            text = "← Volver al canal"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        topBar.addView(backBtn)
        box.addView(topBar)

        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6), 0, dp(16))
        }
        val coverImg = ImageView(context).apply {
            tag = "pl_cover_img"
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(164), dp(164))
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, dp(164), dp(164), dp(18).toFloat())
                }
            }
        }
        val titleTv = TextView(context).apply {
            tag = "pl_title_tv"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), dp(14), dp(8), dp(4))
        }
        val subTv = TextView(context).apply {
            tag = "pl_sub_tv"
            textSize = 12f
            gravity = Gravity.CENTER
        }
        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        val playBtn = TextView(context).apply {
            tag = "pl_play_btn"
            text = "▶  REPRODUCIR"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) }
        }
        val downloadBtn = TextView(context).apply {
            tag = "pl_download_btn"
            text = "⬇  DESCARGAR"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        actionsRow.addView(playBtn)
        actionsRow.addView(downloadBtn)

        hero.addView(coverImg)
        hero.addView(titleTv)
        hero.addView(subTv)
        hero.addView(actionsRow)
        box.addView(hero)
        return box
    }

    private fun createSectionTextView(): TextView = TextView(context).apply {
        textSize = 12f
        setTypeface(null, Typeface.BOLD)
        letterSpacing = 0.08f
        layoutParams = RecyclerView.LayoutParams(
            RecyclerView.LayoutParams.WRAP_CONTENT,
            RecyclerView.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(10)
            bottomMargin = dp(8)
            marginStart = dp(2)
        }
    }

    private fun createEmptyTextView(): TextView = TextView(context).apply {
        textSize = 13f
        setPadding(dp(6), dp(12), dp(6), dp(12))
        layoutParams = RecyclerView.LayoutParams(
            RecyclerView.LayoutParams.MATCH_PARENT,
            RecyclerView.LayoutParams.WRAP_CONTENT
        )
    }

    private fun createTrackRowView(withThumb: Boolean): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(12), dp(8))
            layoutParams = RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.MATCH_PARENT,
                RecyclerView.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
        }
        val numTv = TextView(context).apply {
            tag = "num_tv"
            textSize = 12f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(26), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        row.addView(numTv)

        if (withThumb) {
            val thumb = ImageView(context).apply {
                tag = "thumb_img"
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply {
                    marginStart = dp(6)
                }
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, dp(46), dp(46), dp(8).toFloat())
                    }
                }
            }
            row.addView(thumb)
        }

        val titleTv = TextView(context).apply {
            tag = "row_title_tv"
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(titleTv)
        return row
    }

    private fun loadImageAsync(urlString: String, imageView: ImageView, videoIdFallback: String = "") {
        val candidates = LinkedHashSet<String>()
        val cleanUrl = urlString.trim()
        if (cleanUrl.isNotBlank()) {
            candidates.add(cleanUrl)
            val webpId = Regex("/vi_webp/([a-zA-Z0-9_-]{11})/").find(cleanUrl)?.groupValues?.getOrNull(1).orEmpty()
            if (webpId.isNotEmpty()) {
                candidates.add("https://i.ytimg.com/vi/$webpId/hqdefault.jpg")
            }
        }
        if (videoIdFallback.length == 11 && !videoIdFallback.startsWith("PL") && !videoIdFallback.startsWith("OL")) {
            candidates.add("https://i.ytimg.com/vi/$videoIdFallback/hqdefault.jpg")
            candidates.add("https://i.ytimg.com/vi/$videoIdFallback/mqdefault.jpg")
        }
        if (candidates.isEmpty()) return

        val reqKey = candidates.first()
        imageView.tag = reqKey

        for (c in candidates) {
            val hit = bitmapCache.get(c)
            if (hit != null && !hit.isRecycled) {
                imageView.setImageBitmap(hit)
                return
            }
        }

        scope.launch(Dispatchers.IO) {
            var bmp: Bitmap? = null
            var winUrl = ""
            for (c in candidates) {
                val decoded = downloadBitmap(c)
                if (decoded != null) {
                    bmp = decoded
                    winUrl = c
                    break
                }
            }
            val finalBmp = bmp ?: return@launch
            bitmapCache.put(winUrl, finalBmp)
            bitmapCache.put(reqKey, finalBmp)

            withContext(Dispatchers.Main) {
                if (imageView.tag == reqKey) {
                    imageView.setImageBitmap(finalBmp)
                }
            }
        }
    }

    private fun downloadBitmap(rawUrl: String): Bitmap? {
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
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (_: Exception) {
                try { conn?.disconnect() } catch (_: Exception) {}
                return null
            }
        }
        return null
    }
}
