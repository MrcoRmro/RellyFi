package com.sdm.music

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.view.animation.AccelerateDecelerateInterpolator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.palette.graphics.Palette
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import android.content.pm.ActivityInfo
import android.media.audiofx.Visualizer
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.content.res.ColorStateList
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest

class MainActivity : AppCompatActivity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var currentTheme: ThemeColors
    private lateinit var viewModel: MainViewModel
    
    private lateinit var mainLayout: CoordinatorLayout
    private lateinit var waveBackgroundView: WaveMeshGradientView
    private lateinit var tabScrollView: SwipePagingScrollView
    private lateinit var pagesContainer: LinearLayout
    
    private lateinit var sectionHome: ScrollView
    private lateinit var sectionPlaylist: LinearLayout
    private lateinit var sectionQueue: LinearLayout
    private lateinit var sectionSearch: LinearLayout
    private lateinit var sectionSettings: LinearLayout
    
    private lateinit var scrollFoldersView: ScrollView
    private lateinit var searchInput: EditText
    private lateinit var playlistFoldersContainer: LinearLayout
    private lateinit var playlistSongsContainer: LinearLayout
    private lateinit var songsListVerticalContainer: LinearLayout
    
    private lateinit var recyclerViewQueue: RecyclerView
    private lateinit var queueAdapter: QueueAdapter
    private lateinit var itemTouchHelper: ItemTouchHelper
    
    private lateinit var txtPlayingFrom: TextView
    private lateinit var mediaStageContainer: FrameLayout
    private lateinit var imgVinyl: VinylDiskView
    private lateinit var tvContainer: FrameLayout
    private lateinit var tvTextureView: TextureView
    private lateinit var tvStaticView: TvStaticView
    private lateinit var tvCrtOverlay: CrtOverlayView
    private lateinit var txtTvSubtitle: TextView
    private lateinit var tvFloatingHud: FrameLayout
    private lateinit var btnTvLyricsToggle: Button
    private lateinit var btnTvFullscreen: Button
    private lateinit var tvFsTransportRow: LinearLayout
    private lateinit var btnTvFsPlayPause: ImageButton
    private lateinit var tvOverlayLayout: LinearLayout
    private lateinit var txtTvStatus: TextView
    private lateinit var btnDownloadClip: Button

    private lateinit var lyricsCardContainer: LinearLayout
    private lateinit var txtLyricsHeader: TextView
    private lateinit var btnToggleLyricsExpand: Button
    private lateinit var btnReloadLyrics: Button
    private lateinit var lyricsScrollView: ScrollView
    private lateinit var lyricsLinesContainer: LinearLayout
    private lateinit var txtTitle: TextView
    private lateinit var txtArtist: TextView
    private lateinit var wavySeekBar: WavySeekBar
    private lateinit var txtCurrentTime: TextView
    private lateinit var txtTotalTime: TextView
    private lateinit var btnPrev: ImageButton
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnShuffle: Button
    private lateinit var btnFavRadial: RadialLikeButton
    private lateinit var btnLoop: Button
    private lateinit var dotLoop: View
    private lateinit var btnQueueInPlayer: ImageButton
    
    private lateinit var btnAddToPlaylist: Button
    private lateinit var txtFypHeader: TextView
    private lateinit var fypContainer: LinearLayout
    
    private lateinit var txtFoldersHeader: TextView
    private lateinit var txtFolderTitle: TextView
    private lateinit var btnBackFolder: Button
    private lateinit var btnSelectMode: Button
    private lateinit var btnDeleteSelected: ImageButton
    private lateinit var selectionActionsScroll: HorizontalScrollView
    private lateinit var selectionActionsBar: LinearLayout
    private lateinit var btnSelectAll: Button
    private lateinit var btnAddSelectedToPlaylist: Button
    private lateinit var btnRenameSelected: Button
    private lateinit var btnCrearPlaylist: Button
    private lateinit var txtQueueHeader: TextView
    private lateinit var txtSearchHeader: TextView
    private lateinit var inputYtSearch: EditText
    private lateinit var btnDoSearch: Button
    private lateinit var btnDownloadPlaylist: Button
    private lateinit var txtDownloadQueueStatus: TextView
    private lateinit var resultContainer: LinearLayout
    private lateinit var txtSettingsHeader: TextView
    private lateinit var switchCrossfade: Switch
    private lateinit var btnOpcionesDescarga: Button
    private lateinit var btnSleepTimer: Button
    private lateinit var btnCambiarTema: Button
    
    private lateinit var bottomNavGlass: LinearLayout
    private lateinit var btnHomeNav: Button
    private lateinit var btnPlaylistsNav: Button
    private lateinit var btnSettingsNav: Button
    private lateinit var homeSearchToggleCard: LinearLayout
    private lateinit var txtHomeSearchToggleLabel: TextView
    private lateinit var txtHomeSearchToggleArrow: TextView
    private lateinit var homeSearchCollapsibleContainer: FrameLayout
    private var isHomeSearchExpanded: Boolean = false
    private var lastPendingDownloadsCount: Int = 0

    private var musicService: MusicPlaybackService? = null
    private var isServiceBound: Boolean = false
    private var isTvLyricsEnabled: Boolean = true
    private var isLyricsExpanded: Boolean = false





    private var isAutoDownloadVideoEnabled: Boolean = true
    private var isStreamOnlyEnabled: Boolean = false

    private var liveVideoThemeController: LiveVideoThemeController? = null
    private var liveThemeAnimator: ValueAnimator? = null
    private var lastLiveThemeUpdateMs: Long = 0L
    private var hasPendingFullUiSync: Boolean = false
    private var isCrossfadeEnabled: Boolean = false
    private var mapPlaylists: MutableMap<String, List<String>> = mutableMapOf()
    private var dynamicThemeMode: DynamicThemeMode = DynamicThemeMode.DARK
    private val isDynamicThemeEnabled: Boolean get() = dynamicThemeMode.isDynamic
    private var lastAppliedGlassDark: Boolean? = null
    private var savedStaticTheme: ThemeColors? = null

    private lateinit var coverArtManager: CoverArtManager
    private lateinit var usageStatsManager: UsageStatsManager
    private lateinit var homeSectionsBuilder: HomeSectionsBuilder
    private lateinit var nowPlayingSheet: NowPlayingSheetLayout
    private lateinit var contentFrame: FrameLayout
    private lateinit var homeContent: LinearLayout
    private lateinit var homeHeaderTitle: TextView
    private lateinit var homePlaylistsSlot: FrameLayout
    private lateinit var homeRecommendationsSlot: FrameLayout
    private lateinit var homeArtistsSlot: FrameLayout
    private lateinit var homeStatsSlot: FrameLayout
    private var artistChannelOverlay: FrameLayout? = null
    private var activeArtistChannelStat: UsageStatsManager.ArtistStat? = null
    private var statusBarTopInsetPx: Int = 0
    private var currentSheetSlideProgress: Float = 0f
    private var isSyncingFromServiceBind: Boolean = false
    private val pickCoverLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) {
            coverArtManager.pendingEditRequest = null
            return@registerForActivityResult
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val ok = coverArtManager.applyPickedImage(uri)
            withContext(Dispatchers.Main) {
                if (!ok) {
                    Toast.makeText(this@MainActivity, "No se pudo cargar la imagen seleccionada", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    private val handler = Handler(Looper.getMainLooper())

    private val playbackListener = object : MusicPlaybackService.PlaybackListener {
        override fun onTrackChanged(songPath: String, index: Int, title: String, playlistName: String) {
            flushPendingListenTime()
            lastListenTickRealtimeMs = 0L
            resetBarraReproduccionCambioTema()
            currentIndex = index
            nombrePlaylistActual = playlistName
            txtTitle.text = title
            txtArtist.text = "Playlist: $playlistName"
            if (::imgVinyl.isInitialized) {
                imgVinyl.syncWaveColors(currentTheme.accent, currentTheme.w2c1, triggerPulse = true)
            }

            val isStream = songPath.startsWith("LIVE_STREAM|") || songPath.startsWith("PENDING_YT|")
            if (isStream) {
                val rawTitle = songPath.split("|").getOrNull(2).orEmpty()
                val estaEnFavs = mapPlaylists["Mi favs"]?.any { it.contains(rawTitle, ignoreCase = true) } == true
                btnFavRadial.setLikedState(estaEnFavs)
            } else {
                btnFavRadial.setLikedState(viewModel.isSongLiked(songPath))
            }

            if (::nowPlayingSheet.isInitialized) {
                val playing = musicService?.isPlaying() == true
                nowPlayingSheet.updateNowPlayingMeta(title, playlistName, null, playing)
                nowPlayingSheet.updateMiniProgress(0f)
                if (!isStream) {
                    val trackFile = File(songPath)
                    if (trackFile.exists()) {
                        coverArtManager.bindTrackCover(trackFile, nowPlayingSheet.miniCoverView, dp(46))
                    } else {
                        nowPlayingSheet.miniCoverView.setImageBitmap(null)
                    }
                } else {
                    nowPlayingSheet.miniCoverView.setImageBitmap(null)
                    lifecycleScope.launch {
                        val thumbBmp = getOrFetchQueueThumbnail(songPath)
                        if (thumbBmp != null && playlistActual.getOrNull(currentIndex) == songPath) {
                            nowPlayingSheet.miniCoverView.setImageBitmap(thumbBmp)
                            if (!isTvMode) {
                                extraerTemaDinamicoDeCaratula(thumbBmp)
                            }
                        }
                    }
                }
            }

            if (!isSyncingFromServiceBind && !songPath.startsWith("PENDING_YT|")) {
                val statKey = if (songPath.startsWith("LIVE_STREAM|")) {
                    songPath.split("|").getOrNull(4).orEmpty().ifBlank { title }
                } else {
                    songPath
                }
                if (statKey != lastRecordedStatTrackKey) {
                    lastRecordedStatTrackKey = statKey
                    recordTrackStartedAsync(songPath, title, playlistName)
                }
            }

            if (isTvMode) {
                loadVideoForCurrentTrack()
            } else {
                releaseVideoPlayer()
            }

            loadLyricsForTrack(songPath, title)
            viewModel.triggerFypForSong(songPath, title)
            if (::queueAdapter.isInitialized) queueAdapter.notifyDataSetChanged()
        }

        override fun onPlaybackStateChanged(isPlaying: Boolean) {
            if (::nowPlayingSheet.isInitialized) {
                nowPlayingSheet.miniPlayPauseBtn.setImageResource(
                    if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
                )
            }
            if (isPlaying) {
                btnPlayPause.setImageResource(android.R.drawable.ic_media_pause)
                if (::btnTvFsPlayPause.isInitialized) btnTvFsPlayPause.setImageResource(android.R.drawable.ic_media_pause)
                wavySeekBar.isWaving = true
                imgVinyl.isSpinning = true
                imgVinyl.syncWaveColors(currentTheme.accent, currentTheme.w2c1, triggerPulse = true)
                if (!isTvMode && isDynamicThemeEnabled) {
                    imgVinyl.bitmap?.let { extraerTemaDinamicoDeCaratula(it) }
                }
                startAudioVisualizer()
                if (isTvMode && isVideoPrepared) {
                    try { videoMediaPlayer?.let { vp -> if (!vp.isPlaying) vp.start() } } catch (_: Exception) {}
                }
            } else {
                flushPendingListenTime()
                lastListenTickRealtimeMs = 0L
                btnPlayPause.setImageResource(android.R.drawable.ic_media_play)
                if (::btnTvFsPlayPause.isInitialized) btnTvFsPlayPause.setImageResource(android.R.drawable.ic_media_play)
                wavySeekBar.isWaving = false
                imgVinyl.isSpinning = false
                stopAudioVisualizer()
                if (isVideoPrepared) {
                    try { videoMediaPlayer?.pause() } catch (_: Exception) {}
                }
            }
        }

        override fun onDurationReady(durationMs: Int) {
            txtTotalTime.text = formatTime(durationMs)
        }

        override fun onAlbumArtLoaded(bitmap: Bitmap?) {
            val currentPath = playlistActual.getOrNull(currentIndex)
            if (currentPath != null &&
                !currentPath.startsWith("LIVE_STREAM|") &&
                !currentPath.startsWith("PENDING_YT|") &&
                hasCustomTrackCover(currentPath)
            ) {
                lifecycleScope.launch(Dispatchers.IO) {
                    val customBmp = coverArtManager.resolveTrackBitmap(File(currentPath), 600)
                    withContext(Dispatchers.Main) {
                        if (playlistActual.getOrNull(currentIndex) == currentPath) {
                            imgVinyl.bitmap = customBmp
                            if (::nowPlayingSheet.isInitialized) {
                                nowPlayingSheet.updateNowPlayingMeta(
                                    txtTitle.text.toString(),
                                    nombrePlaylistActual,
                                    customBmp,
                                    musicService?.isPlaying() == true
                                )
                            }
                            if (!isTvMode) extraerTemaDinamicoDeCaratula(customBmp)
                        }
                    }
                }
                return
            }

            imgVinyl.bitmap = bitmap
            imgVinyl.syncWaveColors(currentTheme.accent, currentTheme.w2c1, triggerPulse = true)
            if (bitmap != null) {
                if (::nowPlayingSheet.isInitialized) {
                    nowPlayingSheet.updateNowPlayingMeta(
                        txtTitle.text.toString(),
                        nombrePlaylistActual,
                        bitmap,
                        musicService?.isPlaying() == true
                    )
                }
                if (!isTvMode) {
                    extraerTemaDinamicoDeCaratula(bitmap)
                }
            } else if (!isTvMode && currentPath != null && !currentPath.startsWith("LIVE_STREAM|") && !currentPath.startsWith("PENDING_YT|")) {
                lifecycleScope.launch(Dispatchers.IO) {
                    val fallbackBmp = coverArtManager.resolveTrackBitmap(File(currentPath), 300)
                    withContext(Dispatchers.Main) {
                        if (fallbackBmp != null && playlistActual.getOrNull(currentIndex) == currentPath) {
                            extraerTemaDinamicoDeCaratula(fallbackBmp)
                        }
                    }
                }
            }
        }

        override fun onQueueUpdated(newList: MutableList<String>, currentIndex: Int) {
            playlistActual = newList
            this@MainActivity.currentIndex = currentIndex
            if (::queueAdapter.isInitialized) queueAdapter.updateList(playlistActual) else precargarCaratulasCola(playlistActual)
        }

        override fun onPlayerStopped() {
            flushPendingListenTime()
            lastListenTickRealtimeMs = 0L
            lastRecordedStatTrackKey = null
            releaseVideoPlayer()
            playlistActual.clear()
            currentIndex = 0
            nombrePlaylistActual = "General"
            txtTitle.text = "Selecciona una pista"
            txtArtist.text = "Lista de Reproduccion"
            txtCurrentTime.text = "00:00"
            txtTotalTime.text = "00:00"
            wavySeekBar.progress = 0f
            wavySeekBar.isWaving = false
            imgVinyl.isSpinning = false
            imgVinyl.bitmap = null
            btnPlayPause.setImageResource(android.R.drawable.ic_media_play)
            if (::nowPlayingSheet.isInitialized) {
                nowPlayingSheet.updateNowPlayingMeta("Sin reproducción", "Toca para abrir el reproductor", null, false)
                nowPlayingSheet.miniCoverView.setImageBitmap(null)
                nowPlayingSheet.updateMiniProgress(0f)
            }
            if (isTvMode) loadVideoForCurrentTrack()
            if (::queueAdapter.isInitialized) queueAdapter.updateList(playlistActual) else precargarCaratulasCola(playlistActual)
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? MusicPlaybackService.LocalBinder ?: return
            musicService = binder.getService().also { srv ->
                isServiceBound = true
                srv.isCrossfadeEnabled = isCrossfadeEnabled
                srv.isLooping = isLooping
                isSyncingFromServiceBind = true
                srv.setPlaybackListener(playbackListener)
                isSyncingFromServiceBind = false

                if (pendingPlayRequest) {
                    pendingPlayRequest = false
                    reproducirCancionActual()
                } else if (srv.playlist.isNotEmpty()) {
                    playlistActual = srv.playlist
                    nombrePlaylistActual = srv.playlistName
                    if (::queueAdapter.isInitialized) queueAdapter.updateList(playlistActual)
                    playbackListener.onPlaybackStateChanged(srv.isPlaying())
                    val dur = srv.getDuration()
                    if (dur > 0) playbackListener.onDurationReady(dur)
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isServiceBound = false
            musicService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            windowManager.defaultDisplay.supportedModes.maxByOrNull { it.refreshRate }?.let { maxMode ->
                val layoutParams = window.attributes
                layoutParams.preferredDisplayModeId = maxMode.modeId
                window.attributes = layoutParams
            }
        }
        
        viewModel = ViewModelProvider(this)[MainViewModel::class.java]

        val permsToRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            permsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permsToRequest.add(Manifest.permission.RECORD_AUDIO)
        }
        if (permsToRequest.isNotEmpty()) {
            requestPermissions(permsToRequest.toTypedArray(), 1)
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    isTvFullscreen -> exitTvFullscreen()
                    ::nowPlayingSheet.isInitialized && nowPlayingSheet.state == NowPlayingSheetLayout.SheetState.EXPANDED && nowPlayingSheet.isQueueVisible -> nowPlayingSheet.hideQueue()
                    ::nowPlayingSheet.isInitialized && nowPlayingSheet.state == NowPlayingSheetLayout.SheetState.EXPANDED -> nowPlayingSheet.collapse()
                    artistChannelControllerInstance?.handleBackPressed() == true -> Unit
                    isHomeSearchExpanded -> setHomeSearchExpanded(false)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) { window.setDecorFitsSystemWindows(false) } 
        else { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION }
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        prefs = getSharedPreferences("SDM_SESSION", Context.MODE_PRIVATE)
        isCrossfadeEnabled = prefs.getBoolean("CROSSFADE", false)
        isAutoDownloadVideoEnabled = prefs.getBoolean("AUTO_DOWNLOAD_VIDEO", true)
        isStreamOnlyEnabled = prefs.getBoolean("STREAM_ONLY_MODE", false)
        val savedThemeName = prefs.getString("APP_THEME", DynamicThemeMode.DARK.prefKey) ?: DynamicThemeMode.DARK.prefKey
        dynamicThemeMode = DynamicThemeMode.fromPref(savedThemeName)
        currentTheme = if (dynamicThemeMode.isDynamic) {
            buildDynamicThemeColors(Color.parseColor("#D50000"), Color.parseColor("#880E4F"), dynamicThemeMode.forcedDark)
        } else {
            THEMES[savedThemeName] ?: THEMES["Blanco con rojo"]!!
        }

        val statusResId = resources.getIdentifier("status_bar_height", "dimen", "android")
        statusBarTopInsetPx = if (statusResId > 0) resources.getDimensionPixelSize(statusResId) else dp(28)

        coverArtManager = CoverArtManager(this, getBaseMusicDirectory())
        usageStatsManager = UsageStatsManager(this)
        homeSectionsBuilder = HomeSectionsBuilder(this, coverArtManager, usageStatsManager, ::dp)

        mainLayout = CoordinatorLayout(this)
        waveBackgroundView = WaveMeshGradientView(this).apply { theme = currentTheme }
        mainLayout.addView(waveBackgroundView, CoordinatorLayout.LayoutParams(CoordinatorLayout.LayoutParams.MATCH_PARENT, CoordinatorLayout.LayoutParams.MATCH_PARENT))
        
        crearPantallaReproductor()
        updateUIColors(currentTheme)
        setContentView(mainLayout)
        YtDlpConcurrencyGuard.markUiStarted()
        actualizarBarraProgreso()

        liveVideoThemeController = LiveVideoThemeController(lifecycleScope) { primary, secondary, _, _ ->
            if (isTvMode && isDynamicThemeEnabled && isVideoPrepared) {
                val liveTheme = buildDynamicThemeColors(primary, secondary, dynamicThemeMode.forcedDark)
                currentTheme = liveTheme
                hasPendingFullUiSync = true
                updateLiveThemeColors(liveTheme)
            }
        }

        lifecycleScope.launch {
            viewModel.playlists.collect { playlists ->
                val tempMap = playlists.filterKeys { !it.startsWith(".") }.toMutableMap()
                val fRecien = java.io.File(getExternalFilesDir(null), "Base-Musica/Recien agregados")
                if (fRecien.exists() && !tempMap.containsKey("Recien agregados")) {
                    tempMap["Recien agregados"] = emptyList()
                }
                viewModel.downloadProgress.value.keys.forEach {
                    if (!it.startsWith(".") && !tempMap.containsKey(it)) {
                        tempMap[it] = emptyList()
                    }
                }
                mapPlaylists = tempMap
                renderizarListaDeCarpetas()
                playlistsController.invalidateLibraryCache()
                refreshHomeSections()
                if (playlistActual.isEmpty() && mapPlaylists.isNotEmpty()) {
                    val inicial = mapPlaylists.entries.firstOrNull { it.value.isNotEmpty() }
                        ?: mapPlaylists.entries.first()
                    nombrePlaylistActual = inicial.key
                    playlistActual = inicial.value.toMutableList()
                    currentIndex = 0
                    if (::queueAdapter.isInitialized) queueAdapter.updateList(playlistActual)
                    playlistActual.firstOrNull()?.let { firstPath ->
                        val previewTitle = firstPath.substringAfterLast("/").substringBeforeLast(".").replace("_", " ")
                        txtTitle.text = previewTitle
                        txtArtist.text = "Playlist: $nombrePlaylistActual"
                        if (::nowPlayingSheet.isInitialized) {
                            nowPlayingSheet.updateNowPlayingMeta(previewTitle, nombrePlaylistActual, null, false)
                            val f = File(firstPath)
                            if (f.exists()) {
                                coverArtManager.bindTrackCover(f, nowPlayingSheet.miniCoverView, dp(46))
                            }
                        }
                    }
                }
            }
        }

        lifecycleScope.launch {
            viewModel.fypHeaderLabel.collect { label ->
                if (::txtFypHeader.isInitialized) {
                    txtFypHeader.text = label
                }
            }
        }
        lifecycleScope.launch {
            viewModel.fypRecommendations.collect { recs ->
                val esModoRadioEnVivo = (nombrePlaylistActual == "Recomendados" || nombrePlaylistActual == "Búsqueda YouTube") &&
                    playlistActual.any { it.startsWith("LIVE_STREAM|") || it.startsWith("PENDING_YT|") }

                if (esModoRadioEnVivo && recs.isNotEmpty()) {
                    val nuevosPendientes = recs.mapNotNull { item ->
                        val vid = item["id"].orEmpty()
                        val title = item["title"].orEmpty().replace("|", "-").trim()
                        val thumb = item["thumbnail"].orEmpty()
                        if (vid.isNotBlank() && title.isNotBlank()) {
                            "PENDING_YT|$vid|$title|$thumb|https://www.youtube.com/watch?v=$vid"
                        } else null
                    }
                    if (nuevosPendientes.isNotEmpty()) {
                        val srv = musicService
                        if (srv != null) {
                            srv.appendToQueue(nuevosPendientes)
                        } else {
                            for (p in nuevosPendientes) {
                                val vid = p.split("|").getOrNull(1)
                                if (!vid.isNullOrBlank() && playlistActual.none { it.contains(vid) }) {
                                    playlistActual.add(p)
                                }
                            }
                            if (::queueAdapter.isInitialized) queueAdapter.updateList(playlistActual) else precargarCaratulasCola(playlistActual)
                        }
                    }
                }
                fypContainer.removeAllViews()
                if (recs.isEmpty()) {
                    txtFypHeader.visibility = View.GONE
                    fypContainer.visibility = View.GONE
                    return@collect
                }
                txtFypHeader.visibility = View.VISIBLE
                fypContainer.visibility = View.VISIBLE
                txtFypHeader.text = viewModel.fypHeaderLabel.value.ifBlank { "Canciones recomendadas" }
                txtFypHeader.tag = "FYP_HEADER"
                txtFypHeader.applyContrastingText(currentTheme.isDark)
                for (item in recs) {
                    val vid = item["id"] ?: ""
                    val vtitle = item["title"] ?: ""
                    val vthumb = item["thumbnail"] ?: ""
                    
                    val row = LinearLayout(this@MainActivity).apply { 
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(25, 25, 25, 25)
                        background = getGlassDrawable(currentTheme.isDark)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 8, 0, 8) } 
                    }
                    val imgC = ImageView(this@MainActivity).apply { 
                        layoutParams = LinearLayout.LayoutParams(130, 130).apply { setMargins(0, 0, 30, 0) }
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        clipToOutline = true
                        outlineProvider = SharedOutlines.round20
                        setBackgroundColor(Color.parseColor(if(currentTheme.isDark) "#2A2A2A" else "#E0E0E0")) 
                    }
                    loadExternalImageAsync(vthumb, imgC)
                    val txtN = TextView(this@MainActivity).apply { 
                        text = vtitle
                        textSize = 15f
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        applyContrastingText(currentTheme.isDark)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) 
                    }
                    row.addView(imgC)
                    row.addView(txtN)
                    row.setOnClickListener {
                        reproducirDesdeYoutube(
                            vid = vid,
                            vtitle = vtitle,
                            vthumb = vthumb,
                            origen = "Recomendados",
                            irAInicio = false
                        )
                    }
                    fypContainer.addView(row)
                }
            }
        }

        lifecycleScope.launch {
            viewModel.downloadProgress.collect { progressMap ->
                for (i in 0 until playlistFoldersContainer.childCount) {
                    val child = playlistFoldersContainer.getChildAt(i)
                    if (child is FrameLayout && child.tag != null) {
                        val folderName = child.tag as String
                        (child.getChildAt(0) as? WaveFillView)?.progress = progressMap[folderName] ?: 0f
                    }
                }
            }
        }

        lifecycleScope.launch {
            viewModel.isFypLoading.collect { isLoading ->
                if (isLoading) {
                    fypContainer.removeAllViews()
                    txtFypHeader.visibility = View.VISIBLE
                    fypContainer.visibility = View.VISIBLE
                    txtFypHeader.text = "Buscando recomendaciones..."
                    txtFypHeader.applyContrastingText(currentTheme.isDark)
                    fypContainer.addView(TextView(this@MainActivity).apply { 
                        text = "Analizando canción y buscando recomendaciones..."; 
                        gravity = Gravity.CENTER; 
                        setPadding(0, 40, 0, 40); 
                        applyContrastingText(currentTheme.isDark) 
                    })
                }
            }
        }

        lifecycleScope.launch {
            viewModel.pendingDownloadsCount.collect { count ->
                lastPendingDownloadsCount = count
                if (::txtDownloadQueueStatus.isInitialized) {
                    if (count > 0) {
                        txtDownloadQueueStatus.visibility = View.VISIBLE
                        txtDownloadQueueStatus.text = "Descargando $count canciones en segundo plano"
                        if (::txtHomeSearchToggleLabel.isInitialized && !isHomeSearchExpanded) {
                            txtHomeSearchToggleLabel.text = "Buscar o descargar... ($count en cola)"
                        }
                    } else {
                        txtDownloadQueueStatus.visibility = View.GONE
                        if (::txtHomeSearchToggleLabel.isInitialized && !isHomeSearchExpanded) {
                            txtHomeSearchToggleLabel.text = "Buscar canción o descargar playlist..."
                        }
                        viewModel.loadLocalMusic()
                    }
                }
            }
        }
        aplicarMargenBarraNavegacionInferior()
        UpdateChecker.verificarActualizacion(this)
        solicitarExencionBateria()
    }


    private fun animateThemeTransition(newTheme: ThemeColors) {
        liveThemeAnimator?.cancel()
        val oldTheme = currentTheme; val animator = ValueAnimator.ofFloat(0f, 1f); animator.duration = 600; val eval = ArgbEvaluator()
        animator.addUpdateListener { anim ->
            val f = anim.animatedFraction
            val tempTheme = ThemeColors(
                eval.evaluate(f, oldTheme.bgBase, newTheme.bgBase) as Int, eval.evaluate(f, oldTheme.w1c1, newTheme.w1c1) as Int, eval.evaluate(f, oldTheme.w1c2, newTheme.w1c2) as Int, eval.evaluate(f, oldTheme.w2c1, newTheme.w2c1) as Int, eval.evaluate(f, oldTheme.w2c2, newTheme.w2c2) as Int, eval.evaluate(f, oldTheme.w3c, newTheme.w3c) as Int,
                eval.evaluate(f, oldTheme.textPrimary, newTheme.textPrimary) as Int, eval.evaluate(f, oldTheme.textSecondary, newTheme.textSecondary) as Int, eval.evaluate(f, oldTheme.accent, newTheme.accent) as Int, eval.evaluate(f, oldTheme.accentDark, newTheme.accentDark) as Int, eval.evaluate(f, oldTheme.accentLight, newTheme.accentLight) as Int,
                eval.evaluate(f, oldTheme.cardBg, newTheme.cardBg) as Int, eval.evaluate(f, oldTheme.navBg, newTheme.navBg) as Int, newTheme.isDark
            )
            updateUIColors(tempTheme)
        }
        animator.start(); currentTheme = newTheme; if (::imgVinyl.isInitialized) imgVinyl.syncWaveColors(newTheme.accent, newTheme.w2c1, triggerPulse = true)
    }

    private fun animateLiveVideoTheme(newTheme: ThemeColors) {
        liveThemeAnimator?.cancel()
        hasPendingFullUiSync = true
        val startTheme = currentTheme
        val eval = ArgbEvaluator()
        liveThemeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 450L
            addUpdateListener { anim ->
                val f = anim.animatedFraction
                val stepTheme = ThemeColors(
                    bgBase = eval.evaluate(f, startTheme.bgBase, newTheme.bgBase) as Int,
                    w1c1 = eval.evaluate(f, startTheme.w1c1, newTheme.w1c1) as Int,
                    w1c2 = eval.evaluate(f, startTheme.w1c2, newTheme.w1c2) as Int,
                    w2c1 = eval.evaluate(f, startTheme.w2c1, newTheme.w2c1) as Int,
                    w2c2 = eval.evaluate(f, startTheme.w2c2, newTheme.w2c2) as Int,
                    w3c = eval.evaluate(f, startTheme.w3c, newTheme.w3c) as Int,
                    textPrimary = newTheme.textPrimary,
                    textSecondary = newTheme.textSecondary,
                    accent = eval.evaluate(f, startTheme.accent, newTheme.accent) as Int,
                    accentDark = eval.evaluate(f, startTheme.accentDark, newTheme.accentDark) as Int,
                    accentLight = eval.evaluate(f, startTheme.accentLight, newTheme.accentLight) as Int,
                    cardBg = eval.evaluate(f, startTheme.cardBg, newTheme.cardBg) as Int,
                    navBg = eval.evaluate(f, startTheme.navBg, newTheme.navBg) as Int,
                    isDark = newTheme.isDark
                )
                currentTheme = stepTheme
                updateLiveThemeColors(stepTheme)
            }
            start()
        }
    }

    private fun updateLiveThemeColors(t: ThemeColors) {
        waveBackgroundView.theme = t; artistChannelControllerInstance?.applyTheme(t)
        wavySeekBar.setColors(t.accentLight, t.accent, t.accentDark)

        (btnPrev.background as? GradientDrawable)?.setColor(t.accentLight)
        (btnPlayPause.background as? GradientDrawable)?.setColor(t.accent)
        (btnNext.background as? GradientDrawable)?.setColor(t.accentLight)
        (bottomNavGlass.background as? GradientDrawable)?.setColor(t.navBg)

        if (isLooping) {
            (dotLoop.background as? GradientDrawable)?.setColor(t.accent)
            dotLoop.invalidate()
        }

        val iconTint = if (t.isDark) Color.WHITE else Color.BLACK
        btnPrev.setColorFilter(iconTint)
        btnNext.setColorFilter(iconTint)

        txtPlayingFrom.setTextColor(t.textPrimary)
        txtTitle.setTextColor(t.textPrimary)
        txtArtist.setTextColor(t.textSecondary)
        txtCurrentTime.setTextColor(t.textPrimary)
        txtTotalTime.setTextColor(t.textPrimary)
        btnShuffle.setTextColor(t.textPrimary)
        btnLoop.setTextColor(t.textPrimary)
        btnHomeNav.setTextColor(t.textPrimary)
        btnPlaylistsNav.setTextColor(t.textPrimary)
        btnSettingsNav.setTextColor(t.textPrimary)
        val polarityChanged = lastAppliedGlassDark != t.isDark
        if (polarityChanged) lastAppliedGlassDark = t.isDark
        if (::homeSearchToggleCard.isInitialized) {
            if (polarityChanged) {
                homeSearchToggleCard.background = getGlassDrawable(t.isDark)
                sectionSearch.background = getGlassDrawable(t.isDark)
            }
            txtHomeSearchToggleLabel.setTextColor(t.textPrimary)
            txtHomeSearchToggleArrow.setTextColor(t.accent)
        }
        updateQueueInPlayerButton(t)

        if (::btnAddToPlaylist.isInitialized) {
            btnAddToPlaylist.setTextColor(t.textPrimary)
            (btnAddToPlaylist.background as? GradientDrawable)?.setColor(
                if (t.isDark) Color.parseColor("#4D000000") else Color.parseColor("#66FFFFFF")
            )
        }
        if (::txtFypHeader.isInitialized) {
            txtFypHeader.setTextColor(t.textPrimary)
        }

        btnFavRadial.themeColors = t
        imgVinyl.syncWaveColors(t.accent, t.w2c1, triggerPulse = false)
        if (::lyricsCardContainer.isInitialized) {
            if (polarityChanged) lyricsCardContainer.background = getGlassDrawable(t.isDark)
            val headerRow = lyricsCardContainer.getChildAt(0) as? LinearLayout
            if (headerRow != null) {
                for (i in 0 until headerRow.childCount) {
                    (headerRow.getChildAt(i) as? TextView)?.applyContrastingText(t.isDark)
                }
            }
            refreshLyricsHighlight(forceScroll = false)
        }
        if (::homeHeaderTitle.isInitialized) {
            homeHeaderTitle.setTextColor(t.textPrimary)
        }
        applyThemeToHomeSections(t)
        updateNowPlayingSheetTheme(t)
    
        
    
        if (::contentFrame.isInitialized) contentFrame.applyMonoTextTree(t.isDark)
    }

    private fun updateUIColors(t: ThemeColors) {
        hasPendingFullUiSync = false
        waveBackgroundView.theme = t; artistChannelControllerInstance?.applyTheme(t)
        txtPlayingFrom.applyContrastingText(t.isDark); imgVinyl.holeColor = t.bgBase; imgVinyl.syncWaveColors(t.accent, t.w2c1, triggerPulse = false); txtTitle.applyContrastingText(t.isDark); txtArtist.applyContrastingText(t.isDark)
        wavySeekBar.setColors(t.accentLight, t.accent, t.accentDark); txtCurrentTime.applyContrastingText(t.isDark); txtTotalTime.applyContrastingText(t.isDark)
        btnPrev.background = GradientDrawable().apply { setColor(t.accentLight); cornerRadius = 80f }; btnPrev.setColorFilter(if (t.isDark) Color.WHITE else Color.BLACK)
        btnPlayPause.background = GradientDrawable().apply { setColor(t.accent); cornerRadius = 50f }; btnPlayPause.setColorFilter(Color.WHITE)
        btnNext.background = GradientDrawable().apply { setColor(t.accentLight); cornerRadius = 80f }; btnNext.setColorFilter(if (t.isDark) Color.WHITE else Color.BLACK)
        btnShuffle.applyContrastingText(t.isDark); btnLoop.applyContrastingText(t.isDark)
        (dotLoop.background as GradientDrawable).setColor(if (isLooping) t.accent else Color.TRANSPARENT); dotLoop.invalidate()
        btnFavRadial.themeColors = t
        
        if (::lyricsCardContainer.isInitialized) {
            lyricsCardContainer.background = getGlassDrawable(t.isDark)
            val headerRow = lyricsCardContainer.getChildAt(0) as? LinearLayout
            if (headerRow != null) {
                for (i in 0 until headerRow.childCount) {
                    (headerRow.getChildAt(i) as? TextView)?.applyContrastingText(t.isDark)
                }
            }
            refreshLyricsHighlight(forceScroll = false)
        }
        if (::btnAddToPlaylist.isInitialized) {
            btnAddToPlaylist.applyContrastingText(t.isDark)
            btnAddToPlaylist.background = getGlassDrawable(t.isDark)
        }
        txtFypHeader.applyContrastingText(t.isDark)
        for(i in 0 until fypContainer.childCount){ 
            val row = fypContainer.getChildAt(i) as? LinearLayout ?: continue
            row.background = getGlassDrawable(t.isDark)
            (row.getChildAt(1) as? TextView)?.applyContrastingText(t.isDark) 
        }

        if (::homeHeaderTitle.isInitialized) {
            homeHeaderTitle.applyContrastingText(t.isDark)
        }
        applyThemeToHomeSections(t)
        updateNowPlayingSheetTheme(t)
        
        searchInput.applyContrastingInput(t.isDark); searchInput.background = getGlassDrawable(t.isDark)
        txtFoldersHeader.applyContrastingText(t.isDark); txtFolderTitle.applyContrastingText(t.isDark)
        btnBackFolder.applyContrastingText(t.isDark); btnSelectMode.applyContrastingText(t.isDark); btnDeleteSelected.setColorFilter(if (t.isDark) Color.WHITE else Color.BLACK)
        if (::btnSelectAll.isInitialized) {
            btnSelectAll.applyContrastingText(t.isDark); btnSelectAll.background = getGlassDrawable(t.isDark)
            btnAddSelectedToPlaylist.applyContrastingText(t.isDark); btnAddSelectedToPlaylist.background = getGlassDrawable(t.isDark)
            btnRenameSelected.applyContrastingText(t.isDark); btnRenameSelected.background = getGlassDrawable(t.isDark)
            btnDeleteSelected.background = getGlassDrawable(t.isDark)
        }
        txtQueueHeader.applyContrastingText(t.isDark)
        txtSearchHeader.applyContrastingText(t.isDark)
        inputYtSearch.applyContrastingInput(t.isDark); inputYtSearch.background = getGlassDrawable(t.isDark)
        btnDoSearch.applyContrastingText(t.isDark); resultContainer.background = getGlassDrawable(t.isDark)
        if (::btnDownloadPlaylist.isInitialized) {
            btnDownloadPlaylist.applyContrastingText(t.isDark)
            btnDownloadPlaylist.background = getGlassDrawable(t.isDark)
        }
        if (::txtDownloadQueueStatus.isInitialized) {
            txtDownloadQueueStatus.applyContrastingText(t.isDark)
            txtDownloadQueueStatus.background = getGlassDrawable(t.isDark)
        }
        
        txtSettingsHeader.applyContrastingText(t.isDark)
        switchCrossfade.applyContrastingText(t.isDark)
        if (::btnOpcionesDescarga.isInitialized) {
            btnOpcionesDescarga.background = getGlassDrawable(t.isDark)
            btnOpcionesDescarga.applyContrastingText(t.isDark)
        }
        btnSleepTimer.background = getGlassDrawable(t.isDark); btnSleepTimer.applyContrastingText(t.isDark)
        btnCrearPlaylist.background = getGlassDrawable(t.isDark); btnCrearPlaylist.applyContrastingText(t.isDark)
        btnCambiarTema.background = getGlassDrawable(t.isDark); btnCambiarTema.applyContrastingText(t.isDark)
        bottomNavGlass.background = GradientDrawable().apply { setColor(t.navBg); cornerRadius = 80f; setStroke(2, Color.parseColor(if(t.isDark) "#44FFFFFF" else "#44000000")) }
        btnHomeNav.applyContrastingText(t.isDark); btnPlaylistsNav.applyContrastingText(t.isDark); btnSettingsNav.applyContrastingText(t.isDark)
        if (::homeSearchToggleCard.isInitialized) {
            homeSearchToggleCard.background = getGlassDrawable(t.isDark)
            txtHomeSearchToggleLabel.applyContrastingText(t.isDark)
            txtHomeSearchToggleArrow.setTextColor(t.accent)
            sectionSearch.background = getGlassDrawable(t.isDark)
        }
        updateQueueInPlayerButton(t)
        if (::tabScrollView.isInitialized) {
            actualizarNavActivo(tabScrollView.currentPage)
        }
        
        if (::queueAdapter.isInitialized) queueAdapter.notifyDataSetChanged()
        for (i in 0 until playlistFoldersContainer.childCount) {
            val child = playlistFoldersContainer.getChildAt(i)
            if (child is FrameLayout && child.tag != null) {
                child.background = getGlassDrawable(t.isDark)
                (child.getChildAt(0) as? WaveFillView)?.themeColor = t.accent
                val row = child.getChildAt(1) as? LinearLayout ?: continue
                (row.getChildAt(1) as? TextView)?.applyContrastingText(t.isDark)
                (row.getChildAt(2) as? ImageButton)?.setColorFilter(if (t.isDark) Color.WHITE else Color.BLACK)
            }
        }
        for (i in 0 until songsListVerticalContainer.childCount) { 
            val row = songsListVerticalContainer.getChildAt(i) as? LinearLayout ?: continue
            row.background = getGlassDrawable(t.isDark)
            (row.getChildAt(1) as? TextView)?.applyContrastingText(t.isDark) 
        }
    
        
    
        if (::contentFrame.isInitialized) contentFrame.applyMonoTextTree(t.isDark)
    }

    private var queuePreloadJob: kotlinx.coroutines.Job? = null

    private fun crearPantallaReproductor() {
        contentFrame = FrameLayout(this).apply { layoutParams = CoordinatorLayout.LayoutParams(CoordinatorLayout.LayoutParams.MATCH_PARENT, CoordinatorLayout.LayoutParams.MATCH_PARENT) }
        tabScrollView = SwipePagingScrollView(this).apply { 
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { setMargins(0,0,0,220) }
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false 
            onPageSelected = { page ->
                actualizarNavActivo(page)
                if (page != 0 && artistChannelOverlay != null) {
                    closeArtistChannelOverlay()
                }
                if (page != 0 && hasPendingFullUiSync) {
                    updateUIColors(currentTheme)
                }
            }
        }
        pagesContainer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val screenWidth = resources.displayMetrics.widthPixels; val lpPage = LinearLayout.LayoutParams(screenWidth, LinearLayout.LayoutParams.MATCH_PARENT)

        // --- HOME (PLAYLISTS 3x2, RECOMENDACIONES 3x2, ARTISTAS 5x1, ESTADÍSTICAS) ---
        sectionHome = ScrollView(this).apply {
            layoutParams = lpPage
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        homeContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 140, dp(16), dp(96))
        }

        val homeHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        homeHeaderTitle = TextView(this).apply {
            text = "Inicio"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        homeHeaderRow.addView(homeHeaderTitle)

        homePlaylistsSlot = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        homeRecommendationsSlot = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        homeArtistsSlot = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        homeStatsSlot = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        homeSearchToggleCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = getGlassDrawable(currentTheme.isDark)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
            setOnClickListener { setHomeSearchExpanded(!isHomeSearchExpanded, focusInput = !isHomeSearchExpanded) }
        }
        val searchIconTv = TextView(this).apply {
            text = "⌕"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(10), 0)
            applyContrastingText(currentTheme.isDark)
        }
        txtHomeSearchToggleLabel = TextView(this).apply {
            text = "Buscar canción o descargar playlist..."
            textSize = 13.5f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            applyContrastingText(currentTheme.isDark)
        }
        txtHomeSearchToggleArrow = TextView(this).apply {
            text = "▼"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(currentTheme.accent)
            setPadding(dp(8), 0, 0, 0)
        }
        homeSearchToggleCard.addView(searchIconTv)
        homeSearchToggleCard.addView(txtHomeSearchToggleLabel)
        homeSearchToggleCard.addView(txtHomeSearchToggleArrow)

        homeSearchCollapsibleContainer = FrameLayout(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(12)) }
        }

        homeContent.addView(homeHeaderRow)
        homeContent.addView(homeSearchToggleCard)
        homeContent.addView(homeSearchCollapsibleContainer)
        homeContent.addView(homePlaylistsSlot)
        homeContent.addView(homeRecommendationsSlot)
        homeContent.addView(homeArtistsSlot)
        homeContent.addView(homeStatsSlot)
        sectionHome.addView(homeContent)

        // --- MÓDULOS DEL REPRODUCTOR (MONTADOS EN NowPlayingSheetLayout) ---
        val playerStageModule = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        }
        txtPlayingFrom = TextView(this).apply { text = "REPRODUCIENDO"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setPadding(0, 0, 0, 16) }
        playerStageModule.addView(txtPlayingFrom)

        mediaStageContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 600).apply {
                setMargins(0, 0, 0, 16)
            }
        }

        imgVinyl = VinylDiskView(this).apply {
            layoutParams = FrameLayout.LayoutParams(600, 600, Gravity.CENTER)
            setOnClickListener { toggleVinylTvMode() }
        }

        tvContainer = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 520, Gravity.CENTER)
            visibility = View.GONE
            elevation = 12f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#141414"))
                cornerRadius = 38f
                setStroke(4, Color.parseColor("#33FFFFFF"))
            }
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            setOnClickListener {
                if (isTvFullscreen) {
                    showTvHudTemporarily()
                } else {
                    toggleVinylTvMode()
                }
            }
        }

        tvTextureView = TextureView(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    videoSurface?.release()
                    videoSurface = Surface(surface)
                    try {
                        videoMediaPlayer?.setSurface(videoSurface)
                    } catch (_: Exception) {}
                    if (isTvMode && !isVideoPrepared) {
                        loadVideoForCurrentTrack()
                    }
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    adjustVideoAspectRatio(width, height)
                }

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    liveThemeAnimator?.cancel()
                    liveVideoThemeController?.stopAndRestore(currentTheme.accent, currentTheme.w2c1)
                    try { videoMediaPlayer?.setSurface(null) } catch (_: Exception) {}
                    videoSurface?.release()
                    videoSurface = null
                    return true
                }

                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }

        tvStaticView = TvStaticView(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }

        tvCrtOverlay = CrtOverlayView(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }

        txtTvSubtitle = TextView(this).apply {
            text = ""
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(24, 10, 24, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#99000000"))
                cornerRadius = 24f
            }
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { setMargins(28, 0, 28, 24) }
        }

        tvOverlayLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(40, 40, 40, 40)
            setBackgroundColor(Color.parseColor("#80000000"))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }

        txtTvStatus = TextView(this).apply {
            text = "SIN SEÑAL"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 20)
        }

        btnDownloadClip = Button(this).apply {
            text = "Descargar videoclip"
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(36, 18, 36, 18)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC1E1E1E"))
                cornerRadius = 40f
                setStroke(2, Color.parseColor("#66FFFFFF"))
            }
            setOnClickListener { triggerClipDownloadFromTv() }
        }

        tvOverlayLayout.addView(txtTvStatus)
        tvOverlayLayout.addView(btnDownloadClip)

        tvFloatingHud = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            visibility = View.VISIBLE
        }

        val hudTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            ).apply { setMargins(16, 16, 16, 0) }
        }

        btnTvLyricsToggle = Button(this).apply {
            text = "LETRA: ON"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(20, 10, 20, 10)
            background = GradientDrawable().apply { setColor(Color.parseColor("#AA000000")); cornerRadius = 24f }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 10, 0) }
            setOnClickListener {
                isTvLyricsEnabled = !isTvLyricsEnabled
                text = if (isTvLyricsEnabled) "LETRA: ON" else "LETRA: OFF"
                updateTvSubtitleVisibility()
                showTvHudTemporarily()
            }
        }

        val hudSpacer = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }

        btnTvFullscreen = Button(this).apply {
            text = "⛶"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(22, 8, 22, 8)
            background = GradientDrawable().apply { setColor(Color.parseColor("#AA000000")); cornerRadius = 24f }
            setOnClickListener {
                toggleTvFullscreen()
                showTvHudTemporarily()
            }
        }

        hudTopBar.addView(btnTvLyricsToggle)
        hudTopBar.addView(hudSpacer)
        hudTopBar.addView(btnTvFullscreen)

        tvFsTransportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(28, 12, 28, 12)
            background = GradientDrawable().apply { setColor(Color.parseColor("#AA000000")); cornerRadius = 40f }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { setMargins(0, 0, 0, 22) }
        }
        val btnFsPrev = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_media_previous)
            setColorFilter(Color.WHITE)
            background = null
            setPadding(24, 10, 24, 10)
            setOnClickListener { reproducirAnterior(); showTvHudTemporarily() }
        }
        btnTvFsPlayPause = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_media_pause)
            setColorFilter(Color.WHITE)
            background = null
            setPadding(30, 10, 30, 10)
            setOnClickListener { togglePlayPause(); showTvHudTemporarily() }
        }
        val btnFsNext = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_media_next)
            setColorFilter(Color.WHITE)
            background = null
            setPadding(24, 10, 24, 10)
            setOnClickListener { reproducirSiguiente(); showTvHudTemporarily() }
        }
        tvFsTransportRow.addView(btnFsPrev)
        tvFsTransportRow.addView(btnTvFsPlayPause)
        tvFsTransportRow.addView(btnFsNext)

        tvFloatingHud.addView(hudTopBar)
        tvFloatingHud.addView(tvFsTransportRow)

        tvContainer.addView(tvTextureView)
        tvContainer.addView(tvStaticView)
        tvContainer.addView(tvCrtOverlay)
        tvContainer.addView(txtTvSubtitle)
        tvContainer.addView(tvOverlayLayout)
        tvContainer.addView(tvFloatingHud)

        mediaStageContainer.addView(imgVinyl)
        mediaStageContainer.addView(tvContainer)
        playerStageModule.addView(mediaStageContainer)

        val playerSeekModule = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        }
        txtTitle = TextView(this).apply { text = "Selecciona una pista"; textSize = 20f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.START; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) }
        txtArtist = TextView(this).apply { text = "Lista de Reproduccion"; textSize = 14f; gravity = Gravity.START; setPadding(0, 5, 0, 20); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) }
        wavySeekBar = WavySeekBar(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 50).apply { setMargins(0, 5, 0, 5) } }
        wavySeekBar.onProgressChanged = { prog, fromUser ->
            if (fromUser) {
                val dur = musicService?.getDuration() ?: 0
                if (dur > 0) {
                    val targetMs = (prog * dur).toInt()
                    musicService?.seekTo(targetMs)
                    if (isVideoPrepared) {
                        videoMediaPlayer?.let { vp ->
                            seekVideoSafely(vp, targetMs, startAfterSeek = false)
                        }
                    }
                }
            }
        }
        val timeLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT); setPadding(0, 0, 0, 10) }
        txtCurrentTime = TextView(this).apply { text = "00:00"; textSize = 11f }; txtTotalTime = TextView(this).apply { text = "00:00"; textSize = 11f; gravity = Gravity.END; layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        timeLayout.addView(txtCurrentTime); timeLayout.addView(txtTotalTime)
        playerSeekModule.addView(txtTitle); playerSeekModule.addView(txtArtist); playerSeekModule.addView(wavySeekBar); playerSeekModule.addView(timeLayout)

        val playerControlsModule = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        }
        val controlsRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, 0, 0, 10) }
        btnPrev = ImageButton(this).apply { setImageResource(android.R.drawable.ic_media_previous); layoutParams = LinearLayout.LayoutParams(130, 130).apply { setMargins(15, 0, 15, 0) }; setOnClickListener { reproducirAnterior() } }
        btnPlayPause = ImageButton(this).apply { setImageResource(android.R.drawable.ic_media_play); layoutParams = LinearLayout.LayoutParams(160, 150).apply { setMargins(15, 0, 15, 0) }; setOnClickListener { togglePlayPause() } }
        btnNext = ImageButton(this).apply { setImageResource(android.R.drawable.ic_media_next); layoutParams = LinearLayout.LayoutParams(130, 130).apply { setMargins(15, 0, 15, 0) }; setOnClickListener { reproducirSiguiente() } }
        controlsRow1.addView(btnPrev); controlsRow1.addView(btnPlayPause); controlsRow1.addView(btnNext)

        val controlsRow2 = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, 5, 0, 10)
        }
        btnShuffle = Button(this).apply {
            text = "ALEATORIO"
            isAllCaps = true
            textSize = 10.5f
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            setOnClickListener {
                if (playlistActual.size > 1) {
                    resetLoopState()
                    if (musicService != null) {
                        musicService?.shuffleQueue()
                    } else if (currentIndex in playlistActual.indices) {
                        val actual = playlistActual[currentIndex]
                        val resto = playlistActual.filterIndexed { idx, _ -> idx != currentIndex }.shuffled()
                        playlistActual.clear()
                        playlistActual.add(actual)
                        playlistActual.addAll(resto)
                        currentIndex = 0
                    }
                }

                val glowColor = ColorUtils.blendARGB(currentTheme.accent, Color.WHITE, 0.35f)
                val pulseDrawable = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 40f
                    setColor(ColorUtils.setAlphaComponent(glowColor, 175))
                    setStroke(3, ColorUtils.setAlphaComponent(Color.WHITE, 210))
                }
                btnShuffle.background = pulseDrawable
                btnShuffle.setShadowLayer(14f, 0f, 0f, glowColor)
                btnShuffle.animate()
                    .scaleX(1.08f)
                    .scaleY(1.08f)
                    .setDuration(140L)
                    .withEndAction {
                        btnShuffle.animate()
                            .scaleX(1.0f)
                            .scaleY(1.0f)
                            .setDuration(260L)
                            .start()
                    }
                    .start()

                ValueAnimator.ofFloat(1f, 0f).apply {
                    duration = 480L
                    addUpdateListener { anim ->
                        val f = anim.animatedValue as Float
                        pulseDrawable.setColor(ColorUtils.setAlphaComponent(glowColor, (175 * f).toInt()))
                        pulseDrawable.setStroke(3, ColorUtils.setAlphaComponent(Color.WHITE, (210 * f).toInt()))
                        btnShuffle.invalidate()
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            btnShuffle.setBackgroundColor(Color.TRANSPARENT)
                            btnShuffle.applyContrastingText(currentTheme.isDark)
                        }
                    })
                    start()
                }
            }
        }
        btnFavRadial = RadialLikeButton(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(104), 120, Gravity.CENTER)
            onClickAction = { toggleFavCurrentSong() }
        }
        val wrapLoop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        btnLoop = Button(this).apply {
            text = "REPETIR"
            textSize = 10.5f
            minWidth = 0
            minimumWidth = 0
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(2), 0, dp(2), 0)
        }
        dotLoop = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(15, 15).apply { setMargins(5, 0, 0, 0) }
            background = GradientDrawable().apply { cornerRadius = 15f; setColor(Color.TRANSPARENT) }
        }
        wrapLoop.addView(btnLoop); wrapLoop.addView(dotLoop)
        btnLoop.setOnClickListener { playerControls.toggleLoop() }

        btnQueueInPlayer = ImageButton(this).apply {
            contentDescription = "Cola de reproduccion"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(7), dp(7), dp(7), dp(7))
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(4)
            }
            setImageDrawable(createStackedLinesDrawable(Color.WHITE))
            setOnClickListener {
                if (::nowPlayingSheet.isInitialized) {
                    nowPlayingSheet.toggleQueue()
                }
            }
        }

        val sidesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL
            )
        }
        val leftSlot = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(52)
            }
            addView(btnShuffle)
        }
        val rightSlot = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(52)
            }
            addView(wrapLoop)
            addView(btnQueueInPlayer)
        }
        sidesRow.addView(leftSlot)
        sidesRow.addView(rightSlot)

        controlsRow2.addView(sidesRow)
        controlsRow2.addView(btnFavRadial)

        btnAddToPlaylist = Button(this).apply { 
            text = "Agregar canción a Playlist"
            isAllCaps = false
            setOnClickListener { 
                if (playlistActual.isNotEmpty() && currentIndex >= 0 && currentIndex < playlistActual.size) {
                    showAddToPlaylistDialog(playlistActual[currentIndex])
                } else {
                    android.widget.Toast.makeText(this@MainActivity, "Reproduce una canción primero", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 26, 0, 26)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 16, 0, 8) }
        }
        playerControlsModule.addView(controlsRow1); playerControlsModule.addView(controlsRow2); playerControlsModule.addView(btnAddToPlaylist)

        val playerLyricsModule = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        }
        lyricsCardContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(30, 24, 30, 24)
            background = getGlassDrawable(currentTheme.isDark)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 12, 0, 0) }
        }

        val lyricsHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 12)
        }
        txtLyricsHeader = TextView(this).apply {
            text = "LETRA SINCRONIZADA"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnReloadLyrics = Button(this).apply {
            text = "↻"
            textSize = 13f
            setBackgroundColor(Color.TRANSPARENT)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(16, 4, 16, 4)
            setOnClickListener {
                val path = playlistActual.getOrNull(currentIndex) ?: return@setOnClickListener
                loadLyricsForTrack(path, txtTitle.text.toString(), forceRefresh = true)
            }
        }
        btnToggleLyricsExpand = Button(this).apply {
            text = "Expandir"
            isAllCaps = false
            textSize = 11f
            setBackgroundColor(Color.TRANSPARENT)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(16, 4, 8, 4)
            setOnClickListener {
                isLyricsExpanded = !isLyricsExpanded
                text = if (isLyricsExpanded) "Compacto" else "Expandir"
                lyricsScrollView.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    if (isLyricsExpanded) 460 else 210
                )
                refreshLyricsHighlight(forceScroll = true)
            }
        }
        val btnOffsetMinus = Button(this).apply {
            text = "-0.5s"
            isAllCaps = false
            textSize = 10f
            setBackgroundColor(Color.TRANSPARENT)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(10, 4, 10, 4)
            setOnClickListener { adjustLyricOffset(-500L) }
        }
        val btnOffsetPlus = Button(this).apply {
            text = "+0.5s"
            isAllCaps = false
            textSize = 10f
            setBackgroundColor(Color.TRANSPARENT)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(10, 4, 10, 4)
            setOnClickListener { adjustLyricOffset(500L) }
        }
        lyricsHeaderRow.addView(txtLyricsHeader)
        lyricsHeaderRow.addView(btnOffsetMinus)
        lyricsHeaderRow.addView(btnOffsetPlus)
        lyricsHeaderRow.addView(btnReloadLyrics)
        lyricsHeaderRow.addView(btnToggleLyricsExpand)

        lyricsLinesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(8, 12, 8, 12)
        }
        lyricsScrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 210)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setOnTouchListener { v, ev ->
                v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
            addView(lyricsLinesContainer)
        }

        lyricsCardContainer.addView(lyricsHeaderRow)
        lyricsCardContainer.addView(lyricsScrollView)
        playerLyricsModule.addView(lyricsCardContainer)

        val divider = View(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2).apply { setMargins(0, 40, 0, 20) }; setBackgroundColor(Color.parseColor("#33888888")) }
        txtFypHeader = TextView(this).apply { 
            text = "Canciones recomendadas"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 16, 0, 12)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        fypContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        playerLyricsModule.addView(divider); playerLyricsModule.addView(txtFypHeader); playerLyricsModule.addView(fypContainer)
        
        // --- PLAYLIST ---
        sectionPlaylist = LinearLayout(this).apply { layoutParams = lpPage; orientation = LinearLayout.VERTICAL; setPadding(40, 140, 40, 20) }
        searchInput = EditText(this).apply {
            hint = "Buscar canción..."
            setSingleLine(); setPadding(40, 40, 40, 40)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 20) }
            addTextChangedListener(searchController.localSearchWatcher())
        }
        sectionPlaylist.addView(searchInput)
        playlistFoldersContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) }
        scrollFoldersView = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT); clipToPadding = false; setPadding(0, 0, 0, dp(90)); addView(playlistFoldersContainer) }
        playlistSongsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val topBarFolder = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, 20) }
        txtFolderTitle = TextView(this).apply { text = "Carpeta"; textSize = 20f; typeface = Typeface.DEFAULT_BOLD; layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        btnBackFolder = Button(this).apply { text = "ATRAS"; setBackgroundColor(Color.TRANSPARENT); setOnClickListener { searchInput.text.clear(); playlistSongsContainer.visibility = View.GONE; scrollFoldersView.visibility = View.VISIBLE; btnSelectMode.visibility = View.GONE; btnDeleteSelected.visibility = View.GONE; if (::selectionActionsScroll.isInitialized) selectionActionsScroll.visibility = View.GONE } }
        btnSelectMode = Button(this).apply { text = "SELECCIONAR"; setBackgroundColor(Color.TRANSPARENT); setPadding(10,0,10,0); visibility = View.GONE }
        btnDeleteSelected = ImageButton(this).apply { setImageResource(android.R.drawable.ic_menu_delete); setPadding(28, 18, 28, 18); visibility = View.GONE; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 12, 0) } }
        btnSelectAll = Button(this).apply { text = "Sel. todo"; isAllCaps = false; textSize = 12f; setPadding(26, 12, 26, 12); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 12, 0) } }
        btnAddSelectedToPlaylist = Button(this).apply { text = "+ Playlist"; isAllCaps = false; textSize = 12f; setPadding(26, 12, 26, 12); visibility = View.GONE; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 12, 0) } }
        btnRenameSelected = Button(this).apply { text = "Renombrar"; isAllCaps = false; textSize = 12f; setPadding(26, 12, 26, 12); visibility = View.GONE; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 12, 0) } }

        selectionActionsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(btnSelectAll)
            addView(btnAddSelectedToPlaylist)
            addView(btnRenameSelected)
            addView(btnDeleteSelected)
        }
        selectionActionsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 16) }
            addView(selectionActionsBar)
        }

        btnCrearPlaylist = Button(this).apply { text = "Crear Carpeta"; setOnClickListener { mostrarDialogoCrear() }; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 20) } }
        txtFoldersHeader = TextView(this).apply { text = "Carpetas Existentes"; textSize = 22f; typeface = Typeface.DEFAULT_BOLD; setPadding(0, 10, 0, 20) }
        topBarFolder.addView(btnBackFolder); topBarFolder.addView(txtFolderTitle); topBarFolder.addView(btnSelectMode)
        songsListVerticalContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        playlistSongsContainer.addView(topBarFolder); playlistSongsContainer.addView(selectionActionsScroll); playlistSongsContainer.addView(ScrollView(this).apply { clipToPadding = false; setPadding(0, 0, 0, dp(90)); addView(songsListVerticalContainer) })
        sectionPlaylist.addView(scrollFoldersView); sectionPlaylist.addView(playlistSongsContainer)

        // --- COLA ---
        val qViews = queueController.buildQueueView(lpPage)
        sectionQueue = qViews.root
        txtQueueHeader = qViews.header
        recyclerViewQueue = qViews.recycler
        queueAdapter = qViews.adapter
        itemTouchHelper = qViews.touchHelper

        // --- BUSQUEDA YOUTUBE (DESPLEGABLE EN INICIO) ---
        val inlineSearchLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        )
        val searchViews = searchController.buildSearchView(inlineSearchLp)
        sectionSearch = searchViews.root.apply { background = getGlassDrawable(currentTheme.isDark) }
        txtSearchHeader = searchViews.header
        inputYtSearch = searchViews.inputYtSearch
        btnDoSearch = searchViews.btnDoSearch
        btnDownloadPlaylist = searchViews.btnDownloadPlaylist
        txtDownloadQueueStatus = searchViews.txtDownloadQueueStatus
        resultContainer = searchViews.resultContainer
        homeSearchCollapsibleContainer.addView(sectionSearch)

        // --- AJUSTES ---
        val sViews = settingsController.buildSettingsView(lpPage)
        sectionSettings = sViews.root
        txtSettingsHeader = sViews.txtSettingsHeader
        btnCambiarTema = sViews.btnCambiarTema
        switchCrossfade = sViews.switchCrossfade
        btnOpcionesDescarga = sViews.btnOpcionesDescarga
        btnSleepTimer = sViews.btnSleepTimer
        
        pagesContainer.addView(sectionHome); pagesContainer.addView(sectionPlaylist); pagesContainer.addView(sectionSettings)
        tabScrollView.addView(pagesContainer); contentFrame.addView(tabScrollView)

        // --- MENÚ INFERIOR ---
        bottomNavGlass = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; elevation = 20f; gravity = Gravity.CENTER; layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 120).apply { gravity = Gravity.BOTTOM; setMargins(30, 0, 30, 80) } }
        btnHomeNav = Button(this).apply { text = "INICIO"; textSize = 11f; maxLines = 1; background = null; setOnClickListener { closeArtistChannelOverlay(); cambiarPestana(0) } }
        btnPlaylistsNav = Button(this).apply { text = "PLAYLIST"; textSize = 11f; maxLines = 1; background = null; setOnClickListener { closeArtistChannelOverlay(); cambiarPestana(1) } }
        btnSettingsNav = Button(this).apply { text = "AJUSTES"; textSize = 11f; maxLines = 1; background = null; setOnClickListener { closeArtistChannelOverlay(); cambiarPestana(2) } }
        bottomNavGlass.addView(btnHomeNav, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        bottomNavGlass.addView(btnPlaylistsNav, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        bottomNavGlass.addView(btnSettingsNav, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        contentFrame.addView(bottomNavGlass)

        // --- MINI REPRODUCTOR DESLIZABLE A PANTALLA COMPLETA ---
        sectionQueue.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        sectionQueue.setPadding(
            sectionQueue.paddingLeft,
            dp(8),
            sectionQueue.paddingRight,
            dp(16)
        )
        recyclerViewQueue.setPadding(
            recyclerViewQueue.paddingLeft,
            recyclerViewQueue.paddingTop,
            recyclerViewQueue.paddingRight,
            dp(24)
        )

        nowPlayingSheet = NowPlayingSheetLayout(this, ::dp).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            elevation = 26f
            isClickable = true
            topInsetPx = statusBarTopInsetPx
            expandedRoot.setPadding(0, statusBarTopInsetPx, 0, 0)
            miniCoverView.setBackgroundColor(Color.parseColor("#2A2A34"))
            mountPlayerModules(
                stageView = playerStageModule,
                seekBarContainer = playerSeekModule,
                wavySeekBarRef = wavySeekBar,
                controlsContainer = playerControlsModule,
                lyricsContainer = playerLyricsModule
            )
            mountQueueModule(sectionQueue)
            onQueueVisibilityChanged = { visible ->
                updateQueueInPlayerButton(currentTheme)
                if (visible && ::queueAdapter.isInitialized) {
                    queueAdapter.notifyDataSetChanged()
                }
            }
            miniPlayPauseBtn.setOnClickListener { togglePlayPause() }
            miniNextBtn.setOnClickListener { reproducirSiguiente() }
            onSlideProgressChanged = { progress ->
                currentSheetSlideProgress = progress
                val behindAlpha = (1f - progress * 1.45f).coerceIn(0f, 1f)
                tabScrollView.alpha = behindAlpha
                if (artistChannelOverlay == null) { tabScrollView.visibility = if (progress > 0.88f) View.INVISIBLE else View.VISIBLE }
                artistChannelOverlay?.let { ov ->
                    ov.alpha = behindAlpha
                    ov.visibility = if (progress > 0.88f) View.INVISIBLE else View.VISIBLE
                }
                if (!isTvFullscreen) {
                    bottomNavGlass.alpha = (1f - progress * 2.4f).coerceIn(0f, 1f)
                    bottomNavGlass.visibility = if (progress > 0.45f) View.GONE else View.VISIBLE
                }
                applyNowPlayingSheetSurface(currentTheme, progress)
            }
            onStateChanged = { newState ->
                if (newState == NowPlayingSheetLayout.SheetState.COLLAPSED) {
                    if (artistChannelOverlay == null) {
                        tabScrollView.alpha = 1f
                        tabScrollView.visibility = View.VISIBLE
                    }
                    artistChannelOverlay?.let { ov ->
                        ov.alpha = 1f
                        ov.visibility = View.VISIBLE
                    }
                    if (!isTvFullscreen) {
                        bottomNavGlass.alpha = 1f
                        bottomNavGlass.visibility = View.VISIBLE
                    }
                    refreshHomeStatsOnly()
                } else if (newState == NowPlayingSheetLayout.SheetState.EXPANDED) {
                    if (hasPendingFullUiSync) {
                        updateUIColors(currentTheme)
                    }
                    refreshLyricsHighlight(forceScroll = false)
                }
            }
        }
        contentFrame.addView(nowPlayingSheet)

        contentFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (contentFrame.height > 0 && bottomNavGlass.top > 0) {
                val navReserve = (contentFrame.height - bottomNavGlass.top).coerceAtLeast(180)
                if (nowPlayingSheet.bottomNavHeightPx != navReserve) {
                    nowPlayingSheet.bottomNavHeightPx = navReserve
                    nowPlayingSheet.requestLayout()
                }
            }
        }

        mainLayout.addView(contentFrame)
        refreshHomeSections()
    }

    private val tvController by lazy {
        TvOverlayController(
            updateNowPlayingSheetModeButton = {},
            activity = this,
            scope = lifecycleScope,
            handler = handler,
            tvContainer = { tvContainer },
            tvTextureView = { tvTextureView },
            tvStaticView = { tvStaticView },
            tvFloatingHud = { if (::tvFloatingHud.isInitialized) tvFloatingHud else null },
            tvFsTransportRow = { tvFsTransportRow },
            tvOverlayLayout = { tvOverlayLayout },
            txtTvStatus = { txtTvStatus },
            btnDownloadClip = { btnDownloadClip },
            btnTvFullscreen = { btnTvFullscreen },
            btnTvFsPlayPause = { btnTvFsPlayPause },
            txtTvSubtitle = { if (::txtTvSubtitle.isInitialized) txtTvSubtitle else null },
            imgVinyl = { imgVinyl },
            waveBackgroundView = { waveBackgroundView },
            mediaStageContainer = { mediaStageContainer },
            mainLayout = { mainLayout },
            bottomNavGlass = { bottomNavGlass },
            nowPlayingSheet = { if (::nowPlayingSheet.isInitialized) nowPlayingSheet else null },
            theme = { currentTheme },
            playlist = { playlistActual },
            currentIndex = { currentIndex },
            currentTitle = { txtTitle.text.toString() },
            isAudioPlaying = { musicService?.isPlaying() == true },
            audioPositionMs = { musicService?.getCurrentPosition() ?: 0 },
            audioDurationMs = { musicService?.getDuration() ?: 0 },
            isLoopingEnabled = { isLooping },
            isDynamicThemeEnabled = { isDynamicThemeEnabled },
            onRefreshDynamicTheme = { bmp -> extraerTemaDinamicoDeCaratula(bmp) },
            startLiveVideoTheme = { tv ->
                startRealtimeVideoThemeForCurrentTrack(tv)
            },
            stopLiveVideoTheme = {
                liveThemeAnimator?.cancel()
                liveVideoThemeController?.stopAndRestore(currentTheme.accent, currentTheme.w2c1)
            },
            updateTvSubtitleVisibility = { updateTvSubtitleVisibility() },
            isNowPlayingSheetExpanded = { nowPlayingSheet.state == NowPlayingSheetLayout.SheetState.EXPANDED },
            getCachedVideoUrl = { url -> getCachedStreams(url)?.videoUrl },
            resolveDirectVideoStreamUrl = { url -> resolveDirectVideoStreamUrl(url) },
            isBaseNameDownloading = { base -> activeVideoDownloads.contains(base) }
        )
    }

    private var isTvMode: Boolean
        get() = tvController.isTvMode
        set(v) { tvController.isTvMode = v }

    private var isVideoPrepared: Boolean
        get() = tvController.isVideoPrepared
        set(v) { tvController.isVideoPrepared = v }

    private var isTvFullscreen: Boolean
        get() = tvController.isTvFullscreen
        set(v) { tvController.isTvFullscreen = v }

    private var videoMediaPlayer: MediaPlayer?
        get() = tvController.videoMediaPlayer
        set(v) { tvController.videoMediaPlayer = v }

    private var videoSurface: Surface?
        get() = tvController.videoSurface
        set(v) { tvController.videoSurface = v }

    private var isVideoSeeking: Boolean
        get() = tvController.isVideoSeeking
        set(v) { tvController.isVideoSeeking = v }

    private var lastVideoSeekRealtimeMs: Long
        get() = tvController.lastVideoSeekRealtimeMs
        set(v) { tvController.lastVideoSeekRealtimeMs = v }

    private var isDownloadingClip: Boolean
        get() = tvController.isDownloadingClip
        set(v) { tvController.isDownloadingClip = v }

    private val tvHudHideRunnable: Runnable
        get() = tvController.tvHudHideRunnable

    private var audioVisualizer: android.media.audiofx.Visualizer?
        get() = tvController.audioVisualizer
        set(v) { tvController.audioVisualizer = v }

    private fun toggleVinylTvMode() { tvController.toggleVinylTvMode() }

    private fun findLocalVideoForTrack(songPath: String): File? =
        tvController.findLocalVideoForTrack(songPath)

    private fun loadVideoForCurrentTrack() { tvController.loadVideoForCurrentTrack() }

    private fun iniciarReproduccionVideoEnTv(videoSource: String) {
        tvController.iniciarReproduccionVideoEnTv(videoSource)
    }

    private fun adjustVideoAspectRatio(viewWidth: Int, viewHeight: Int) {
        tvController.adjustVideoAspectRatio(viewWidth, viewHeight)
    }

    private fun triggerClipDownloadFromTv() { tvController.triggerClipDownloadFromTv() }

    private fun seekVideoSafely(vp: MediaPlayer, targetMs: Int, startAfterSeek: Boolean = false) {
        tvController.seekVideoSafely(vp, targetMs, startAfterSeek)
    }

    private fun releaseVideoPlayer() { tvController.releaseVideoPlayer() }

    private fun showTvHudTemporarily() { tvController.showTvHudTemporarily() }

    private fun toggleTvFullscreen() { tvController.toggleTvFullscreen() }

    private fun enterTvFullscreen() { tvController.enterTvFullscreen() }

    private fun exitTvFullscreen() { tvController.exitTvFullscreen() }

    private fun startAudioVisualizer() { tvController.startAudioVisualizer() }

    private fun stopAudioVisualizer() { tvController.stopAudioVisualizer() }

    private fun cambiarPestana(index: Int) { 
        tabScrollView.goToPage(index) 
    }

    private fun actualizarNavActivo(activePage: Int) {
        if (!::btnHomeNav.isInitialized) return
        val navButtons = listOf(btnHomeNav, btnPlaylistsNav, btnSettingsNav)
        navButtons.forEachIndexed { idx, btn ->
            btn.alpha = if (idx == activePage) 1.0f else 0.55f
        }
    }

    private fun setHomeSearchExpanded(expanded: Boolean, focusInput: Boolean = false) {
        if (!::homeSearchCollapsibleContainer.isInitialized) return
        isHomeSearchExpanded = expanded
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        if (expanded) {
            homeSearchCollapsibleContainer.alpha = 0f
            homeSearchCollapsibleContainer.translationY = -dp(8).toFloat()
            homeSearchCollapsibleContainer.visibility = View.VISIBLE
            homeSearchCollapsibleContainer.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(190L)
                .start()
            txtHomeSearchToggleArrow.text = "▲"
            txtHomeSearchToggleLabel.text = "Cerrar búsqueda"
            if (focusInput && ::inputYtSearch.isInitialized) {
                inputYtSearch.requestFocus()
                inputYtSearch.postDelayed({
                    imm?.showSoftInput(inputYtSearch, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }, 80L)
            }
        } else {
            homeSearchCollapsibleContainer.visibility = View.GONE
            txtHomeSearchToggleArrow.text = "▼"
            val pending = lastPendingDownloadsCount
            txtHomeSearchToggleLabel.text = if (pending > 0) {
                "Buscar o descargar... ($pending en cola)"
            } else {
                "Buscar canción o descargar playlist..."
            }
            if (::inputYtSearch.isInitialized) {
                imm?.hideSoftInputFromWindow(inputYtSearch.windowToken, 0)
                inputYtSearch.clearFocus()
            }
        }
    }

    private fun startRealtimeVideoThemeForCurrentTrack(tv: TextureView?) {
        if (!isDynamicThemeEnabled) return
        val currentPath = playlistActual.getOrNull(currentIndex)
        val videoFile = if (currentPath != null && !currentPath.startsWith("LIVE_STREAM|") && !currentPath.startsWith("PENDING_YT|")) {
            val directFile = File(currentPath)
            val baseName = directFile.nameWithoutExtension
            directFile.takeIf { it.isFile && it.extension.lowercase() in setOf("mp4", "mkv", "mov", "3gp") }
                ?: File(getExternalFilesDir(null), "Base-Videos/$baseName.mp4").takeIf { it.exists() }
        } else {
            val titleClean = txtTitle.text.toString()
                .replace(Regex("""[^a-zA-Z0-9áéíóúÁÉÍÓÚñÑ _-]"""), "")
                .trim()
            if (titleClean.isNotEmpty()) {
                File(getExternalFilesDir(null), "Base-Videos/$titleClean.mp4").takeIf { it.exists() }
            } else null
        }
        liveVideoThemeController?.setInitialColors(currentTheme.accent, currentTheme.w2c1)
        liveVideoThemeController?.startForVideo(videoFile, tv) {
            val vp = videoMediaPlayer
            if (vp != null && isVideoPrepared) {
                try {
                    if (vp.isPlaying) vp.currentPosition else (musicService?.getCurrentPosition() ?: vp.currentPosition)
                } catch (_: Exception) {
                    musicService?.getCurrentPosition() ?: 0
                }
            } else {
                musicService?.getCurrentPosition() ?: 0
            }
        }
    }

    private fun extraerTemaDinamicoDeCaratula(bitmap: Bitmap) {
        this.extraerTemaDinamicoDeCaratula(bitmap, lifecycleScope, dynamicThemeMode) { animateThemeTransition(it) }
    }

    private fun cargarCaratula(rutaArchivo: String) {
        // Gestionado por MusicPlaybackService via onAlbumArtLoaded
    }

    private fun actualizarNotificacion() {
        // Delegado a MusicPlaybackService
    }
    
    
    override fun onStart() {
        super.onStart()
        val intent = Intent(this, MusicPlaybackService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onStop() {
        super.onStop()
        flushPendingListenTime()
        lastListenTickRealtimeMs = 0L
        if (isServiceBound) {
            musicService?.setPlaybackListener(null)
            unbindService(serviceConnection)
            isServiceBound = false
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            musicService?.isPlaying() == true
        ) {
            startAudioVisualizer()
        }
    }

    private val lyricsController by lazy {
        LyricsPanelController(
            ctx = this,
            scope = lifecycleScope,
            lyricsLinesContainer = { if (::lyricsLinesContainer.isInitialized) lyricsLinesContainer else null },
            lyricsScrollView = { if (::lyricsScrollView.isInitialized) lyricsScrollView else null },
            txtLyricsHeader = { if (::txtLyricsHeader.isInitialized) txtLyricsHeader else null },
            txtTvSubtitle = { if (::txtTvSubtitle.isInitialized) txtTvSubtitle else null },
            currentSongPath = { playlistActual.getOrNull(currentIndex) },
            currentTitle = { txtTitle.text.toString() },
            positionMs = { musicService?.getCurrentPosition() ?: 0 },
            seekTo = { ms -> musicService?.seekTo(ms) },
            onSeekUi = { ms ->
                txtCurrentTime.text = String.format("%d:%02d", ms / 60000, (ms / 1000) % 60)
                wavySeekBar.progress = ms.toFloat()
            },
            seekVideo = { ms -> videoMediaPlayer?.let { seekVideoSafely(it, ms, startAfterSeek = false) } },
            theme = { currentTheme },
            isTvMode = { isTvMode },
            isVideoPrepared = { isVideoPrepared },
            isTvLyricsEnabled = { isTvLyricsEnabled }
        )
    }

    private var currentLyrics: List<LyricLine>
        get() = lyricsController.currentLyrics
        set(v) { lyricsController.currentLyrics = v }

    private var activeLyricIndex: Int
        get() = lyricsController.activeLyricIndex
        set(v) { lyricsController.activeLyricIndex = v }

    private var currentLyricOffsetMs: Long
        get() = lyricsController.currentLyricOffsetMs
        set(v) { lyricsController.currentLyricOffsetMs = v }

    private fun loadLyricsForTrack(songPath: String, displayTitle: String, forceRefresh: Boolean = false) =
        lyricsController.loadLyricsForTrack(songPath, displayTitle, forceRefresh)

    private fun promptSetYoutubeLinkForLyrics() =
        lyricsController.promptSetYoutubeLinkForLyrics()

    private fun adjustLyricOffset(deltaMs: Long) =
        lyricsController.adjustLyricOffset(deltaMs)

    private fun openLyricsStudioDialog() =
        lyricsController.openLyricsStudioDialog()

    private fun seekToLyricLine(index: Int, line: LyricLine) =
        lyricsController.seekToLyricLine(index, line)

    private fun renderLyricsLines(lines: List<LyricLine>, statusMessage: String?) =
        lyricsController.renderLyricsLines(lines, statusMessage)

    private fun updateLyricsForPosition(positionMs: Int) =
        lyricsController.updateLyricsForPosition(positionMs)

    private fun refreshLyricsHighlight(
        forceScroll: Boolean,
        currentPosMs: Long = (musicService?.getCurrentPosition() ?: 0).toLong()
    ) = lyricsController.refreshLyricsHighlight(forceScroll, currentPosMs)

    private fun updateTvSubtitleVisibility() =
        lyricsController.updateTvSubtitleVisibility()

    override fun onDestroy() {
        flushPendingListenTime()
        lastListenTickRealtimeMs = 0L
        super.onDestroy()
        stopAudioVisualizer()
        lyricsController.cancel()
        releaseVideoPlayer()
        try { videoSurface?.release() } catch (_: Exception) {}
        videoSurface = null
        handler.removeCallbacksAndMessages(null)
    }

    private fun findWaveFillView(view: android.view.View): WaveFillView? {
        if (view is WaveFillView) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findWaveFillView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun aplicarMargenBarraNavegacionInferior() {
        val rootView = findViewById<android.view.View>(android.R.id.content) ?: return
        val baseLeft = rootView.paddingLeft
        val baseTop = rootView.paddingTop
        val baseRight = rootView.paddingRight
        val baseBottom = rootView.paddingBottom
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            rootView.setOnApplyWindowInsetsListener { v, insets ->
                val navBottom = insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
                val topInset = insets.getInsets(
                    android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()
                ).top
                if (topInset > 0) {
                    statusBarTopInsetPx = topInset
                    if (::nowPlayingSheet.isInitialized) {
                        nowPlayingSheet.topInsetPx = topInset
                        nowPlayingSheet.expandedRoot.setPadding(0, topInset, 0, 0)
                    }
                    artistChannelOverlay?.setPadding(0, topInset, 0, 0)
                }
                v.setPadding(baseLeft, baseTop, baseRight, baseBottom + navBottom)
                insets
            }
            rootView.requestApplyInsets()
        } else {
            @Suppress("DEPRECATION")
            rootView.setOnApplyWindowInsetsListener { v, insets ->
                val navBottom = insets.systemWindowInsetBottom
                val topInset = insets.systemWindowInsetTop
                if (topInset > 0) {
                    statusBarTopInsetPx = topInset
                    if (::nowPlayingSheet.isInitialized) {
                        nowPlayingSheet.topInsetPx = topInset
                        nowPlayingSheet.expandedRoot.setPadding(0, topInset, 0, 0)
                    }
                    artistChannelOverlay?.setPadding(0, topInset, 0, 0)
                }
                v.setPadding(baseLeft, baseTop, baseRight, baseBottom + navBottom)
                insets
            }
            rootView.requestApplyInsets()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun getBaseMusicDirectory(): File {
        return File(getExternalFilesDir(null), "Base-Musica").apply { mkdirs() }
    }

    private fun adjustArtistOverlayContrast(overlay: FrameLayout, t: ThemeColors) {
        val scroll = overlay.getChildAt(0) as? ScrollView ?: return
        val content = scroll.getChildAt(0) as? LinearLayout ?: return
        val hero = content.getChildAt(1) as? LinearLayout ?: return
        val playAllBtn = hero.getChildAt(3) as? TextView ?: return
        val btnTextColor = if (ColorUtils.calculateLuminance(t.accent) > 0.45) Color.BLACK else Color.WHITE
        playAllBtn.setTextColor(btnTextColor)
    }

    private fun updateNowPlayingSheetTheme(t: ThemeColors) {
        if (!::nowPlayingSheet.isInitialized) return
        applyNowPlayingSheetSurface(t, currentSheetSlideProgress)
        val secondaryTint = ColorUtils.setAlphaComponent(t.textSecondary, 185)
        val iconTint = if (t.isDark) Color.WHITE else Color.BLACK
        nowPlayingSheet.miniTitleView.setTextColor(t.textPrimary)
        nowPlayingSheet.miniArtistView.setTextColor(secondaryTint)
        nowPlayingSheet.miniPlayPauseBtn.setColorFilter(iconTint)
        nowPlayingSheet.miniNextBtn.setColorFilter(iconTint)
        nowPlayingSheet.miniProgressBar.progressTintList = ColorStateList.valueOf(t.accent)
        nowPlayingSheet.miniProgressBar.progressBackgroundTintList = ColorStateList.valueOf(t.accentLight)
        nowPlayingSheet.collapseBtn.setTextColor(t.textPrimary)
        updateQueueInPlayerButton(t)
    }

    private fun updateQueueInPlayerButton(t: ThemeColors) {
        if (!::btnQueueInPlayer.isInitialized) return
        val active = ::nowPlayingSheet.isInitialized && nowPlayingSheet.isQueueVisible
        val lineColor = if (active) t.accent else t.textPrimary
        btnQueueInPlayer.setImageDrawable(createStackedLinesDrawable(lineColor))
        btnQueueInPlayer.background = if (active) {
            GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(t.accentLight)
            }
        } else {
            null
        }
    }

    private fun createStackedLinesDrawable(lineColor: Int): android.graphics.drawable.Drawable {
        return object : android.graphics.drawable.Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = lineColor
                style = Paint.Style.FILL
            }

            override fun draw(canvas: Canvas) {
                val b = bounds
                val w = b.width().toFloat()
                val h = b.height().toFloat()
                if (w <= 0f || h <= 0f) return

                val lineW = w * 0.68f
                val lineH = (h * 0.09f).coerceAtLeast(3f)
                val gap = h * 0.16f
                val totalH = lineH * 3f + gap * 2f
                val left = b.left + (w - lineW) / 2f
                val right = left + lineW
                val startY = b.top + (h - totalH) / 2f
                val radius = lineH / 2f

                for (i in 0 until 3) {
                    val top = startY + i * (lineH + gap)
                    canvas.drawRoundRect(left, top, right, top + lineH, radius, radius, paint)
                }
            }

            override fun setAlpha(alpha: Int) {
                paint.alpha = alpha
            }

            override fun setColorFilter(colorFilter: ColorFilter?) {
                paint.colorFilter = colorFilter
            }

            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }


    private fun applyNowPlayingSheetSurface(t: ThemeColors, progress: Float) {
        if (!::nowPlayingSheet.isInitialized) return
        val alpha = (242 - (62 * progress)).toInt().coerceIn(170, 245)
        val strokeAlpha = ((1f - progress) * 55).toInt().coerceIn(0, 55)
        val strokeBase = if (t.isDark) Color.WHITE else Color.BLACK
        nowPlayingSheet.background = GradientDrawable().apply {
            cornerRadius = dp(18) * (1f - progress)
            setColor(ColorUtils.setAlphaComponent(t.bgBase, alpha))
            setStroke(dp(1), ColorUtils.setAlphaComponent(strokeBase, strokeAlpha))
        }
    }

    private var artistChannelControllerInstance: ArtistChannelController? = null

    private fun getOrCreateArtistChannelController(): ArtistChannelController {
        artistChannelControllerInstance?.let { return it }
        val ctrl = ArtistChannelController(
            context = this,
            scope = lifecycleScope,
            dp = ::dp,
            getGlassDrawable = { isDark -> getGlassDrawable(isDark) },
            coverArtManager = coverArtManager,
            statsManager = usageStatsManager,
            hasCustomArtistCover = { name -> hasCustomArtistCover(name) },
            onEditArtistCover = { artistName, onUpdated ->
                val allTracks = getAllLocalAudioFiles()
                val fallback = usageStatsManager.getTopArtists(allTracks, 20)
                    .firstOrNull { it.artistName.equals(artistName, ignoreCase = true) }
                    ?.tracks?.firstOrNull()
                showCoverEditOptions(
                    title = "Foto de $artistName",
                    type = CoverArtManager.TargetType.ARTIST,
                    key = artistName,
                    hasCustom = hasCustomArtistCover(artistName)
                ) { bmp ->
                    onUpdated(bmp)
                    if (bmp == null && fallback != null) {
                        // Refrescar tira del inicio si se restauró portada
                    }
                    refreshHomeArtistsOnly()
                }
            },
            onPlayLocalTracks = { trackFile, tracks, label ->
                playLocalTrackWithQueue(
                    trackFile = trackFile,
                    queueFiles = tracks,
                    playlistLabel = label,
                    expandPlayer = false
                )
            },
            onPlayYtQueue = { entries, startIndex, label ->
                val first = entries.getOrNull(startIndex) ?: return@ArtistChannelController
                val vid = first["id"].orEmpty()
                val vTitle = first["title"].orEmpty()
                val vThumb = first["thumbnail"].orEmpty().ifBlank {
                    if (vid.length == 11) "https://i.ytimg.com/vi/$vid/hqdefault.jpg" else ""
                }
                if (vid.isEmpty()) return@ArtistChannelController

                val colaPendiente = entries.mapIndexedNotNull { i, entry ->
                    val eId = entry["id"].orEmpty()
                    val eTitle = entry["title"].orEmpty().replace("|", "-").trim()
                    val eThumb = entry["thumbnail"].orEmpty().ifBlank {
                        if (eId.length == 11) "https://i.ytimg.com/vi/$eId/hqdefault.jpg" else ""
                    }
                    if (i != startIndex && eId.isNotBlank() && eTitle.isNotBlank()) {
                        "PENDING_YT|$eId|$eTitle|$eThumb|https://www.youtube.com/watch?v=$eId"
                    } else null
                }
                resetLoopState()
                lastRecordedStatTrackKey = null
                nombrePlaylistActual = label
                playlistActual = mutableListOf(
                    "PENDING_YT|$vid|${vTitle.replace("|", "-")}|$vThumb|https://www.youtube.com/watch?v=$vid"
                ).apply { addAll(colaPendiente) }
                currentIndex = 0
                if (::queueAdapter.isInitialized) queueAdapter.updateList(playlistActual)
                reproducirDesdeYoutube(vid, vTitle, vThumb, nombrePlaylistActual, irAInicio = false)
            },
            onDownloadPlaylistUrl = { url ->
                mostrarDialogoDescargaPlaylist(url)
            },
            onClosed = {
                artistChannelOverlay = null
                activeArtistChannelStat = null
                if (::tabScrollView.isInitialized && currentSheetSlideProgress <= 0.88f) {
                    tabScrollView.visibility = View.VISIBLE
                    tabScrollView.alpha = 1f
                }
            }
        )
        artistChannelControllerInstance = ctrl
        return ctrl
    }

    private fun openArtistChannelOverlay(artist: UsageStatsManager.ArtistStat) {
        val ctrl = getOrCreateArtistChannelController()
        activeArtistChannelStat = artist
        if (::tabScrollView.isInitialized) {
            tabScrollView.visibility = View.GONE
        }
        ctrl.open(
            hostContainer = contentFrame,
            artist = artist,
            theme = currentTheme,
            topInsetPx = statusBarTopInsetPx
        )
        artistChannelOverlay = ctrl.overlayView
    }

    private fun closeArtistChannelOverlay() {
        artistChannelControllerInstance?.close(notifyHost = true)
        artistChannelOverlay = null
        activeArtistChannelStat = null
        if (::tabScrollView.isInitialized && currentSheetSlideProgress <= 0.88f) {
            tabScrollView.visibility = View.VISIBLE
            tabScrollView.alpha = 1f
        }
    }


    private val playlistsController by lazy {
        PlaylistsController(
            activity = this,
            views = {
                PlaylistsViews(
                    foldersContainer = playlistFoldersContainer,
                    btnCrearPlaylist = btnCrearPlaylist,
                    txtFoldersHeader = txtFoldersHeader,
                    txtFolderTitle = txtFolderTitle,
                    songsListVerticalContainer = songsListVerticalContainer,
                    btnSelectMode = btnSelectMode,
                    selectionActionsScroll = selectionActionsScroll,
                    btnSelectAll = btnSelectAll,
                    btnAddSelectedToPlaylist = btnAddSelectedToPlaylist,
                    btnRenameSelected = btnRenameSelected,
                    btnDeleteSelected = btnDeleteSelected,
                    btnBackFolder = btnBackFolder,
                    scrollFoldersView = scrollFoldersView,
                    playlistSongsContainer = playlistSongsContainer
                )
            },
            theme = { currentTheme },
            coverArtManager = { coverArtManager },
            getBaseMusicDirectory = { getBaseMusicDirectory() },
            getMapPlaylists = { mapPlaylists },
            reloadMapPlaylists = {
                mapPlaylists = MusicRepository(this).getPlaylists().filterKeys { !it.startsWith(".") }.toMutableMap()
            },
            getPlaylistNames = { viewModel.playlists.value.keys },
            loadLocalMusic = { viewModel.loadLocalMusic() },
            addSongToPlaylist = { path, dest, cb -> viewModel.addSongToPlaylist(path, dest, cb) },
            isSongLiked = { viewModel.isSongLiked(it) },
            toggleLike = { viewModel.toggleLike(it) },
            getPlaylistActual = { playlistActual },
            getCurrentIndex = { currentIndex },
            getCurrentPlaylistName = { nombrePlaylistActual },
            onCurrentPlaylistRenamed = { old, new ->
                nombrePlaylistActual = new
                txtArtist.text = "Playlist: $nombrePlaylistActual"
                musicService?.updatePlaylistName(old, new)
            },
            onFolderDeleted = { musicService?.handleDeletedFolder(it) },
            onSongsDeleted = { musicService?.handleDeletedSongs(it) },
            renameInServiceQueue = { oldPath, newPath ->
                musicService?.playlist?.let { q ->
                    val i = q.indexOf(oldPath)
                    if (i >= 0) q[i] = newPath
                }
            },
            updateQueue = { q ->
                if (::queueAdapter.isInitialized) queueAdapter.updateList(q) else precargarCaratulasCola(q)
            },
            notifyQueueItemChanged = { if (::queueAdapter.isInitialized) queueAdapter.notifyItemChanged(it) },
            setNowPlayingTitle = { txtTitle.text = it },
            playLocalTrackWithQueue = { folderName, queue, idx ->
                resetLoopState()
                lastRecordedStatTrackKey = null
                nombrePlaylistActual = folderName
                playlistActual = queue.toMutableList()
                currentIndex = idx
                if (::queueAdapter.isInitialized) queueAdapter.updateList(playlistActual)
                reproducirCancionActual()
                if (::nowPlayingSheet.isInitialized) nowPlayingSheet.expand()
            },
            launchCoverPicker = { pickCoverLauncher.launch("image/*") },
            refreshHomePlaylistsOnly = { refreshHomePlaylistsOnly() },
            refreshHomeSections = { refreshHomeSections() },
            loadCoverListAsync = { path, img -> loadCoverListAsync(path, img) },
            isTvMode = { isTvMode },
            reloadTvVideo = { loadVideoForCurrentTrack() },
            markFavButtonLiked = { btnFavRadial.setLikedState(true) }
        )
    }

    private fun renderizarListaDeCarpetas(): Unit = playlistsController.renderizarListaDeCarpetas()

    private fun mostrarDialogoCrear(): Unit = playlistsController.mostrarDialogoCrear()

    private fun mostrarDialogoEditar(folderName: String): Unit = playlistsController.mostrarDialogoEditar(folderName)

    private fun deleteAssociatedVideosForSong(audioFile: File): Int = playlistsController.deleteAssociatedVideosForSong(audioFile)

    private fun abrirCarpetaPlaylist(folderName: String): Unit = playlistsController.abrirCarpetaPlaylist(folderName)

    fun showAddToPlaylistDialog(songPath: String): Unit = playlistsController.showAddToPlaylistDialog(songPath)

    private fun getVisiblePlaylistFolders(): List<File> = playlistsController.getVisiblePlaylistFolders()

    private fun getAllLocalAudioFiles(): List<File> = playlistsController.getAllLocalAudioFiles()

    private val downloadController by lazy {
        DownloadDialogsController(
            activity = this,
            scope = lifecycleScope,
            coverArtManager = { coverArtManager },
            prefs = { prefs },
            theme = { currentTheme },
            isStreamOnlyEnabled = { isStreamOnlyEnabled },
            setStreamOnlyEnabled = { isStreamOnlyEnabled = it },
            isAutoDownloadVideoEnabled = { isAutoDownloadVideoEnabled },
            setAutoDownloadVideoEnabled = { isAutoDownloadVideoEnabled = it },
            queueThumbMemoryCache = queueThumbMemoryCache,
            getOrFetchQueueThumbnail = { path -> getOrFetchQueueThumbnail(path) },
            getPlaylistActual = { playlistActual },
            getCurrentIndex = { currentIndex },
            notifyQueueItemChanged = { if (::queueAdapter.isInitialized) queueAdapter.notifyItemChanged(it) },
            startPlaybackWithQueue = { origen, queue, index, irAInicio ->
                resetLoopState()
                lastRecordedStatTrackKey = null
                nombrePlaylistActual = origen
                playlistActual = queue
                currentIndex = index
                if (::queueAdapter.isInitialized) queueAdapter.updateList(playlistActual) else precargarCaratulasCola(playlistActual)
                reproducirCancionActual()
                if (::nowPlayingSheet.isInitialized) {
                    if (irAInicio) nowPlayingSheet.expand() else nowPlayingSheet.expandedScrollView.smoothScrollTo(0, 0)
                }
            },
            getFypRecommendations = { viewModel.fypRecommendations.value },
            loadLocalMusic = { viewModel.loadLocalMusic() },
            downloadSingleTrack = { url, folder, cb -> viewModel.downloadSingleTrack(url, folder, cb) },
            registerPlaylistForDownload = { url, folder, onStatus, onFinished ->
                viewModel.registerPlaylistForDownload(
                    playlistUrl = url,
                    folderName = folder,
                    onStatus = onStatus,
                    onFinished = onFinished
                )
            },
            isTvMode = { isTvMode },
            loadVideoForCurrentTrack = { loadVideoForCurrentTrack() }
        )
    }

    private val activeVideoDownloads: MutableSet<String>
        get() = downloadController.activeVideoDownloads

    private val streamCache: java.util.concurrent.ConcurrentHashMap<String, CachedStream>
        get() = downloadController.streamCache

    private fun loadExternalImageAsync(urlString: String, imageView: ImageView): Unit =
        downloadController.loadExternalImageAsync(urlString, imageView)

    private fun extractStreamThumbInfo(entry: String): Pair<String, String>? =
        downloadController.extractStreamThumbInfo(entry)

    private fun loadCoverListAsync(rutaArchivo: String, imageView: ImageView): Unit =
        downloadController.loadCoverListAsync(rutaArchivo, imageView)

    private fun mostrarDialogoOpcionesDescarga(): Unit =
        downloadController.mostrarDialogoOpcionesDescarga()

    private fun getCachedStreams(ytUrl: String): CachedStream? =
        downloadController.getCachedStreams(ytUrl)

    private suspend fun resolveDirectAudioStreamUrl(ytUrl: String): String? =
        downloadController.resolveDirectAudioStreamUrl(ytUrl)

    private suspend fun resolveDirectVideoStreamUrl(ytUrl: String): String? =
        downloadController.resolveDirectVideoStreamUrl(ytUrl)

    private fun reproducirDesdeYoutube(vid: String, vtitle: String, vthumb: String, origen: String, irAInicio: Boolean): Unit =
        downloadController.reproducirDesdeYoutube(vid, vtitle, vthumb, origen, irAInicio)

    private fun autoDownloadMatchingVideo(ytUrl: String, destFolder: File): Unit =
        downloadController.autoDownloadMatchingVideo(ytUrl, destFolder)

    private fun mostrarDialogoDescargaPlaylist(initialUrl: String = ""): Unit =
        downloadController.mostrarDialogoDescargaPlaylist(initialUrl)

    private val homeController by lazy {
        HomeTabController(
            activity = this,
            views = {
                HomeViews(
                    playlistsSlot = if (::homePlaylistsSlot.isInitialized) homePlaylistsSlot else null,
                    recommendationsSlot = if (::homeRecommendationsSlot.isInitialized) homeRecommendationsSlot else null,
                    artistsSlot = if (::homeArtistsSlot.isInitialized) homeArtistsSlot else null,
                    statsSlot = if (::homeStatsSlot.isInitialized) homeStatsSlot else null,
                    contentFrame = if (::contentFrame.isInitialized) contentFrame else null
                )
            },
            homeSectionsBuilder = { if (::homeSectionsBuilder.isInitialized) homeSectionsBuilder else null },
            coverArtManager = { coverArtManager },
            usageStatsManager = { usageStatsManager },
            theme = { currentTheme },
            dp = { dp(it) },
            cambiarPestana = { cambiarPestana(it) },
            abrirCarpetaPlaylist = { abrirCarpetaPlaylist(it) },
            clearSearchInput = {
                if (::searchInput.isInitialized && searchInput.text.isNotEmpty()) searchInput.text.clear()
            },
            renderizarListaDeCarpetas = { renderizarListaDeCarpetas() },
            showCoverEditOptions = { title, type, key, hasCustom, onResult ->
                showCoverEditOptions(title = title, type = type, key = key, hasCustom = hasCustom) { bmp -> onResult(bmp) }
            },
            openArtistChannelOverlay = { openArtistChannelOverlay(it) },
            playLocalTrack = { trackFile, queueFiles, label, expand ->
                playLocalTrackWithQueue(
                    trackFile = trackFile,
                    queueFiles = queueFiles,
                    playlistLabel = label,
                    expandPlayer = expand
                )
            },
            hasCustomTrackCover = { hasCustomTrackCover(it) },
            refreshIfCurrentTrackMatches = { path, bmp -> refreshIfCurrentTrackMatches(path, bmp) },
            notifyQueueDataSetChanged = { if (::queueAdapter.isInitialized) queueAdapter.notifyDataSetChanged() },
            getVisiblePlaylistFolders = { getVisiblePlaylistFolders() },
            getAllLocalAudioFiles = { getAllLocalAudioFiles() },
            bindChannelAvatar = { name, view, track, size ->
                getOrCreateArtistChannelController().bindChannelAvatarInStrip(name, view, track, size)
            },
            recommendations = { homeRecsManager },
            loadExternalImageAsync = { u, img -> loadExternalImageAsync(u, img) },
            playRecommendation = { id, t, th -> playHomeRecommendation(id, t, th) },
            onOpenHomeSearch = { setHomeSearchExpanded(true, focusInput = true) }
        )
    }

    private fun createHomeCallbacks(): HomeSectionsBuilder.Callbacks =
        homeController.createHomeCallbacks()

    private fun refreshHomeSections(): Unit =
        homeController.refreshHomeSections()

    private fun refreshHomePlaylistsOnly(): Unit =
        homeController.refreshHomePlaylistsOnly()

    private fun refreshHomeRecommendationsOnly(): Unit =
        homeController.refreshHomeRecommendationsOnly(forceCovers = true)

    private fun refreshHomeStatsOnly(): Unit =
        homeController.refreshHomeStatsOnly()

    private fun refreshHomeArtistsOnly(): Unit =
        homeController.refreshHomeArtistsOnly()

    private fun applyThemeToHomeSections(t: ThemeColors): Unit =
        homeController.applyThemeToHomeSections(t)

    private val queueController by lazy {
        QueueTabController(
            activity = this,
            scope = lifecycleScope,
            theme = { currentTheme },
            dp = { dp(it) },
            getPlaylistActual = { playlistActual },
            getCurrentIndex = { currentIndex },
            setCurrentIndex = { currentIndex = it },
            moveQueueItemInService = { from, to ->
                if (musicService != null) {
                    musicService?.moveQueueItem(from, to)
                    true
                } else {
                    false
                }
            },
            onQueueItemClicked = { pos ->
                resetLoopState()
                resetBarraReproduccionCambioTema()
                lastRecordedStatTrackKey = null
                currentIndex = pos
                reproducirCancionActual()
                if (::queueAdapter.isInitialized) queueAdapter.notifyDataSetChanged()
            },
            loadCoverListAsync = { path, imgView -> loadCoverListAsync(path, imgView) },
            extractStreamThumbInfo = { entry -> extractStreamThumbInfo(entry) }
        )
    }

    private val queueThumbMemoryCache: java.util.concurrent.ConcurrentHashMap<String, android.graphics.Bitmap>
        get() = queueController.queueThumbMemoryCache

    private suspend fun getOrFetchQueueThumbnail(entry: String): android.graphics.Bitmap? =
        queueController.getOrFetchQueueThumbnail(entry)

    private fun precargarCaratulasCola(lista: List<String>): Unit =
        queueController.precargarCaratulasCola(lista)

    private val settingsController by lazy {
        SettingsTabController(
            activity = this,
            scope = lifecycleScope,
            handler = android.os.Handler(android.os.Looper.getMainLooper()),
            prefs = { prefs },
            dp = { dp(it) },
            coverArtManager = { coverArtManager },
            getBaseMusicDirectory = { getBaseMusicDirectory() },
            getPlaylistActual = { playlistActual },
            getCurrentIndex = { currentIndex },
            notifyQueueDataSetChanged = { if (::queueAdapter.isInitialized) queueAdapter.notifyDataSetChanged() },
            refreshHomeRecommendationsOnly = { refreshHomeRecommendationsOnly() },
            launchCoverPicker = { pickCoverLauncher.launch("image/*") },
            setVinylBitmap = { bmp -> imgVinyl.bitmap = bmp },
            updateNowPlayingMeta = { _ -> musicService?.isPlaying() },
            isAudioPlaying = { musicService?.isPlaying() == true },
            pausePlayback = { musicService?.togglePlayPause() },
            isCrossfadeEnabled = { isCrossfadeEnabled },
            onCrossfadeChanged = { checked ->
                isCrossfadeEnabled = checked
                musicService?.isCrossfadeEnabled = checked
            },
            animateThemeTransition = { theme -> animateThemeTransition(theme) },
            isTvMode = { isTvMode },
            getDynamicThemeMode = { dynamicThemeMode },
            setDynamicThemeMode = { mode -> dynamicThemeMode = mode },
            onDynamicThemeEnabled = {
                if (isTvMode && isVideoPrepared && tvTextureView.isAvailable) {
                    startRealtimeVideoThemeForCurrentTrack(tvTextureView)
                } else {
                    val bmp = imgVinyl.bitmap
                    if (bmp != null) {
                        extraerTemaDinamicoDeCaratula(bmp)
                    } else {
                        animateThemeTransition(
                            buildDynamicThemeColors(currentTheme.accent, currentTheme.w2c1, dynamicThemeMode.forcedDark)
                        )
                    }
                }
            },
            stopLiveVideoTheme = {
                liveThemeAnimator?.cancel()
                liveVideoThemeController?.stopAndRestore(currentTheme.accent, currentTheme.w2c1)
            },
            onRefreshDynamicTheme = { bmp ->
                if (isDynamicThemeEnabled) extraerTemaDinamicoDeCaratula(bmp)
            },
            mostrarDialogoOpcionesDescarga = { mostrarDialogoOpcionesDescarga() }
        )
    }

    private fun mostrarDialogoSleepTimer(): Unit =
        settingsController.mostrarDialogoSleepTimer()

    private fun mostrarSelectorTemas(): Unit =
        settingsController.mostrarSelectorTemas()

    private fun solicitarExencionBateria(): Unit =
        settingsController.solicitarExencionBateria()

    private fun handleEditCurrentTrackCoverClick(): Unit =
        settingsController.handleEditCurrentTrackCoverClick()

    private fun showCoverEditOptions(
        title: String,
        type: CoverArtManager.TargetType,
        key: String,
        hasCustom: Boolean,
        onResult: (Bitmap?) -> Unit
    ): Unit = settingsController.showCoverEditOptions(title, type, key, hasCustom, onResult)

    private fun refreshIfCurrentTrackMatches(trackPath: String, customBitmap: Bitmap?): Unit =
        settingsController.refreshIfCurrentTrackMatches(trackPath, customBitmap)

    private fun hasCustomTrackCover(trackPath: String): Boolean =
        settingsController.hasCustomTrackCover(trackPath)

    private fun hasCustomArtistCover(artistName: String): Boolean =
        settingsController.hasCustomArtistCover(artistName)

    // ---- Estado delegado en PlayerControlsController ----
    private var playlistActual: MutableList<String>
        get() = playerControls.playlistActual
        set(v) { playerControls.playlistActual = v }

    private var currentIndex: Int
        get() = playerControls.currentIndex
        set(v) { playerControls.currentIndex = v }

    private var nombrePlaylistActual: String
        get() = playerControls.nombrePlaylistActual
        set(v) { playerControls.nombrePlaylistActual = v }

    private var isLooping: Boolean
        get() = playerControls.isLooping
        set(v) { playerControls.isLooping = v }

    private var pendingPlayRequest: Boolean
        get() = playerControls.pendingPlayRequest
        set(v) { playerControls.pendingPlayRequest = v }

    private var lastRecordedStatTrackKey: String?
        get() = playerControls.lastRecordedStatTrackKey
        set(v) { playerControls.lastRecordedStatTrackKey = v }

    private var lastListenTickRealtimeMs: Long
        get() = playerControls.lastListenTickRealtimeMs
        set(v) { playerControls.lastListenTickRealtimeMs = v }

    // ---- Helpers ----
    private fun startAndBindMusicService() {
        val intent = Intent(this, MusicPlaybackService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun buildPlaylistsViews(): PlaylistsViews = PlaylistsViews(
        foldersContainer = playlistFoldersContainer,
        btnCrearPlaylist = btnCrearPlaylist,
        txtFoldersHeader = txtFoldersHeader,
        txtFolderTitle = txtFolderTitle,
        songsListVerticalContainer = songsListVerticalContainer,
        btnSelectMode = btnSelectMode,
        selectionActionsScroll = selectionActionsScroll,
        btnSelectAll = btnSelectAll,
        btnAddSelectedToPlaylist = btnAddSelectedToPlaylist,
        btnRenameSelected = btnRenameSelected,
        btnDeleteSelected = btnDeleteSelected,
        btnBackFolder = btnBackFolder,
        scrollFoldersView = scrollFoldersView,
        playlistSongsContainer = playlistSongsContainer
    )

    // ---- Controladores finales ----
    private val playerControls by lazy {
        PlayerControlsController(
            activity = this,
            scope = lifecycleScope,
            handler = handler,
            musicService = { musicService },
            startAndBindService = { startAndBindMusicService() },
            theme = { currentTheme },
            wavySeekBar = { wavySeekBar },
            txtCurrentTime = { txtCurrentTime },
            txtTotalTime = { txtTotalTime },
            btnPlayPause = { btnPlayPause },
            dotLoop = { dotLoop },
            btnFavRadial = { btnFavRadial },
            currentTitle = { if (::txtTitle.isInitialized) txtTitle.text?.toString().orEmpty() else null },
            getMapPlaylists = { mapPlaylists },
            updateQueueUi = { q -> if (::queueAdapter.isInitialized) queueAdapter.updateList(q) else precargarCaratulasCola(q) },
            expandPlayerSheet = { if (::nowPlayingSheet.isInitialized) nowPlayingSheet.expand() },
            updateMiniProgress = { if (::nowPlayingSheet.isInitialized) nowPlayingSheet.updateMiniProgress(it) },
            shouldRefreshHomeStats = {
                ::tabScrollView.isInitialized && tabScrollView.currentPage == 0 &&
                    ::nowPlayingSheet.isInitialized && nowPlayingSheet.state == NowPlayingSheetLayout.SheetState.COLLAPSED
            },
            refreshHomeStatsOnly = { refreshHomeStatsOnly() },
            isTvMode = { isTvMode },
            isVideoPrepared = { isVideoPrepared },
            isVideoSeeking = { isVideoSeeking },
            getVideoPlayer = { videoMediaPlayer },
            setVideoLooping = { videoMediaPlayer?.isLooping = it },
            getLastVideoSeekRealtimeMs = { lastVideoSeekRealtimeMs },
            seekVideoSafely = { vp, ms, start -> seekVideoSafely(vp, ms, start) },
            isVisualizerActive = { tvController.audioVisualizer != null },
            updateLyricsForPosition = { updateLyricsForPosition(it) },
            onSimulatedBeat = { v -> imgVinyl.beatPulse = v; waveBackgroundView.bassEnergy = v },
            usageStatsManager = { if (::usageStatsManager.isInitialized) usageStatsManager else null },
            toggleLike = { viewModel.toggleLike(it) },
            downloadSingleTrack = { url, folder, cb -> viewModel.downloadSingleTrack(url, folder, cb) },
            loadLocalMusic = { viewModel.loadLocalMusic() },
            autoDownloadMatchingVideo = { url, dest -> autoDownloadMatchingVideo(url, dest) }
        )
    }

    private val searchController by lazy {
        SearchTabController(
            activity = this,
            scope = lifecycleScope,
            theme = { currentTheme },
            contentFrame = { if (::contentFrame.isInitialized) contentFrame else null },
            playlistViews = { buildPlaylistsViews() },
            getMapPlaylists = { mapPlaylists },
            loadCoverListAsync = { p, img -> loadCoverListAsync(p, img) },
            loadExternalImageAsync = { u, img -> loadExternalImageAsync(u, img) },
            playQueue = { label, queue, idx -> playerControls.playQueue(label, queue, idx, true) },
            mostrarDialogoDescargaPlaylist = { mostrarDialogoDescargaPlaylist(it) },
            reproducirDesdeYoutube = { vid, t, th, origen, ir -> reproducirDesdeYoutube(vid, t, th, origen, ir) },
            loadLocalMusic = { viewModel.loadLocalMusic() },
            downloadSingleTrack = { url, folder, cb -> viewModel.downloadSingleTrack(url, folder, cb) },
            autoDownloadMatchingVideo = { url, dest -> autoDownloadMatchingVideo(url, dest) },
            onOpenArtistChannel = { artistName: String, _: String, _: String ->
                val localMatches = getAllLocalAudioFiles().filter { file ->
                    file.nameWithoutExtension.contains(artistName, ignoreCase = true) ||
                        (file.parentFile?.name.orEmpty()).contains(artistName, ignoreCase = true)
                }
                val stat = UsageStatsManager.ArtistStat(
                    artistName = artistName,
                    listenMs = 0L,
                    playCount = 0,
                    tracks = localMatches
                )
                openArtistChannelOverlay(stat)
            }
        )
    }

    // ---- Wrappers (tipos explícitos) ----
    private fun resetBarraReproduccionCambioTema(): Unit = playerControls.resetBarraReproduccionCambioTema()
    private fun toggleFavCurrentSong(): Unit = playerControls.toggleFavCurrentSong()
    private fun resetLoopState(): Unit = playerControls.resetLoopState()
    private fun reproducirCancionActual(): Unit = playerControls.reproducirCancionActual()
    private fun togglePlayPause(): Unit = playerControls.togglePlayPause()
    private fun reproducirSiguiente(): Unit = playerControls.reproducirSiguiente()
    private fun reproducirAnterior(): Unit = playerControls.reproducirAnterior()
    private fun actualizarBarraProgreso(): Unit = playerControls.actualizarBarraProgreso()
    private fun formatTime(ms: Int): String = playerControls.formatTime(ms)
    private fun playLocalTrackWithQueue(trackFile: File, queueFiles: List<File>, playlistLabel: String, expandPlayer: Boolean): Unit =
        playerControls.playLocalTrackWithQueue(trackFile, queueFiles, playlistLabel, expandPlayer)
    private fun recordTrackStartedAsync(songPath: String, title: String, playlistName: String): Unit =
        playerControls.recordTrackStartedAsync(songPath, title, playlistName)
    private fun flushPendingListenTime(): Unit = playerControls.flushPendingListenTime()

    // ---- Recomendado para vos (4x2) ----
    private val volatileRecsCache by lazy {
        VolatileRecommendationCache(this, lifecycleScope) { ytUrl -> resolveDirectAudioStreamUrl(ytUrl) }
    }

    private val homeRecsManager by lazy {
        HomeRecommendationsManager(lifecycleScope, usageStatsManager, volatileRecsCache) { query, limit ->
            YtDlpRepository(this).getSongRecommendations(query, limit)
        }
    }

    private fun playHomeRecommendation(videoId: String, title: String, thumbnailUrl: String) {
        val ytUrl = "https://www.youtube.com/watch?v=$videoId"
        volatileRecsCache.getReadyFile(videoId)?.let { f ->
            val prev = streamCache[ytUrl]
            streamCache[ytUrl] = CachedStream(
                audioUrl = Uri.fromFile(f).toString(),
                videoUrl = prev?.videoUrl,
                timestampMs = System.currentTimeMillis()
            )
        }
        reproducirDesdeYoutube(videoId, title, thumbnailUrl, "Recomendados", false)
    }
}
