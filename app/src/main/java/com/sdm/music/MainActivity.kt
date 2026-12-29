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
import android.text.TextUtils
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
    private lateinit var cavaBackgroundView: AudioCavaBackgroundView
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
    private lateinit var txtLyricsSourceBadge: TextView
    private lateinit var btnChangeLyrics: Button
    private lateinit var btnToggleLyricsExpand: Button
    private lateinit var btnReloadLyrics: Button
    private lateinit var btnOffsetMinus: Button
    private lateinit var btnOffsetReset: Button
    private lateinit var btnOffsetPlus: Button
    private lateinit var btnLyricsCopy: Button
    private lateinit var lyricsFrameContainer: FrameLayout
    private lateinit var lyricsScrollView: ScrollView
    private lateinit var lyricsLinesContainer: LinearLayout
    private lateinit var btnResyncLyrics: TextView
    private var btnResyncBg: FrostedGlassDrawable? = null
    private lateinit var txtTitle: TextView
    private lateinit var txtArtist: TextView
    private lateinit var wavySeekBar: WavySeekBar
    private lateinit var txtCurrentTime: TextView
    private lateinit var txtTotalTime: TextView
    private lateinit var btnPrev: ImageButton
    private lateinit var btnPlayPause: ExpressivePlayPauseButton
    private lateinit var btnNext: ImageButton
    private lateinit var floatingToolbar: LinearLayout
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnFavRadial: RadialLikeButton
    private lateinit var wrapLoop: LinearLayout
    private lateinit var btnLoopIcon: ImageView
    private lateinit var dotLoop: View
    private lateinit var btnTvModeToolbar: ImageButton
    private lateinit var btnDownloadStream: ImageButton
    private lateinit var btnQueueInPlayer: ImageButton
    private lateinit var btnAddToPlaylist: Button
    private lateinit var btnPlayerOptions: ImageButton

    private var isShufflePulseActive: Boolean = false
    private var shufflePulseAnimator: ValueAnimator? = null
    private var playingFromPillDrawable: FrostedGlassDrawable? = null
    private var prevWingDrawable: FrostedGlassDrawable? = null
    private var nextWingDrawable: FrostedGlassDrawable? = null
    private var toolbarBgDrawable: FrostedGlassDrawable? = null
    private var shufflePillDrawable: GradientDrawable? = null
    private var loopPillDrawable: GradientDrawable? = null
    private var tvToolbarPillDrawable: GradientDrawable? = null
    private var downloadToolbarPillDrawable: GradientDrawable? = null
    private var queueToolbarPillDrawable: GradientDrawable? = null
    private val activeQuickDownloadKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private var quickDownloadCheckJob: kotlinx.coroutines.Job? = null
    private var addPlaylistPillDrawable: FrostedGlassDrawable? = null
    private var playerOptionsPillDrawable: FrostedGlassDrawable? = null
    private var bottomNavDrawable: FrostedGlassDrawable? = null
    private var navPillDrawables: List<GradientDrawable> = emptyList()
    private var homeSearchCardDrawable: FrostedGlassDrawable? = null
    private var homeSearchLeadingChipDrawable: FrostedGlassDrawable? = null
    private var homeSearchArrowChipDrawable: FrostedGlassDrawable? = null
    private var downloadBannerDrawable: FrostedGlassDrawable? = null
    private var lyricsCardDrawable: FrostedGlassDrawable? = null
    private var playlistSearchBar: M3ExpressiveSearchBar? = null
    private lateinit var sheetBackdropScrim: View
    private lateinit var homeSearchLeadingIcon: ImageView
    private lateinit var homeSearchArrowIcon: ImageView
    private lateinit var txtFypHeader: TextView
    private lateinit var fypContainer: LinearLayout
    
    private lateinit var txtFoldersHeader: TextView
    private lateinit var txtFolderTitle: TextView
    private lateinit var btnPlaylistFavorite: RadialLikeButton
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
    private lateinit var homeSearchCollapsibleContainer: FrameLayout
    private var isHomeSearchExpanded: Boolean = false
    private var lastPendingDownloadsCount: Int = 0
    private var prevPendingDownloadsCount: Int = -1
    private var lastQueueStatusUiMs: Long = 0L
    private var lastRenderedBarState: DownloadBarUiState? = null
    private var coverLibraryRefreshJob: kotlinx.coroutines.Job? = null
    private var lastLibraryUiRefreshMs: Long = 0L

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
    private var isCustomThemeMode: Boolean = false
    private val isDynamicThemeEnabled: Boolean get() = dynamicThemeMode.isDynamic
    private var lastAppliedGlassDark: Boolean? = null
    private var savedStaticTheme: ThemeColors? = null
    private var pendingCavaPermissionCallback: ((Boolean) -> Unit)? = null
    private val reqCodeCavaAudio = 1002

    private val spectrumListener = object : AudioSpectrumBus.StateListener {
        override fun onSpectrumPlaybackStateChanged(isPlaying: Boolean) = Unit
        override fun onEnergyUpdate(bassNorm: Float, midNorm: Float) {
            val apply = {
                if (::imgVinyl.isInitialized &&
                    RellyAppearanceConfig.backgroundAnimationMode == BackgroundAnimationMode.CAVA &&
                    musicService?.isSpectrumVisualizerActive() == true
                ) {
                    imgVinyl.beatPulse = bassNorm
                    imgVinyl.midPulse = midNorm
                }
            }
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                apply()
            } else {
                handler.post(apply)
            }
        }
    }

    private lateinit var coverArtManager: CoverArtManager
    private lateinit var usageStatsManager: UsageStatsManager
    private lateinit var homeSectionsBuilder: HomeSectionsBuilder
    private lateinit var nowPlayingSheet: NowPlayingSheetLayout
    private lateinit var contentColumn: LinearLayout
    private lateinit var contentFrame: FrameLayout
    private lateinit var homeContent: LinearLayout
    private lateinit var settingsContent: LinearLayout
    private lateinit var homeHeaderTitle: TextView
    private lateinit var downloadProgressBanner: LinearLayout
    private lateinit var txtDownloadProgressStatus: TextView
    private lateinit var txtDownloadProgressFolder: TextView
    private lateinit var txtDownloadProgressPercent: TextView
    private lateinit var wavyDownloadBar: WavyDownloadProgressView
    private var isDownloadBannerVisible: Boolean = false
    private var lastDownloadBarContextKey: String = ""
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
            txtTitle.isSelected = true
            txtArtist.text = "Playlist: $playlistName"
            if (::imgVinyl.isInitialized) {
                imgVinyl.syncWaveColors(currentTheme.accent, currentTheme.w2c1, triggerPulse = true)
            }

            val isStream = songPath.startsWith("LIVE_STREAM|") || songPath.startsWith("PENDING_YT|")
            syncCurrentTrackFavoriteButton()
            refreshQuickDownloadButtonVisibility()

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
            playlistsController.refreshSongRowsTheme(currentTheme)
            artistChannelControllerInstance?.refreshPlayingHighlight()
        }

        override fun onPlaybackStateChanged(isPlaying: Boolean) {
            if (::nowPlayingSheet.isInitialized) {
                nowPlayingSheet.miniPlayPauseBtn.setPlayingMorph(isPlaying)
            }
            lyricsController.updateSyncLoopState()
            if (isPlaying) {
                btnPlayPause.setPlayingMorph(true)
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
                btnPlayPause.setPlayingMorph(false)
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
            } else if (currentPath != null && !currentPath.startsWith("LIVE_STREAM|") && !currentPath.startsWith("PENDING_YT|")) {
                lifecycleScope.launch(Dispatchers.IO) {
                    val fallbackBmp = coverArtManager.loadRealTrackBitmap(File(currentPath), 600)
                    withContext(Dispatchers.Main) {
                        if (fallbackBmp != null && playlistActual.getOrNull(currentIndex) == currentPath) {
                            imgVinyl.bitmap = fallbackBmp
                            imgVinyl.syncWaveColors(currentTheme.accent, currentTheme.w2c1, triggerPulse = true)
                            if (::nowPlayingSheet.isInitialized) {
                                nowPlayingSheet.updateNowPlayingMeta(
                                    txtTitle.text.toString(),
                                    nombrePlaylistActual,
                                    fallbackBmp,
                                    musicService?.isPlaying() == true
                                )
                            }
                            if (!isTvMode) {
                                extraerTemaDinamicoDeCaratula(fallbackBmp)
                            }
                        }
                    }
                }
            }
        }

        override fun onQueueUpdated(newList: MutableList<String>, currentIndex: Int) {
            playlistActual = newList
            this@MainActivity.currentIndex = currentIndex
            if (::queueAdapter.isInitialized) queueAdapter.updateList(playlistActual) else precargarCaratulasCola(playlistActual)
            refreshQuickDownloadButtonVisibility()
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
            txtTitle.isSelected = true
            txtArtist.text = "Lista de Reproduccion"
            txtCurrentTime.text = "00:00"
            txtTotalTime.text = "00:00"
            wavySeekBar.progress = 0f
            wavySeekBar.isWaving = false
            imgVinyl.isSpinning = false
            imgVinyl.bitmap = null
            btnPlayPause.setPlayingMorph(false)
            if (::nowPlayingSheet.isInitialized) {
                nowPlayingSheet.updateNowPlayingMeta("Sin reproducción", "Toca para abrir el reproductor", null, false)
                nowPlayingSheet.miniCoverView.setImageBitmap(null)
                nowPlayingSheet.updateMiniProgress(0f)
            }
            if (isTvMode) loadVideoForCurrentTrack()
            if (::queueAdapter.isInitialized) queueAdapter.updateList(playlistActual) else precargarCaratulasCola(playlistActual)
            refreshQuickDownloadButtonVisibility()
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? MusicPlaybackService.LocalBinder ?: return
            musicService = binder.getService().also { srv ->
                isServiceBound = true
                srv.isCrossfadeEnabled = isCrossfadeEnabled
                srv.isLooping = isLooping
                srv.applyEqualizerSettingsFromPrefs()
                isSyncingFromServiceBind = true
                srv.setPlaybackListener(playbackListener)
                isSyncingFromServiceBind = false
                srv.syncSpectrumVisualizerState()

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
                    refreshQuickDownloadButtonVisibility()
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
        RellyAppearanceConfig.loadFromPrefs(prefs)
        isCrossfadeEnabled = prefs.getBoolean("CROSSFADE", false)
        isAutoDownloadVideoEnabled = prefs.getBoolean("AUTO_DOWNLOAD_VIDEO", true)
        isStreamOnlyEnabled = prefs.getBoolean("STREAM_ONLY_MODE", false)
        val savedThemeName = prefs.getString("APP_THEME", DynamicThemeMode.DARK.prefKey) ?: DynamicThemeMode.DARK.prefKey
        isCustomThemeMode = savedThemeName == RellyAppearanceConfig.CUSTOM_THEME_PREF_KEY
        dynamicThemeMode = if (isCustomThemeMode) DynamicThemeMode.OFF else DynamicThemeMode.fromPref(savedThemeName)
        currentTheme = when {
            isCustomThemeMode -> buildCustomThemeColors(
                prefs.getInt(RellyAppearanceConfig.PREF_CUSTOM_BG_COLOR, RellyAppearanceConfig.DEFAULT_CUSTOM_BG_COLOR),
                prefs.getInt(RellyAppearanceConfig.PREF_CUSTOM_ACCENT_COLOR, RellyAppearanceConfig.DEFAULT_CUSTOM_ACCENT_COLOR)
            )
            dynamicThemeMode.isDynamic ->
                buildDynamicThemeColors(Color.parseColor("#D50000"), Color.parseColor("#880E4F"), dynamicThemeMode.forcedDark)
            else ->
                THEMES[savedThemeName] ?: THEMES["Blanco con rojo"]!!
        }

        val statusResId = resources.getIdentifier("status_bar_height", "dimen", "android")
        statusBarTopInsetPx = if (statusResId > 0) resources.getDimensionPixelSize(statusResId) else dp(28)

        coverArtManager = CoverArtManager(this, getBaseMusicDirectory())
        usageStatsManager = UsageStatsManager(this)
        homeSectionsBuilder = HomeSectionsBuilder(this, coverArtManager, usageStatsManager, ::dp)

        mainLayout = CoordinatorLayout(this)
        waveBackgroundView = WaveMeshGradientView(this).apply { theme = currentTheme }
        cavaBackgroundView = AudioCavaBackgroundView(this).apply { theme = currentTheme }
        AudioSpectrumBus.addListener(cavaBackgroundView)
        AudioSpectrumBus.addListener(spectrumListener)
        mainLayout.addView(waveBackgroundView, CoordinatorLayout.LayoutParams(CoordinatorLayout.LayoutParams.MATCH_PARENT, CoordinatorLayout.LayoutParams.MATCH_PARENT))
        mainLayout.addView(cavaBackgroundView, CoordinatorLayout.LayoutParams(CoordinatorLayout.LayoutParams.MATCH_PARENT, CoordinatorLayout.LayoutParams.MATCH_PARENT))
        syncBackgroundAnimationViews()
        
        crearPantallaReproductor()
        updateUIColors(currentTheme)
        setContentView(mainLayout)
        YtDlpConcurrencyGuard.markUiStarted()
        YtDlpWarmEngineService.ensureStarted(this)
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
                val fRecien = MusicRepository.getRecentDownloadsFolder(this@MainActivity, createIfMissing = false)
                if (fRecien.exists() && !tempMap.containsKey(MusicRepository.RECENT_PLAYLIST_NAME)) {
                    tempMap[MusicRepository.RECENT_PLAYLIST_NAME] = emptyList()
                }
                val activeFolder = viewModel.downloadBarState.value.folderName
                if (activeFolder.isNotBlank() && !activeFolder.startsWith(".") && !tempMap.containsKey(activeFolder)) {
                    tempMap[activeFolder] = emptyList()
                }
                mapPlaylists = tempMap
                refreshQuickDownloadButtonVisibility()
                lastLibraryUiRefreshMs = SystemClock.elapsedRealtime()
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
                txtFypHeader.setTextColor(neutralPrimaryInk(currentTheme))
                txtFypHeader.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                fypContainer.markSkipMonoTree()
                recs.forEachIndexed { idx, item ->
                    val vid = item["id"] ?: ""
                    val vtitle = item["title"] ?: ""
                    val vthumb = item["thumbnail"] ?: ""

                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, 0, 0, dp(3)) }
                        attachElasticPressFeedback(0.98f)
                    }
                    applyM3SegmentedBackground(row, idx, recs.size, currentTheme, ::dp, isActive = false, outerDp = 22, innerDp = 8, onElevatedSurface = true)

                    val coverSize = dp(50)
                    val imgC = ImageView(this@MainActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(coverSize, coverSize).apply { marginEnd = dp(12) }
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        clipToOutline = true
                        outlineProvider = SharedOutlines.rounded(dp(14).toFloat())
                        setBackgroundColor(m3ChipBg(currentTheme, active = false))
                    }
                    loadExternalImageAsync(vthumb, imgC)
                    val txtN = TextView(this@MainActivity).apply {
                        text = vtitle
                        textSize = 14.5f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setTextColor(neutralPrimaryInk(currentTheme))
                        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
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
            CoverArtUpdateBus.events.collect { event ->
                val audioFile = File(event.audioPath)
                coverArtManager.invalidateTrackAndPlaylist(audioFile)
                val currentPath = playlistActual.getOrNull(currentIndex)
                if (currentPath == event.audioPath) {
                    val freshBmp = withContext(Dispatchers.IO) {
                        coverArtManager.loadRealTrackBitmap(audioFile, 600)
                    }
                    if (freshBmp != null && playlistActual.getOrNull(currentIndex) == event.audioPath) {
                        imgVinyl.bitmap = freshBmp
                        imgVinyl.syncWaveColors(currentTheme.accent, currentTheme.w2c1, triggerPulse = true)
                        if (::nowPlayingSheet.isInitialized) {
                            nowPlayingSheet.updateNowPlayingMeta(
                                txtTitle.text.toString(),
                                nombrePlaylistActual,
                                freshBmp,
                                musicService?.isPlaying() == true
                            )
                        }
                        if (!isTvMode) {
                            extraerTemaDinamicoDeCaratula(freshBmp)
                        }
                        musicService?.refreshCurrentAlbumArt()
                    }
                }
                if (::queueAdapter.isInitialized) {
                    val qIdx = playlistActual.indexOf(event.audioPath)
                    if (qIdx >= 0) queueAdapter.notifyItemChanged(qIdx)
                }
                playlistsController.invalidateLibraryCache()
                if (lastPendingDownloadsCount > 0) {
                    if (coverLibraryRefreshJob?.isActive != true) {
                        coverLibraryRefreshJob = lifecycleScope.launch {
                            kotlinx.coroutines.delay(1800L)
                            if (SystemClock.elapsedRealtime() - lastLibraryUiRefreshMs >= 1500L) {
                                lastLibraryUiRefreshMs = SystemClock.elapsedRealtime()
                                refreshHomeSections()
                                renderizarListaDeCarpetas()
                            }
                        }
                    }
                } else {
                    coverLibraryRefreshJob?.cancel()
                    coverLibraryRefreshJob = null
                    lastLibraryUiRefreshMs = SystemClock.elapsedRealtime()
                    refreshHomeSections()
                    renderizarListaDeCarpetas()
                }
            }
        }

        lifecycleScope.launch {
            viewModel.downloadBarState.collect { state ->
                if (!::downloadProgressBanner.isInitialized) return@collect
                val prev = lastRenderedBarState
                if (prev == state) return@collect
                lastRenderedBarState = state

                if (!state.visible) {
                    if (isDownloadBannerVisible) {
                        isDownloadBannerVisible = false
                        lastDownloadBarContextKey = ""
                        downloadProgressBanner.visibility = View.GONE
                        wavyDownloadBar.reset()
                        applyTopBannerContentSpacing(false)
                    }
                } else {
                    if (!isDownloadBannerVisible) {
                        isDownloadBannerVisible = true
                        downloadProgressBanner.visibility = View.VISIBLE
                        applyTopBannerContentSpacing(true)
                    }
                    val contextKey = "${state.folderName}|${state.totalTracks}"
                    val contextChanged = contextKey != lastDownloadBarContextKey
                    lastDownloadBarContextKey = contextKey
                    val hasPlaylistCounter = state.totalTracks > 1 && state.currentTrack > 0
                    if (state.indeterminate) {
                        val statusStr = if (hasPlaylistCounter) {
                            "Preparando ${state.currentTrack} / ${state.totalTracks}"
                        } else {
                            "Preparando..."
                        }
                        if (txtDownloadProgressStatus.text.toString() != statusStr) {
                            txtDownloadProgressStatus.text = statusStr
                        }
                        if (txtDownloadProgressFolder.text.toString() != state.folderName) {
                            txtDownloadProgressFolder.text = state.folderName
                        }
                        val folderVis = if (state.folderName.isNotBlank()) View.VISIBLE else View.GONE
                        if (txtDownloadProgressFolder.visibility != folderVis) {
                            txtDownloadProgressFolder.visibility = folderVis
                        }
                        if (txtDownloadProgressPercent.visibility != View.GONE) {
                            txtDownloadProgressPercent.visibility = View.GONE
                        }
                        if (prev == null || !prev.visible || !prev.indeterminate || contextChanged) {
                            wavyDownloadBar.setIndeterminate()
                        }
                    } else {
                        val pct = state.progressPercent.coerceIn(0, 100)
                        val labelPrefix = if (hasPlaylistCounter) {
                            "Descargando ${state.currentTrack} / ${state.totalTracks}"
                        } else {
                            "Descargando"
                        }
                        val statusStr = if (state.folderName.isNotBlank()) {
                            "$labelPrefix · ${state.folderName}"
                        } else {
                            if (hasPlaylistCounter) labelPrefix else "Descargando..."
                        }
                        if (txtDownloadProgressStatus.text.toString() != statusStr) {
                            txtDownloadProgressStatus.text = statusStr
                        }
                        if (txtDownloadProgressFolder.visibility != View.GONE) {
                            txtDownloadProgressFolder.visibility = View.GONE
                        }
                        if (txtDownloadProgressPercent.visibility != View.VISIBLE) {
                            txtDownloadProgressPercent.visibility = View.VISIBLE
                        }
                        val pctStr = "${pct}%"
                        if (txtDownloadProgressPercent.text.toString() != pctStr) {
                            txtDownloadProgressPercent.text = pctStr
                        }
                        if (prev == null || !prev.visible || prev.indeterminate || prev.progressPercent != pct || contextChanged) {
                            wavyDownloadBar.setProgressPercent(pct, allowDecrease = contextChanged)
                        }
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
                    txtFypHeader.setTextColor(neutralPrimaryInk(currentTheme))
                    txtFypHeader.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    fypContainer.addView(TextView(this@MainActivity).apply {
                        text = "Analizando canción y buscando recomendaciones..."
                        gravity = Gravity.CENTER
                        setPadding(0, 40, 0, 40)
                        setTextColor(neutralSecondaryInk(currentTheme, 0.74f))
                        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    })
                }
            }
        }

        lifecycleScope.launch {
            viewModel.pendingDownloadsCount.collect { count ->
                val prevCount = prevPendingDownloadsCount
                prevPendingDownloadsCount = count
                lastPendingDownloadsCount = count
                if (::txtDownloadQueueStatus.isInitialized) {
                    if (count > 0) {
                        if (prevCount > count) {
                            viewModel.requestDebouncedLocalMusicRefresh(1800L)
                        }
                        val nowMs = SystemClock.elapsedRealtime()
                        val shouldUpdateText = prevCount <= 0 || (nowMs - lastQueueStatusUiMs >= 220L)
                        if (shouldUpdateText) {
                            lastQueueStatusUiMs = nowMs
                            if (txtDownloadQueueStatus.visibility != View.VISIBLE) {
                                txtDownloadQueueStatus.visibility = View.VISIBLE
                            }
                            val statusText = "Descargando $count canciones en segundo plano"
                            if (txtDownloadQueueStatus.text.toString() != statusText) {
                                txtDownloadQueueStatus.text = statusText
                            }
                            if (::txtHomeSearchToggleLabel.isInitialized && !isHomeSearchExpanded) {
                                val toggleText = "Buscar o descargar... ($count en cola)"
                                if (txtHomeSearchToggleLabel.text.toString() != toggleText) {
                                    txtHomeSearchToggleLabel.text = toggleText
                                }
                            }
                        }
                    } else {
                        coverLibraryRefreshJob?.cancel()
                        coverLibraryRefreshJob = null
                        if (txtDownloadQueueStatus.visibility != View.GONE) {
                            txtDownloadQueueStatus.visibility = View.GONE
                        }
                        if (::txtHomeSearchToggleLabel.isInitialized && !isHomeSearchExpanded) {
                            val idleLabel = "Buscar canción o descargar playlist..."
                            if (txtHomeSearchToggleLabel.text.toString() != idleLabel) {
                                txtHomeSearchToggleLabel.text = idleLabel
                            }
                        }
                        if (prevCount > 0) {
                            viewModel.loadLocalMusic()
                        }
                    }
                }
            }
        }
        aplicarMargenBarraNavegacionInferior()
        val fromUpdateNotif = intent?.getBooleanExtra(UpdateChecker.EXTRA_TRIGGER_UPDATE, false) == true
        UpdateChecker.verificarActualizacion(this, forzar = fromUpdateNotif, activeTheme = currentTheme)
        solicitarExencionBateria()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(UpdateChecker.EXTRA_TRIGGER_UPDATE, false)) {
            UpdateChecker.verificarActualizacion(this, forzar = true, activeTheme = currentTheme)
        }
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

    private fun syncBackgroundAnimationViews() {
        val mode = RellyAppearanceConfig.backgroundAnimationMode
        if (::waveBackgroundView.isInitialized) {
            waveBackgroundView.visibility = if (mode == BackgroundAnimationMode.CAVA) View.GONE else View.VISIBLE
            waveBackgroundView.animationsEnabled = (mode == BackgroundAnimationMode.WAVES)
        }
        if (::cavaBackgroundView.isInitialized) {
            cavaBackgroundView.visibility = if (mode == BackgroundAnimationMode.CAVA) View.VISIBLE else View.GONE
        }
    }

    private fun updateLiveThemeColors(t: ThemeColors) {
        waveBackgroundView.theme = t
        if (::cavaBackgroundView.isInitialized) cavaBackgroundView.theme = t
        artistChannelControllerInstance?.applyTheme(t)
        applyDownloadBannerTheme(t, polarityChanged = lastAppliedGlassDark != t.isDark)

        updateExpressivePlayerTheme(t)
        updateBottomNavTheme(t)
        updateHomeSearchTheme(t)
        playlistSearchBar?.applyTheme(t)

        val polarityChanged = lastAppliedGlassDark != t.isDark
        if (polarityChanged) {
            lastAppliedGlassDark = t.isDark
            applySystemBarsPolarity(t.isDark)
        }

        if (::txtQueueHeader.isInitialized) {
            txtQueueHeader.setTextColor(neutralPrimaryInk(t))
            txtQueueHeader.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        if (::txtFypHeader.isInitialized) {
            txtFypHeader.setTextColor(neutralPrimaryInk(t))
            txtFypHeader.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        updateFypAndLyricsTheme(t)
        if (::homeHeaderTitle.isInitialized) {
            homeHeaderTitle.setTextColor(neutralPrimaryInk(t))
            homeHeaderTitle.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        applyThemeToHomeSections(t)
        playlistsController.applyTheme(t)
        settingsController.applyTheme(t)
        updateNowPlayingSheetTheme(t)

        if (::contentFrame.isInitialized) contentFrame.applyMonoTextTree(t.isDark)
    }

    private fun updateUIColors(t: ThemeColors) {
        hasPendingFullUiSync = false
        val polarityChanged = lastAppliedGlassDark != t.isDark
        lastAppliedGlassDark = t.isDark
        if (polarityChanged) applySystemBarsPolarity(t.isDark)
        waveBackgroundView.theme = t
        if (::cavaBackgroundView.isInitialized) cavaBackgroundView.theme = t
        artistChannelControllerInstance?.applyTheme(t)
        updateExpressivePlayerTheme(t)
        updateFypAndLyricsTheme(t)

        if (::homeHeaderTitle.isInitialized) {
            homeHeaderTitle.setTextColor(neutralPrimaryInk(t))
            homeHeaderTitle.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        applyThemeToHomeSections(t)
        updateNowPlayingSheetTheme(t)
        updateHomeSearchTheme(t)
        playlistSearchBar?.applyTheme(t)
        playlistsController.applyTheme(t)
        settingsController.applyTheme(t)

        if (::txtQueueHeader.isInitialized) {
            txtQueueHeader.setTextColor(neutralPrimaryInk(t))
            txtQueueHeader.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        if (::downloadProgressBanner.isInitialized) {
            applyDownloadBannerTheme(t, polarityChanged = true)
        }
        updateBottomNavTheme(t)
        if (::tabScrollView.isInitialized) {
            actualizarNavActivo(tabScrollView.currentPage)
        }
        if (::queueAdapter.isInitialized) queueAdapter.notifyDataSetChanged()

        if (::contentFrame.isInitialized) contentFrame.applyMonoTextTree(t.isDark)
    }

    private fun updateFypAndLyricsTheme(t: ThemeColors) {
        val primaryInk = neutralPrimaryInk(t)
        val secondaryInk = neutralSecondaryInk(t, 0.74f)
        if (::lyricsCardContainer.isInitialized) {
            lyricsCardDrawable?.apply {
                cornerRadius = dp(24).toFloat()
                setColor(m3ElevatedInnerFill(t, active = false))
                setStroke(0, Color.TRANSPARENT)
            }
            for (rowIdx in 0..1) {
                val barRow = lyricsCardContainer.getChildAt(rowIdx) as? LinearLayout ?: continue
                for (i in 0 until barRow.childCount) {
                    val child = barRow.getChildAt(i) as? TextView ?: continue
                    val isSourceLabel = ::txtLyricsSourceBadge.isInitialized && child === txtLyricsSourceBadge
                    child.setTextColor(if (isSourceLabel) secondaryInk else primaryInk)
                    child.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    (child.background as? FrostedGlassDrawable)?.apply {
                        setColor(m3ChipBg(t, active = false))
                        setStroke(0, Color.TRANSPARENT)
                    }
                }
            }
            if (::btnResyncLyrics.isInitialized) {
                btnResyncBg?.apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(
                        ColorUtils.setAlphaComponent(
                            if (t.isDark) Color.rgb(24, 24, 28) else Color.rgb(242, 242, 246),
                            234
                        )
                    )
                    setStroke(0, Color.TRANSPARENT)
                }
                btnResyncLyrics.setTextColor(primaryInk)
                btnResyncLyrics.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            lyricsController.updateHeaderLabels()
            if (currentLyrics.isEmpty() && ::lyricsLinesContainer.isInitialized) {
                (lyricsLinesContainer.getChildAt(0) as? TextView)?.apply {
                    setTextColor(secondaryInk)
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
            }
            refreshLyricsHighlight(forceScroll = false)
        }
        if (::txtFypHeader.isInitialized) {
            txtFypHeader.setTextColor(primaryInk)
            txtFypHeader.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        if (::fypContainer.isInitialized) {
            val count = fypContainer.childCount
            for (i in 0 until count) {
                val row = fypContainer.getChildAt(i) as? LinearLayout ?: continue
                applyM3SegmentedBackground(row, i, count, t, ::dp, isActive = false, outerDp = 22, innerDp = 8, onElevatedSurface = true)
                (row.getChildAt(1) as? TextView)?.apply {
                    setTextColor(primaryInk)
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
            }
        }
    }

    private fun updateHomeSearchTheme(t: ThemeColors) {
        val primaryInk = neutralPrimaryInk(t)
        if (::homeSearchToggleCard.isInitialized) {
            homeSearchCardDrawable?.apply {
                cornerRadius = dp(28).toFloat()
                setColor(m3InputBg(t))
                setStroke(0, Color.TRANSPARENT)
            }
            val leadFill = m3ChipBg(t, active = isHomeSearchExpanded)
            homeSearchLeadingChipDrawable?.apply {
                setColor(leadFill)
                setStroke(0, Color.TRANSPARENT)
            }
            homeSearchLeadingIcon.setColorFilter(if (isHomeSearchExpanded) neutralInvertedInk(t) else primaryInk)

            txtHomeSearchToggleLabel.setTextColor(primaryInk)
            txtHomeSearchToggleLabel.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)

            val arrowFill = m3ChipBg(t, active = false)
            homeSearchArrowChipDrawable?.apply {
                setColor(arrowFill)
                setStroke(0, Color.TRANSPARENT)
            }
            homeSearchArrowIcon.setColorFilter(primaryInk)
        }
        searchController.applyTheme(t)
    }

    private fun updateExpressivePlayerTheme(t: ThemeColors) {
        if (!::txtPlayingFrom.isInitialized) return

        val primaryInk = neutralPrimaryInk(t)
        val secondaryInk = neutralSecondaryInk(t, 0.74f)
        val invertedBg = neutralInvertedBg(t)
        val invertedInk = neutralInvertedInk(t)

        // Píldora tonal neutra superior plana
        val pillFill = expressivePillBg(t)
        playingFromPillDrawable?.apply {
            setColor(pillFill)
            setStroke(0, Color.TRANSPARENT)
        }
        txtPlayingFrom.setTextColor(primaryInk)
        txtPlayingFrom.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)

        // Vinilo + WavySeekBar (reservan color dinámico de la portada) + Tipografía blanca/negra
        imgVinyl.isDarkTheme = t.isDark
        imgVinyl.holeColor = t.bgBase
        imgVinyl.syncWaveColors(t.accent, t.w2c1, triggerPulse = false)

        txtTitle.setTextColor(primaryInk)
        txtTitle.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        txtArtist.setTextColor(secondaryInk)
        txtArtist.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)

        val seekThumb = if (t.isDark) ColorUtils.blendARGB(t.accent, Color.WHITE, 0.22f) else t.accentDark
        wavySeekBar.setColors(t.accentLight, t.accent, seekThumb)
        txtCurrentTime.setTextColor(secondaryInk)
        txtTotalTime.setTextColor(secondaryInk)
        txtCurrentTime.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        txtTotalTime.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)

        // Expressive Button Group: alas planas neutras + Play/Pause en contraste invertido blanco/negro
        val wingBg = expressiveWingBg(t)
        prevWingDrawable?.apply {
            setColor(wingBg)
            setStroke(0, Color.TRANSPARENT)
        }
        nextWingDrawable?.apply {
            setColor(wingBg)
            setStroke(0, Color.TRANSPARENT)
        }
        btnPrev.setColorFilter(primaryInk)
        btnNext.setColorFilter(primaryInk)

        btnPlayPause.applyThemeColors(
            fillColor = invertedBg,
            iconTint = invertedInk,
            strokeWidthPx = 0,
            strokeColor = 0
        )

        // Floating Toolbar plana neutra
        toolbarBgDrawable?.apply {
            setColor(expressiveToolbarBg(t))
            setStroke(0, Color.TRANSPARENT)
        }
        val inactiveIconColor = ColorUtils.setAlphaComponent(primaryInk, 224)

        if (!isShufflePulseActive) {
            shufflePillDrawable?.setColor(Color.TRANSPARENT)
            btnShuffle.setColorFilter(inactiveIconColor)
        }

        updateLoopToolbarButton(t)
        btnFavRadial.themeColors = t
        updateTvToolbarButton(t)
        updateQuickDownloadToolbarButton(t)
        updateQueueInPlayerButton(t)

        // Acciones secundarias debajo de la barra flotante (planas neutras)
        val actionFill = expressiveToolbarBg(t)
        if (::btnAddToPlaylist.isInitialized) {
            addPlaylistPillDrawable?.apply {
                setColor(actionFill)
                setStroke(0, Color.TRANSPARENT)
            }
            btnAddToPlaylist.setTextColor(primaryInk)
            btnAddToPlaylist.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            btnAddToPlaylist.compoundDrawablesRelative.firstOrNull()?.setTint(primaryInk)
        }
        if (::btnPlayerOptions.isInitialized) {
            playerOptionsPillDrawable?.apply {
                setColor(actionFill)
                setStroke(0, Color.TRANSPARENT)
            }
            btnPlayerOptions.setColorFilter(primaryInk)
        }

        if (isShufflePulseActive) {
            btnShuffle.setColorFilter(invertedInk)
        }
    }

    private fun updateLoopToolbarButton(t: ThemeColors) {
        if (!::wrapLoop.isInitialized) return
        val primaryInk = neutralPrimaryInk(t)
        val inactiveIconColor = ColorUtils.setAlphaComponent(primaryInk, 224)
        if (isLooping) {
            val activeBg = neutralInvertedBg(t)
            val onActive = neutralInvertedInk(t)
            loopPillDrawable?.setColor(activeBg)
            btnLoopIcon.setColorFilter(onActive)
            (dotLoop.background as? GradientDrawable)?.setColor(onActive)
        } else {
            loopPillDrawable?.setColor(Color.TRANSPARENT)
            btnLoopIcon.setColorFilter(inactiveIconColor)
            (dotLoop.background as? GradientDrawable)?.setColor(Color.TRANSPARENT)
        }
        dotLoop.invalidate()
        wrapLoop.invalidate()
    }

    private fun updateTvToolbarButton(t: ThemeColors) {
        if (!::btnTvModeToolbar.isInitialized) return
        val primaryInk = neutralPrimaryInk(t)
        val inactiveIconColor = ColorUtils.setAlphaComponent(primaryInk, 224)
        if (isTvMode) {
            tvToolbarPillDrawable?.setColor(neutralInvertedBg(t))
            btnTvModeToolbar.setColorFilter(neutralInvertedInk(t))
        } else {
            tvToolbarPillDrawable?.setColor(Color.TRANSPARENT)
            btnTvModeToolbar.setColorFilter(inactiveIconColor)
        }
        btnTvModeToolbar.invalidate()
    }

    private fun updateBottomNavTheme(t: ThemeColors) {
        if (!::bottomNavGlass.isInitialized) return
        bottomNavDrawable?.apply {
            cornerRadius = dp(31).toFloat()
            setColor(expressiveMiniSurfaceFill(t))
            setStroke(0, Color.TRANSPARENT)
        }
        if (::tabScrollView.isInitialized) {
            actualizarNavActivo(tabScrollView.currentPage)
        }
    }

    private var queuePreloadJob: kotlinx.coroutines.Job? = null

    private fun crearPantallaReproductor() {
        contentColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = CoordinatorLayout.LayoutParams(
                CoordinatorLayout.LayoutParams.MATCH_PARENT,
                CoordinatorLayout.LayoutParams.MATCH_PARENT
            )
        }
        contentFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        tabScrollView = SwipePagingScrollView(this).apply { 
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { setMargins(0, 0, 0, dp(164)) }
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
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(20))
            clipToPadding = false
        }
        homeContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            markSkipMonoTree()
            setPadding(dp(16), 140, dp(16), dp(24))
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

        homeSearchCardDrawable = FrostedGlassDrawable().apply { cornerRadius = dp(28).toFloat() }
        homeSearchLeadingChipDrawable = FrostedGlassDrawable().apply { cornerRadius = dp(17).toFloat() }
        homeSearchArrowChipDrawable = FrostedGlassDrawable().apply { cornerRadius = dp(16).toFloat() }

        homeSearchToggleCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            markSkipMonoTree()
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = homeSearchCardDrawable
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(12)) }
            attachElasticPressFeedback(0.98f)
            setOnClickListener { setHomeSearchExpanded(!isHomeSearchExpanded, focusInput = !isHomeSearchExpanded) }
        }
        homeSearchLeadingIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_m3_search)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = homeSearchLeadingChipDrawable
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
        }
        txtHomeSearchToggleLabel = TextView(this).apply {
            text = "Buscar canción o descargar playlist..."
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        homeSearchArrowIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_m3_expand_more)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(7), dp(7), dp(7), dp(7))
            background = homeSearchArrowChipDrawable
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(8) }
        }
        homeSearchToggleCard.addView(homeSearchLeadingIcon)
        homeSearchToggleCard.addView(txtHomeSearchToggleLabel)
        homeSearchToggleCard.addView(homeSearchArrowIcon)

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
        playingFromPillDrawable = FrostedGlassDrawable().apply {
            cornerRadius = dp(999).toFloat()
        }
        txtPlayingFrom = TextView(this).apply {
            text = "REPRODUCIENDO"
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.09f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(6), dp(16), dp(6))
            background = playingFromPillDrawable
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(8)
            }
        }
        playerStageModule.addView(txtPlayingFrom)

        val availableStageW = (resources.displayMetrics.widthPixels - dp(28) - dp(28)).coerceAtLeast(dp(220))
        val maxStageH = ((resources.displayMetrics.heightPixels - statusBarTopInsetPx) * 0.35f).toInt().coerceAtLeast(dp(210))
        val vinylSize = minOf(dp(282), availableStageW, maxStageH).coerceAtLeast(dp(208))
        val tvHeight = (vinylSize * 0.84f).toInt().coerceIn(dp(196), dp(244))

        mediaStageContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                vinylSize
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(8)
            }
        }

        imgVinyl = VinylDiskView(this).apply {
            spinEnabled = RellyAppearanceConfig.vinylSpinEnabled
            layoutParams = FrameLayout.LayoutParams(vinylSize, vinylSize, Gravity.CENTER)
            setOnClickListener { toggleVinylTvMode() }
        }

        tvContainer = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, tvHeight, Gravity.CENTER)
            visibility = View.GONE
            elevation = 12f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#141414"))
                cornerRadius = dp(22).toFloat()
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
                setColor(Color.argb(242, 32, 32, 38))
                cornerRadius = 40f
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
        txtTitle = TextView(this).apply {
            text = "Selecciona una pista"
            textSize = 24f
            typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Typeface.create(Typeface.DEFAULT, 800, false)
            } else {
                Typeface.DEFAULT_BOLD
            }
            letterSpacing = -0.025f
            gravity = Gravity.START
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            setHorizontallyScrolling(true)
            isFocusable = false
            isSelected = true
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(18))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        txtArtist = TextView(this).apply {
            text = "Lista de Reproduccion"
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.01f
            gravity = Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, dp(14))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        wavySeekBar = WavySeekBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply {
                setMargins(0, dp(2), 0, dp(2))
            }
        }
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
        val timeLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setPadding(dp(2), dp(2), dp(2), dp(10))
        }
        txtCurrentTime = TextView(this).apply {
            text = "00:00"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
        }
        txtTotalTime = TextView(this).apply {
            text = "00:00"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        timeLayout.addView(txtCurrentTime); timeLayout.addView(txtTotalTime)
        playerSeekModule.addView(txtTitle); playerSeekModule.addView(txtArtist); playerSeekModule.addView(wavySeekBar); playerSeekModule.addView(timeLayout)

        val playerControlsModule = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        }

        // 1. Expressive Button Group: cápsulas frosted asimétricas + Play/Pause con shape morphing
        val controlsRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(10))
        }
        val outerWingRadius = dp(28).toFloat()
        val innerWingRadius = dp(12).toFloat()
        prevWingDrawable = FrostedGlassDrawable().apply {
            cornerRadii = createAsymmetricWingRadii(outerWingRadius, innerWingRadius, isLeftWing = true)
        }
        nextWingDrawable = FrostedGlassDrawable().apply {
            cornerRadii = createAsymmetricWingRadii(outerWingRadius, innerWingRadius, isLeftWing = false)
        }

        btnPrev = ImageButton(this).apply {
            contentDescription = "Anterior"
            setImageResource(R.drawable.ic_m3_prev)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(15), dp(13), dp(13), dp(13))
            background = prevWingDrawable
            layoutParams = LinearLayout.LayoutParams(dp(70), dp(54)).apply {
                marginEnd = dp(6)
            }
            attachElasticPressFeedback(pressedScale = 0.91f)
            setOnClickListener { reproducirAnterior() }
        }
        btnPlayPause = ExpressivePlayPauseButton(
            context = this,
            pausedRadiusPx = dp(32).toFloat(),
            playingRadiusPx = dp(18).toFloat(),
            morphDurationMs = 340L
        ).apply {
            contentDescription = "Reproducir o pausar"
            setPadding(dp(18), dp(14), dp(18), dp(14))
            layoutParams = LinearLayout.LayoutParams(dp(88), dp(64)).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
            setOnClickListener { togglePlayPause() }
        }
        btnNext = ImageButton(this).apply {
            contentDescription = "Siguiente"
            setImageResource(R.drawable.ic_m3_next)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(13), dp(13), dp(15), dp(13))
            background = nextWingDrawable
            layoutParams = LinearLayout.LayoutParams(dp(70), dp(54)).apply {
                marginStart = dp(6)
            }
            attachElasticPressFeedback(pressedScale = 0.91f)
            setOnClickListener { reproducirSiguiente() }
        }
        controlsRow1.addView(btnPrev)
        controlsRow1.addView(btnPlayPause)
        controlsRow1.addView(btnNext)

        // 2. Floating Toolbar frosted glass: Shuffle, Repeat (+ dotLoop), Favorito, Modo TV y Cola
        toolbarBgDrawable = FrostedGlassDrawable().apply {
            cornerRadius = dp(26).toFloat()
        }
        floatingToolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = toolbarBgDrawable
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(2), dp(2), dp(2), dp(8))
            }
        }
        val pillCorner = dp(22).toFloat()
        shufflePillDrawable = GradientDrawable().apply { cornerRadius = pillCorner }
        loopPillDrawable = GradientDrawable().apply { cornerRadius = pillCorner }
        tvToolbarPillDrawable = GradientDrawable().apply { cornerRadius = pillCorner }
        downloadToolbarPillDrawable = GradientDrawable().apply { cornerRadius = pillCorner }
        queueToolbarPillDrawable = GradientDrawable().apply { cornerRadius = pillCorner }

        btnShuffle = ImageButton(this).apply {
            contentDescription = "Aleatorio"
            setImageResource(R.drawable.ic_m3_shuffle)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = shufflePillDrawable
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginEnd = dp(3)
            }
            attachElasticPressFeedback(pressedScale = 0.90f)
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
                triggerShufflePillPulse()
            }
        }

        wrapLoop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            contentDescription = "Repetir"
            background = loopPillDrawable
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            attachElasticPressFeedback(pressedScale = 0.90f)
            setOnClickListener { playerControls.toggleLoop() }
        }
        btnLoopIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_m3_repeat)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
        }
        dotLoop = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(5), dp(5)).apply { marginStart = dp(3) }
            background = GradientDrawable().apply {
                cornerRadius = dp(3).toFloat()
                setColor(Color.TRANSPARENT)
            }
        }
        wrapLoop.addView(btnLoopIcon)
        wrapLoop.addView(dotLoop)

        btnFavRadial = RadialLikeButton(this).apply {
            isToolbarPillMode = true
            contentDescription = "Favorito"
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1.08f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            onClickAction = { toggleFavCurrentSong() }
        }

        btnTvModeToolbar = ImageButton(this).apply {
            contentDescription = "Modo TV"
            setImageResource(R.drawable.ic_m3_tv)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = tvToolbarPillDrawable
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            attachElasticPressFeedback(pressedScale = 0.90f)
            setOnClickListener { toggleVinylTvMode() }
        }

        btnDownloadStream = ImageButton(this).apply {
            contentDescription = "Descargar en Recientes"
            setImageResource(R.drawable.ic_m3_download)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = downloadToolbarPillDrawable
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            visibility = View.GONE
            attachElasticPressFeedback(pressedScale = 0.90f)
            setOnClickListener { handleQuickDownloadCurrentStream() }
        }

        btnQueueInPlayer = ImageButton(this).apply {
            contentDescription = "Cola y opciones"
            setImageResource(R.drawable.ic_m3_queue)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = queueToolbarPillDrawable
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginStart = dp(3)
            }
            attachElasticPressFeedback(pressedScale = 0.90f)
            setOnClickListener {
                if (::nowPlayingSheet.isInitialized) {
                    nowPlayingSheet.toggleQueue()
                }
            }
            setOnLongClickListener {
                showPlayerOptionsDialog()
                true
            }
        }

        floatingToolbar.addView(btnShuffle)
        floatingToolbar.addView(wrapLoop)
        floatingToolbar.addView(btnFavRadial)
        floatingToolbar.addView(btnTvModeToolbar)
        floatingToolbar.addView(btnDownloadStream)
        floatingToolbar.addView(btnQueueInPlayer)

        addPlaylistPillDrawable = FrostedGlassDrawable().apply { cornerRadius = dp(22).toFloat() }
        playerOptionsPillDrawable = FrostedGlassDrawable().apply { cornerRadius = dp(22).toFloat() }
        val secondaryActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(2), dp(2), dp(2), dp(4))
            }
        }
        btnAddToPlaylist = Button(this).apply {
            text = "Agregar a Playlist"
            isAllCaps = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = addPlaylistPillDrawable
            val addDrawable = getDrawable(R.drawable.ic_m3_playlist_add)?.mutate()?.apply {
                setBounds(0, 0, dp(18), dp(18))
            }
            setCompoundDrawablesRelative(addDrawable, null, null, null)
            compoundDrawablePadding = dp(8)
            minHeight = dp(42)
            minimumHeight = dp(42)
            setPadding(dp(16), dp(9), dp(16), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                marginEnd = dp(8)
            }
            attachElasticPressFeedback(pressedScale = 0.96f)
            setOnClickListener {
                if (playlistActual.isNotEmpty() && currentIndex >= 0 && currentIndex < playlistActual.size) {
                    showAddToPlaylistDialog(playlistActual[currentIndex])
                } else {
                    android.widget.Toast.makeText(this@MainActivity, "Reproduce una canción primero", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        btnPlayerOptions = ImageButton(this).apply {
            contentDescription = "Opciones del reproductor"
            setImageResource(R.drawable.ic_m3_more)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = playerOptionsPillDrawable
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(42))
            attachElasticPressFeedback(pressedScale = 0.91f)
            setOnClickListener { showPlayerOptionsDialog() }
        }
        secondaryActionsRow.addView(btnAddToPlaylist)
        secondaryActionsRow.addView(btnPlayerOptions)

        playerControlsModule.addView(controlsRow1)
        playerControlsModule.addView(floatingToolbar)
        playerControlsModule.addView(secondaryActionsRow)

        val playerLyricsModule = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        }
        lyricsCardDrawable = FrostedGlassDrawable().apply { cornerRadius = dp(24).toFloat() }
        lyricsCardContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            markSkipMonoTree()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = lyricsCardDrawable
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        }

        val lyricsHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        txtLyricsHeader = TextView(this).apply {
            text = "LETRA"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun makeLyricsPillBg(radiusDp: Float = 12f) = FrostedGlassDrawable().apply {
            cornerRadius = dp(radiusDp.toInt()).toFloat()
        }
        btnChangeLyrics = Button(this).apply {
            text = "Cambiar"
            isAllCaps = false
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            background = makeLyricsPillBg()
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            }
            attachElasticPressFeedback(0.93f)
            setOnClickListener { lyricsController.openManualLyricsSelectorDialog() }
        }
        btnReloadLyrics = Button(this).apply {
            text = "↻"
            textSize = 12f
            background = makeLyricsPillBg()
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            }
            attachElasticPressFeedback(0.92f)
            setOnClickListener {
                val path = playlistActual.getOrNull(currentIndex) ?: return@setOnClickListener
                loadLyricsForTrack(path, txtTitle.text.toString(), forceRefresh = true)
            }
        }
        btnToggleLyricsExpand = Button(this).apply {
            text = "Expandir"
            isAllCaps = false
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            background = makeLyricsPillBg()
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            }
            attachElasticPressFeedback(0.93f)
            setOnClickListener {
                isLyricsExpanded = !isLyricsExpanded
                text = if (isLyricsExpanded) "Compacto" else "Expandir"
                lyricsFrameContainer.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    if (isLyricsExpanded) dp(336) else dp(192)
                )
                refreshLyricsHighlight(forceScroll = true)
            }
        }
        lyricsHeaderRow.addView(txtLyricsHeader)
        lyricsHeaderRow.addView(btnChangeLyrics)
        lyricsHeaderRow.addView(btnReloadLyrics)
        lyricsHeaderRow.addView(btnToggleLyricsExpand)

        val lyricsControlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        btnOffsetMinus = Button(this).apply {
            text = "-0.5s"
            isAllCaps = false
            textSize = 10f
            background = makeLyricsPillBg()
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(dp(7), dp(3), dp(7), dp(3))
            attachElasticPressFeedback(0.92f)
            setOnClickListener { adjustLyricOffset(-500L) }
        }
        btnOffsetReset = Button(this).apply {
            text = "0.0s"
            isAllCaps = false
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            background = makeLyricsPillBg()
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(dp(7), dp(3), dp(7), dp(3))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            }
            attachElasticPressFeedback(0.92f)
            setOnClickListener { lyricsController.resetLyricOffset() }
        }
        btnOffsetPlus = Button(this).apply {
            text = "+0.5s"
            isAllCaps = false
            textSize = 10f
            background = makeLyricsPillBg()
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(dp(7), dp(3), dp(7), dp(3))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            }
            attachElasticPressFeedback(0.92f)
            setOnClickListener { adjustLyricOffset(500L) }
        }
        txtLyricsSourceBadge = TextView(this).apply {
            text = ""
            textSize = 10f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6), 0, dp(6), 0)
        }
        btnLyricsCopy = Button(this).apply {
            text = "Copiar"
            isAllCaps = false
            textSize = 10f
            background = makeLyricsPillBg()
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(dp(8), dp(3), dp(8), dp(3))
            attachElasticPressFeedback(0.92f)
            setOnClickListener { lyricsController.copyFullLyricsToClipboard() }
        }
        lyricsControlsRow.addView(btnOffsetMinus)
        lyricsControlsRow.addView(btnOffsetReset)
        lyricsControlsRow.addView(btnOffsetPlus)
        lyricsControlsRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 0, 1f) })
        lyricsControlsRow.addView(txtLyricsSourceBadge)
        lyricsControlsRow.addView(btnLyricsCopy)

        lyricsLinesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(6), dp(4), dp(36))
        }
        lyricsScrollView = object : ScrollView(this) {
            override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
                parent?.requestDisallowInterceptTouchEvent(true)
                lyricsController.noteManualDragTouch(ev.actionMasked)
                return super.onInterceptTouchEvent(ev)
            }

            override fun onTouchEvent(ev: android.view.MotionEvent): Boolean {
                parent?.requestDisallowInterceptTouchEvent(true)
                lyricsController.noteManualDragTouch(ev.actionMasked)
                return super.onTouchEvent(ev)
            }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            lyricsController.attachScrollInteraction(this)
            addView(lyricsLinesContainer)
        }
        btnResyncBg = FrostedGlassDrawable().apply { cornerRadius = dp(18).toFloat() }
        btnResyncLyrics = TextView(this).apply {
            text = "Volver a sincronizar"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            background = btnResyncBg
            setPadding(dp(14), dp(7), dp(14), dp(7))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(6) }
            attachElasticPressFeedback(0.93f)
            setOnClickListener { lyricsController.resumeAutoSync() }
        }
        lyricsFrameContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(192))
            addView(lyricsScrollView)
            addView(btnResyncLyrics)
        }

        lyricsCardContainer.addView(lyricsHeaderRow)
        lyricsCardContainer.addView(lyricsControlsRow)
        lyricsCardContainer.addView(lyricsFrameContainer)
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
        sectionPlaylist = LinearLayout(this).apply {
            layoutParams = lpPage
            orientation = LinearLayout.VERTICAL
            markSkipMonoTree()
            setPadding(dp(16), dp(56), dp(16), dp(12))
        }
        val plSearchBar = M3ExpressiveSearchBar(
            context = this,
            dp = ::dp,
            hintText = "Buscar canción local..."
        )
        playlistSearchBar = plSearchBar
        searchInput = plSearchBar.input.apply {
            addTextChangedListener(searchController.localSearchWatcher())
        }
        sectionPlaylist.addView(plSearchBar.root, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })

        playlistFoldersContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) }
        scrollFoldersView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(20))
            clipToPadding = false
            setPadding(0, 0, 0, dp(24))
            addView(playlistFoldersContainer)
        }
        playlistSongsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val topBarFolder = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(12)) }
        txtFolderTitle = TextView(this).apply {
            text = "Carpeta"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = -0.015f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnBackFolder = Button(this).apply {
            text = "Atrás"
            isAllCaps = false
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            val backIcon = getDrawable(R.drawable.ic_m3_back)?.mutate()?.apply {
                setBounds(0, 0, dp(16), dp(16))
            }
            setCompoundDrawablesRelative(backIcon, null, null, null)
            compoundDrawablePadding = dp(5)
            setPadding(dp(12), dp(8), dp(14), dp(8))
            attachElasticPressFeedback(0.92f)
            setOnClickListener {
                searchInput.text.clear()
                playlistSongsContainer.visibility = View.GONE
                scrollFoldersView.visibility = View.VISIBLE
                btnPlaylistFavorite.visibility = View.GONE
                btnSelectMode.visibility = View.GONE
                btnDeleteSelected.visibility = View.GONE
                if (::selectionActionsScroll.isInitialized) selectionActionsScroll.visibility = View.GONE
            }
        }
        btnPlaylistFavorite = RadialLikeButton(this).apply {
            isToolbarPillMode = true
            lockLikedOnTap = true
            contentDescription = "Playlist de favoritos predeterminada"
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(36)).apply {
                setMargins(0, 0, dp(6), 0)
            }
        }
        btnSelectMode = Button(this).apply {
            text = "Seleccionar"
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(dp(12), dp(8), dp(12), dp(8))
            attachElasticPressFeedback(0.92f)
            visibility = View.GONE
        }
        btnDeleteSelected = ImageButton(this).apply {
            contentDescription = "Eliminar seleccionadas"
            setImageResource(R.drawable.ic_m3_delete)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
            attachElasticPressFeedback(0.90f)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(36)).apply { setMargins(0, 0, dp(6), 0) }
        }
        btnSelectAll = Button(this).apply {
            text = "Sel. todo"
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = 0; minimumHeight = 0
            setPadding(dp(14), dp(8), dp(14), dp(8))
            attachElasticPressFeedback(0.92f)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, dp(8), 0) }
        }
        btnAddSelectedToPlaylist = Button(this).apply {
            text = "+ Playlist"
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = 0; minimumHeight = 0
            setPadding(dp(14), dp(8), dp(14), dp(8))
            visibility = View.GONE
            attachElasticPressFeedback(0.92f)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, dp(8), 0) }
        }
        btnRenameSelected = Button(this).apply {
            text = "Renombrar"
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = 0; minimumHeight = 0
            setPadding(dp(14), dp(8), dp(14), dp(8))
            visibility = View.GONE
            attachElasticPressFeedback(0.92f)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, dp(8), 0) }
        }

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
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(10)) }
            addView(selectionActionsBar)
        }

        btnCrearPlaylist = Button(this).apply {
            text = "Crear Carpeta"
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            val addFolderIcon = getDrawable(R.drawable.ic_m3_playlist_add)?.mutate()?.apply {
                setBounds(0, 0, dp(18), dp(18))
            }
            setCompoundDrawablesRelative(addFolderIcon, null, null, null)
            compoundDrawablePadding = dp(8)
            minHeight = dp(46); minimumHeight = dp(46)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            attachElasticPressFeedback(0.96f)
            setOnClickListener { mostrarDialogoCrear() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(14)) }
        }
        txtFoldersHeader = TextView(this).apply {
            text = "CARPETAS EXISTENTES"
            textSize = 11.5f
            letterSpacing = 0.11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(2), dp(4), dp(10))
        }
        topBarFolder.addView(btnBackFolder); topBarFolder.addView(txtFolderTitle); topBarFolder.addView(btnPlaylistFavorite); topBarFolder.addView(btnSelectMode)
        songsListVerticalContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        playlistSongsContainer.addView(topBarFolder)
        playlistSongsContainer.addView(selectionActionsScroll)
        playlistSongsContainer.addView(ScrollView(this).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(20))
            clipToPadding = false
            setPadding(0, 0, 0, dp(24))
            addView(songsListVerticalContainer)
        })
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
        sectionSearch = searchViews.root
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
        settingsContent = sViews.contentContainer
        txtSettingsHeader = sViews.txtSettingsHeader
        btnCambiarTema = sViews.btnCambiarTema
        switchCrossfade = sViews.switchCrossfade
        btnOpcionesDescarga = sViews.btnOpcionesDescarga
        btnSleepTimer = sViews.btnSleepTimer
        
        pagesContainer.addView(sectionHome); pagesContainer.addView(sectionPlaylist); pagesContainer.addView(sectionSettings)
        tabScrollView.addView(pagesContainer); contentFrame.addView(tabScrollView)

        // --- MENÚ INFERIOR (CÁPSULA FROSTED GLASS M3 EXPRESSIVE) ---
        bottomNavDrawable = FrostedGlassDrawable().apply { cornerRadius = dp(31).toFloat() }
        bottomNavGlass = LinearLayout(this).apply {
            tag = "SKIP_MONO_TREE"
            orientation = LinearLayout.HORIZONTAL
            elevation = 20f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.TRANSPARENT
                outlineSpotShadowColor = Color.TRANSPARENT
            }
            gravity = Gravity.CENTER
            background = bottomNavDrawable
            setPadding(dp(6), dp(5), dp(6), dp(5))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(62)).apply {
                gravity = Gravity.BOTTOM
                setMargins(dp(14), 0, dp(14), dp(22))
            }
        }
        val navPillCorner = dp(26).toFloat()
        navPillDrawables = List(3) { GradientDrawable().apply { cornerRadius = navPillCorner } }
        btnHomeNav = Button(this).apply {
            text = "INICIO"
            textSize = 11.5f
            maxLines = 1
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            background = navPillDrawables[0]
            attachElasticPressFeedback(pressedScale = 0.94f)
            setOnClickListener { closeArtistChannelOverlay(); cambiarPestana(0) }
        }
        btnPlaylistsNav = Button(this).apply {
            text = "PLAYLIST"
            textSize = 11.5f
            maxLines = 1
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            background = navPillDrawables[1]
            attachElasticPressFeedback(pressedScale = 0.94f)
            setOnClickListener { closeArtistChannelOverlay(); cambiarPestana(1) }
        }
        btnSettingsNav = Button(this).apply {
            text = "AJUSTES"
            textSize = 11.5f
            maxLines = 1
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            background = navPillDrawables[2]
            attachElasticPressFeedback(pressedScale = 0.94f)
            setOnClickListener { closeArtistChannelOverlay(); cambiarPestana(2) }
        }
        val navBtnLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
            setMargins(dp(2), 0, dp(2), 0)
        }
        bottomNavGlass.addView(btnHomeNav, navBtnLp)
        bottomNavGlass.addView(btnPlaylistsNav, LinearLayout.LayoutParams(navBtnLp))
        bottomNavGlass.addView(btnSettingsNav, LinearLayout.LayoutParams(navBtnLp))
        contentFrame.addView(bottomNavGlass)

        // --- MINI REPRODUCTOR DESLIZABLE A TARJETA FLOTANTE ---
        sectionQueue.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        sectionQueue.setPadding(
            dp(14),
            dp(4),
            dp(14),
            dp(12)
        )
        recyclerViewQueue.setPadding(
            0,
            0,
            0,
            dp(16)
        )

        sheetBackdropScrim = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            elevation = 24f
            alpha = 0f
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        contentFrame.addView(sheetBackdropScrim)

        nowPlayingSheet = NowPlayingSheetLayout(this, ::dp).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            elevation = 26f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.TRANSPARENT
                outlineSpotShadowColor = Color.TRANSPARENT
            }
            isClickable = true
            topInsetPx = statusBarTopInsetPx + dp(8)
            expandedRoot.setPadding(0, dp(8), 0, 0)
            miniCoverView.setBackgroundColor(Color.argb(40, 255, 255, 255))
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
                val behindAlpha = (1f - progress * 2.5f).coerceIn(0f, 1f)
                tabScrollView.alpha = behindAlpha
                if (artistChannelOverlay == null) { tabScrollView.visibility = if (progress > 0.45f) View.INVISIBLE else View.VISIBLE }
                artistChannelOverlay?.let { ov ->
                    ov.alpha = behindAlpha
                    ov.visibility = if (progress > 0.45f) View.INVISIBLE else View.VISIBLE
                }
                if (::sheetBackdropScrim.isInitialized) {
                    sheetBackdropScrim.visibility = if (progress <= 0.01f) View.GONE else View.VISIBLE
                    sheetBackdropScrim.alpha = progress
                }
                if (!isTvFullscreen) {
                    bottomNavGlass.alpha = (1f - progress * 2.4f).coerceIn(0f, 1f)
                    bottomNavGlass.visibility = if (progress > 0.45f) View.GONE else View.VISIBLE
                }
                applyNowPlayingSheetSurface(currentTheme, progress)
                if (progress > 0.5f) lyricsController.updateSyncLoopState()
            }
            onStateChanged = { newState ->
                if (newState == NowPlayingSheetLayout.SheetState.COLLAPSED) {
                    if (::sheetBackdropScrim.isInitialized) {
                        sheetBackdropScrim.alpha = 0f
                        sheetBackdropScrim.visibility = View.GONE
                    }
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
                    lyricsController.updateSyncLoopState()
                } else if (newState == NowPlayingSheetLayout.SheetState.EXPANDED) {
                    if (hasPendingFullUiSync) {
                        updateUIColors(currentTheme)
                    }
                    if (::txtTitle.isInitialized) {
                        txtTitle.isSelected = true
                    }
                    refreshQuickDownloadButtonVisibility()
                    refreshLyricsHighlight(forceScroll = false)
                    lyricsController.updateSyncLoopState()
                }
            }
        }
        contentFrame.addView(nowPlayingSheet)

        downloadBannerDrawable = FrostedGlassDrawable().apply { cornerRadius = dp(24).toFloat() }
        downloadProgressBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            markSkipMonoTree()
            setPadding(dp(16), dp(10), dp(16), dp(6))
            background = downloadBannerDrawable
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(14), statusBarTopInsetPx + dp(6), dp(14), dp(6))
            }
        }
        val dlHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(2)) }
        }
        txtDownloadProgressStatus = TextView(this).apply {
            text = "Preparando..."
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            applyContrastingText(currentTheme.isDark)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        txtDownloadProgressFolder = TextView(this).apply {
            text = ""
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(neutralSecondaryInk(currentTheme, 0.74f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        }
        txtDownloadProgressPercent = TextView(this).apply {
            text = "0%"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
            applyContrastingText(currentTheme.isDark)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) }
        }
        dlHeaderRow.addView(txtDownloadProgressStatus)
        dlHeaderRow.addView(txtDownloadProgressFolder)
        dlHeaderRow.addView(txtDownloadProgressPercent)

        wavyDownloadBar = WavyDownloadProgressView(this).apply {
            setColors(currentTheme.accentLight, currentTheme.accent, currentTheme.accentDark)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(22)
            )
        }
        downloadProgressBanner.addView(dlHeaderRow)
        downloadProgressBanner.addView(wavyDownloadBar)

        contentFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (contentFrame.height > 0 && bottomNavGlass.top > 0) {
                val navReserve = (contentFrame.height - bottomNavGlass.top).coerceAtLeast(dp(84))
                if (nowPlayingSheet.bottomNavHeightPx != navReserve) {
                    nowPlayingSheet.bottomNavHeightPx = navReserve
                    nowPlayingSheet.requestLayout()
                }
            }
        }

        contentColumn.addView(downloadProgressBanner)
        contentColumn.addView(contentFrame)
        mainLayout.addView(contentColumn)
        refreshHomeSections()
    }

    private val tvController by lazy {
        TvOverlayController(
            updateNowPlayingSheetModeButton = { t -> updateTvToolbarButton(t) },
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
        val t = currentTheme
        val navButtons = listOf(btnHomeNav, btnPlaylistsNav, btnSettingsNav)
        val activeBg = neutralInvertedBg(t)
        val activeFg = neutralInvertedInk(t)
        val inactiveFg = neutralSecondaryInk(t, 0.74f)
        navButtons.forEachIndexed { idx, btn ->
            val selected = idx == activePage
            navPillDrawables.getOrNull(idx)?.setColor(if (selected) activeBg else Color.TRANSPARENT)
            btn.setTextColor(if (selected) activeFg else inactiveFg)
            btn.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            btn.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            btn.alpha = 1f
            btn.invalidate()
        }
    }

    private fun triggerShufflePillPulse() {
        if (!::btnShuffle.isInitialized) return
        val pill = shufflePillDrawable ?: return
        shufflePulseAnimator?.cancel()
        isShufflePulseActive = true

        val t = currentTheme
        val activeFill = neutralInvertedBg(t)
        val activeIcon = neutralInvertedInk(t)

        pill.setColor(activeFill)
        btnShuffle.setColorFilter(activeIcon)
        btnShuffle.animate()
            .scaleX(1.08f)
            .scaleY(1.08f)
            .setDuration(130L)
            .withEndAction {
                btnShuffle.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(240L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(2.0f))
                    .start()
            }
            .start()

        shufflePulseAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            startDelay = 160L
            duration = 460L
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val currentT = currentTheme
                pill.setColor(ColorUtils.setAlphaComponent(neutralInvertedBg(currentT), (255 * f).toInt().coerceIn(0, 255)))
                btnShuffle.invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    isShufflePulseActive = false
                    pill.setColor(Color.TRANSPARENT)
                    val endRest = ColorUtils.setAlphaComponent(neutralPrimaryInk(currentTheme), 224)
                    btnShuffle.setColorFilter(endRest)
                }
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    isShufflePulseActive = false
                }
            })
            start()
        }
    }

    private fun showPlayerOptionsDialog() {
        val options = mutableListOf(
            "Agregar canción a Playlist",
            "Editar carátula de pista",
            "Cambiar o buscar letra",
            if (::nowPlayingSheet.isInitialized && nowPlayingSheet.isQueueVisible) "Volver al reproductor" else "Abrir cola de reproducción"
        )
        if (isTvMode && ::tvCrtOverlay.isInitialized) {
            options.add(tvCrtOverlay.mode.label)
        }
        showM3ExpressiveItemsDialog(
            activity = this,
            t = currentTheme,
            dp = ::dp,
            title = "Opciones de reproducción",
            items = options,
            negativeText = "Cerrar"
        ) { which ->
            when (which) {
                0 -> {
                    if (playlistActual.isNotEmpty() && currentIndex in playlistActual.indices) {
                        showAddToPlaylistDialog(playlistActual[currentIndex])
                    } else {
                        Toast.makeText(this, "Reproduce una canción primero", Toast.LENGTH_SHORT).show()
                    }
                }
                1 -> handleEditCurrentTrackCoverClick()
                2 -> lyricsController.openManualLyricsSelectorDialog()
                3 -> if (::nowPlayingSheet.isInitialized) nowPlayingSheet.toggleQueue()
                4 -> if (isTvMode && ::tvCrtOverlay.isInitialized) {
                    val nextMode = tvCrtOverlay.cycleMode()
                    Toast.makeText(this, nextMode.label, Toast.LENGTH_SHORT).show()
                }
            }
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
            homeSearchArrowIcon.animate().rotation(180f).setDuration(200L).start()
            txtHomeSearchToggleLabel.text = "Cerrar búsqueda"
            if (focusInput && ::inputYtSearch.isInitialized) {
                inputYtSearch.requestFocus()
                inputYtSearch.postDelayed({
                    imm?.showSoftInput(inputYtSearch, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }, 80L)
            }
        } else {
            homeSearchCollapsibleContainer.visibility = View.GONE
            homeSearchArrowIcon.animate().rotation(0f).setDuration(200L).start()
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
        updateHomeSearchTheme(currentTheme)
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
        val audioGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (requestCode == reqCodeCavaAudio) {
            val cb = pendingCavaPermissionCallback
            pendingCavaPermissionCallback = null
            cb?.invoke(audioGranted)
            if (audioGranted) {
                musicService?.syncSpectrumVisualizerState()
            }
            return
        }
        if (audioGranted && musicService?.isPlaying() == true) {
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
                txtCurrentTime.text = formatTime(ms)
                val dur = musicService?.getDuration() ?: 0
                if (dur > 0) {
                    wavySeekBar.progress = (ms.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                }
            },
            seekVideo = { ms -> videoMediaPlayer?.let { seekVideoSafely(it, ms, startAfterSeek = false) } },
            theme = { currentTheme },
            isTvMode = { isTvMode },
            isVideoPrepared = { isVideoPrepared },
            isTvLyricsEnabled = { isTvLyricsEnabled },
            audioDurationMs = { musicService?.getDuration() ?: 0 },
            isSheetExpanded = {
                ::nowPlayingSheet.isInitialized &&
                    (nowPlayingSheet.state == NowPlayingSheetLayout.SheetState.EXPANDED || currentSheetSlideProgress > 0.5f)
            },
            isPlaying = { musicService?.isPlaying() == true },
            txtLyricsSourceBadge = { if (::txtLyricsSourceBadge.isInitialized) txtLyricsSourceBadge else null },
            btnOffsetReset = { if (::btnOffsetReset.isInitialized) btnOffsetReset else null },
            btnResyncPill = { if (::btnResyncLyrics.isInitialized) btnResyncLyrics else null }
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
        if (::cavaBackgroundView.isInitialized) {
            AudioSpectrumBus.removeListener(cavaBackgroundView)
        }
        AudioSpectrumBus.removeListener(spectrumListener)
        shufflePulseAnimator?.cancel()
        liveThemeAnimator?.cancel()
        stopAudioVisualizer()
        lyricsController.cancel()
        releaseVideoPlayer()
        try { videoSurface?.release() } catch (_: Exception) {}
        videoSurface = null
        handler.removeCallbacksAndMessages(null)
    }

    private fun applyDownloadBannerTheme(t: ThemeColors, polarityChanged: Boolean) {
        if (!::downloadProgressBanner.isInitialized) return
        downloadBannerDrawable?.apply {
            cornerRadius = dp(24).toFloat()
            setColor(expressiveMiniSurfaceFill(t))
            setStroke(0, Color.TRANSPARENT)
        }
        val primaryInk = neutralPrimaryInk(t)
        val secondaryInk = neutralSecondaryInk(t, 0.74f)
        txtDownloadProgressStatus.setTextColor(primaryInk)
        txtDownloadProgressStatus.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        txtDownloadProgressFolder.setTextColor(secondaryInk)
        txtDownloadProgressFolder.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        txtDownloadProgressPercent.setTextColor(primaryInk)
        txtDownloadProgressPercent.fontFeatureSettings = "tnum"
        txtDownloadProgressPercent.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        val barThumb = if (t.isDark) ColorUtils.blendARGB(t.accent, Color.WHITE, 0.22f) else t.accentDark
        wavyDownloadBar.setColors(t.accentLight, t.accent, barThumb)
    }

    private fun applyTopBannerContentSpacing(bannerVisible: Boolean) {
        if (::downloadProgressBanner.isInitialized) {
            (downloadProgressBanner.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                val expectedTop = statusBarTopInsetPx + dp(6)
                if (lp.topMargin != expectedTop) {
                    lp.topMargin = expectedTop
                    downloadProgressBanner.layoutParams = lp
                }
            }
        }
        val topPadForTab = if (bannerVisible) dp(10) else (statusBarTopInsetPx + dp(18)).coerceAtLeast(dp(56))
        if (::homeContent.isInitialized && homeContent.paddingTop != topPadForTab) {
            homeContent.setPadding(homeContent.paddingLeft, topPadForTab, homeContent.paddingRight, homeContent.paddingBottom)
        }
        if (::sectionPlaylist.isInitialized && sectionPlaylist.paddingTop != topPadForTab) {
            sectionPlaylist.setPadding(sectionPlaylist.paddingLeft, topPadForTab, sectionPlaylist.paddingRight, sectionPlaylist.paddingBottom)
        }
        if (::settingsContent.isInitialized && settingsContent.paddingTop != topPadForTab) {
            settingsContent.setPadding(settingsContent.paddingLeft, topPadForTab, settingsContent.paddingRight, settingsContent.paddingBottom)
        }
        if (::nowPlayingSheet.isInitialized) {
            val sheetTop = if (bannerVisible) dp(6) else (statusBarTopInsetPx + dp(8))
            if (nowPlayingSheet.topInsetPx != sheetTop) {
                nowPlayingSheet.topInsetPx = sheetTop
                nowPlayingSheet.expandedRoot.setPadding(0, dp(8), 0, 0)
                nowPlayingSheet.requestLayout()
            }
        }
        artistChannelOverlay?.setPadding(0, 0, 0, 0)
        artistChannelControllerInstance?.updateTopInset(if (bannerVisible) dp(6) else statusBarTopInsetPx)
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
                    applyTopBannerContentSpacing(isDownloadBannerVisible)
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
                    applyTopBannerContentSpacing(isDownloadBannerVisible)
                }
                v.setPadding(baseLeft, baseTop, baseRight, baseBottom + navBottom)
                insets
            }
            rootView.requestApplyInsets()
        }
    }

    private fun applySystemBarsPolarity(isDark: Boolean) {
        try {
            val ctrl = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            ctrl.isAppearanceLightStatusBars = !isDark
            ctrl.isAppearanceLightNavigationBars = !isDark
        } catch (_: Exception) {}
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
        val primaryInk = neutralPrimaryInk(t)
        val secondaryInk = neutralSecondaryInk(t, 0.74f)
        if (::sheetBackdropScrim.isInitialized) {
            sheetBackdropScrim.setBackgroundColor(
                if (t.isDark) Color.argb(172, 0, 0, 0) else Color.argb(136, 0, 0, 0)
            )
        }
        applyNowPlayingSheetSurface(t, currentSheetSlideProgress)
        nowPlayingSheet.miniTitleView.setTextColor(primaryInk)
        nowPlayingSheet.miniTitleView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        nowPlayingSheet.miniArtistView.setTextColor(secondaryInk)
        nowPlayingSheet.miniArtistView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        nowPlayingSheet.miniCoverView.setBackgroundColor(m3ChipBg(t, active = false))

        // Mini botón Play/Pausa invertido en blanco/negro + Next plano neutro
        nowPlayingSheet.miniPlayPauseBtn.applyThemeColors(
            fillColor = neutralInvertedBg(t),
            iconTint = neutralInvertedInk(t),
            strokeWidthPx = 0,
            strokeColor = 0
        )

        val miniNextBg = expressiveWingBg(t)
        nowPlayingSheet.miniNextDrawable.apply {
            setColor(miniNextBg)
            setStroke(0, Color.TRANSPARENT)
        }
        nowPlayingSheet.miniNextBtn.setColorFilter(primaryInk)
        nowPlayingSheet.miniNextBtn.invalidate()

        nowPlayingSheet.miniProgressBar.progressTintList = ColorStateList.valueOf(primaryInk)
        nowPlayingSheet.miniProgressBar.progressBackgroundTintList = ColorStateList.valueOf(
            ColorUtils.setAlphaComponent(primaryInk, 46)
        )
        nowPlayingSheet.collapseBtn.setTextColor(primaryInk)
        nowPlayingSheet.collapseBtnDrawable.apply {
            setColor(m3ChipBg(t, active = false))
            setStroke(0, Color.TRANSPARENT)
        }
        nowPlayingSheet.setDragHandleColor(ColorUtils.setAlphaComponent(primaryInk, 96))
        updateQueueInPlayerButton(t)
        updateQuickDownloadToolbarButton(t)
    }

    private fun updateQueueInPlayerButton(t: ThemeColors) {
        if (!::btnQueueInPlayer.isInitialized) return
        val active = ::nowPlayingSheet.isInitialized && nowPlayingSheet.isQueueVisible
        val inactiveIconColor = ColorUtils.setAlphaComponent(neutralPrimaryInk(t), 224)
        if (active) {
            queueToolbarPillDrawable?.setColor(neutralInvertedBg(t))
            btnQueueInPlayer.setColorFilter(neutralInvertedInk(t))
        } else {
            queueToolbarPillDrawable?.setColor(Color.TRANSPARENT)
            btnQueueInPlayer.setColorFilter(inactiveIconColor)
        }
        btnQueueInPlayer.invalidate()
    }

    private fun updateQuickDownloadToolbarButton(t: ThemeColors) {
        if (!::btnDownloadStream.isInitialized) return
        downloadToolbarPillDrawable?.apply {
            setColor(Color.TRANSPARENT)
            setStroke(0, Color.TRANSPARENT)
        }
        btnDownloadStream.setColorFilter(neutralPrimaryInk(t))
        val currentKey = extractStreamTrackInfo(playlistActual.getOrNull(currentIndex))
            ?.let { it.first.ifBlank { it.second } }
        val isDownloading = currentKey != null && activeQuickDownloadKeys.contains(currentKey)
        btnDownloadStream.isEnabled = !isDownloading
        btnDownloadStream.alpha = if (isDownloading) 0.42f else 1f
        btnDownloadStream.invalidate()
    }

    private fun extractStreamTrackInfo(songPath: String?): Triple<String, String, String>? {
        if (songPath.isNullOrBlank()) return null
        if (!songPath.startsWith("LIVE_STREAM|") && !songPath.startsWith("PENDING_YT|")) return null
        val parts = songPath.split("|")
        val rawTitle = parts.getOrNull(2).orEmpty().replace("_", " ").trim()
        val rawUrl = parts.getOrNull(4).orEmpty().trim()
        val vid = when {
            songPath.startsWith("PENDING_YT|") -> parts.getOrNull(1).orEmpty().trim()
                .ifBlank { FastAudioStreamCache.extractVideoId(rawUrl) }
            else -> FastAudioStreamCache.extractVideoId(rawUrl)
        }
        val ytUrl = rawUrl.ifBlank {
            if (vid.isNotBlank()) "https://www.youtube.com/watch?v=$vid" else ""
        }
        if (vid.isBlank() && ytUrl.isBlank()) return null
        return Triple(vid, ytUrl, rawTitle)
    }

    private fun refreshQuickDownloadButtonVisibility() {
        if (!::btnDownloadStream.isInitialized) return
        quickDownloadCheckJob?.cancel()

        val songPath = playlistActual.getOrNull(currentIndex)
        val streamInfo = extractStreamTrackInfo(songPath)
        if (streamInfo == null) {
            btnDownloadStream.visibility = View.GONE
            return
        }

        val (vid, ytUrl, rawTitle) = streamInfo
        val trackKey = vid.ifBlank { ytUrl }
        if (activeQuickDownloadKeys.contains(trackKey)) {
            btnDownloadStream.visibility = View.VISIBLE
            updateQuickDownloadToolbarButton(currentTheme)
            return
        }
        updateQuickDownloadToolbarButton(currentTheme)

        quickDownloadCheckJob = lifecycleScope.launch(Dispatchers.IO) {
            val alreadyOffline = MusicRepository.isVideoDownloadedOffline(
                context = this@MainActivity,
                videoId = vid,
                title = rawTitle
            )
            withContext(Dispatchers.Main) {
                if (playlistActual.getOrNull(currentIndex) != songPath) return@withContext
                if (alreadyOffline) {
                    btnDownloadStream.visibility = View.GONE
                } else {
                    btnDownloadStream.visibility = View.VISIBLE
                    updateQuickDownloadToolbarButton(currentTheme)
                }
            }
        }
    }

    private fun handleQuickDownloadCurrentStream() {
        val songPath = playlistActual.getOrNull(currentIndex) ?: return
        val streamInfo = extractStreamTrackInfo(songPath) ?: run {
            refreshQuickDownloadButtonVisibility()
            return
        }
        val (vid, ytUrl, rawTitle) = streamInfo
        if (ytUrl.isBlank()) return
        val trackKey = vid.ifBlank { ytUrl }
        if (!activeQuickDownloadKeys.add(trackKey)) return

        updateQuickDownloadToolbarButton(currentTheme)
        val recentFolder = MusicRepository.getRecentDownloadsFolder(this, createIfMissing = true)
        viewModel.downloadSingleTrack(
            url = ytUrl,
            playlistName = MusicRepository.RECENT_PLAYLIST_NAME,
            titleHint = rawTitle.ifBlank { null }
        ) { success ->
            activeQuickDownloadKeys.remove(trackKey)
            if (success) {
                autoDownloadMatchingVideo(ytUrl, recentFolder)
                viewModel.loadLocalMusic()
                Toast.makeText(this@MainActivity, "Descargada en Recientes", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@MainActivity, "Error al descargar canción", Toast.LENGTH_SHORT).show()
            }
            refreshQuickDownloadButtonVisibility()
        }
    }


    private fun applyNowPlayingSheetSurface(t: ThemeColors, progress: Float) {
        if (!::nowPlayingSheet.isInitialized) return
        val p = progress.coerceIn(0f, 1f)
        val miniFill = expressiveMiniSurfaceFill(t)
        val (expandedTop, expandedBottom) = expressiveExpandedPlayerSurfaceColors(t)
        val blendFraction = (p / 0.35f).coerceIn(0f, 1f)
        val fillTop = ColorUtils.blendARGB(miniFill, expandedTop, blendFraction)
        val fillBottom = ColorUtils.blendARGB(miniFill, expandedBottom, blendFraction)
        nowPlayingSheet.updateSurfaceAppearance(fillTop, fillBottom, Color.TRANSPARENT, p)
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
                if (::tabScrollView.isInitialized && currentSheetSlideProgress <= 0.45f) {
                    tabScrollView.visibility = View.VISIBLE
                    tabScrollView.alpha = 1f
                }
            },
            getCurrentPlayingPath = { playlistActual.getOrNull(currentIndex) },
            onDownloadTrack = { ytUrl, trackTitle ->
                Toast.makeText(this, "Iniciando descarga...", Toast.LENGTH_SHORT).show()
                val destFolder = MusicRepository.getRecentDownloadsFolder(this, createIfMissing = true)
                viewModel.loadLocalMusic()
                viewModel.downloadSingleTrack(ytUrl, MusicRepository.RECENT_PLAYLIST_NAME, trackTitle.ifBlank { null }) { success ->
                    if (success) {
                        autoDownloadMatchingVideo(ytUrl, destFolder)
                        Toast.makeText(this, "¡Descarga completa!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Error en descarga", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onAddTrackToQueue = { entry ->
                val eId = entry["id"].orEmpty()
                val eTitle = entry["title"].orEmpty().replace("|", "-").trim()
                val eThumb = entry["thumbnail"].orEmpty().ifBlank {
                    if (eId.length == 11) "https://i.ytimg.com/vi/$eId/hqdefault.jpg" else ""
                }
                if (eId.isNotBlank() && eTitle.isNotBlank()) {
                    if (playlistActual.isEmpty()) {
                        reproducirDesdeYoutube(eId, eTitle, eThumb, "Cola YouTube", false)
                    } else {
                        val pending = "PENDING_YT|$eId|$eTitle|$eThumb|https://www.youtube.com/watch?v=$eId"
                        if (!playlistActual.contains(pending)) {
                            playlistActual.add(pending)
                        }
                        musicService?.playlist?.let { q ->
                            if (!q.contains(pending)) q.add(pending)
                        }
                        if (::queueAdapter.isInitialized) {
                            queueAdapter.updateList(playlistActual)
                        } else {
                            precargarCaratulasCola(playlistActual)
                        }
                        Toast.makeText(this, "Agregado a la cola", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
        artistChannelControllerInstance = ctrl
        return ctrl
    }

    private fun openArtistChannelOverlay(
        artist: UsageStatsManager.ArtistStat,
        channelUrlHint: String = "",
        avatarHint: String = ""
    ) {
        val ctrl = getOrCreateArtistChannelController()
        activeArtistChannelStat = artist
        if (::tabScrollView.isInitialized) {
            tabScrollView.visibility = View.GONE
        }
        ctrl.open(
            hostContainer = contentFrame,
            artist = artist,
            theme = currentTheme,
            topInsetPx = if (isDownloadBannerVisible) dp(6) else statusBarTopInsetPx,
            channelUrlHint = channelUrlHint,
            avatarHint = avatarHint
        )
        artistChannelOverlay = ctrl.overlayView
    }

    private fun closeArtistChannelOverlay() {
        artistChannelControllerInstance?.close(notifyHost = true)
        artistChannelOverlay = null
        activeArtistChannelStat = null
        if (::tabScrollView.isInitialized && currentSheetSlideProgress <= 0.45f) {
            tabScrollView.visibility = View.VISIBLE
            tabScrollView.alpha = 1f
        }
    }


    private val playlistsController: PlaylistsController by lazy {
        PlaylistsController(
            activity = this,
            views = { buildPlaylistsViews() },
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
            markFavButtonLiked = { btnFavRadial.setLikedState(true) },
            onDefaultFavoritesChanged = {
                playlistsController.invalidateLibraryCache()
                syncCurrentTrackFavoriteButton()
            }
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
            theme = { currentTheme },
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
            isCustomThemeActive = { isCustomThemeMode },
            setCustomThemeActive = { active -> isCustomThemeMode = active },
            onContainerOpacityChanged = { _ -> refreshContainerOpacityLive() },
            onBackgroundAnimationModeChanged = { mode ->
                syncBackgroundAnimationViews()
                artistChannelControllerInstance?.syncBackgroundAnimationMode()
                if (mode == BackgroundAnimationMode.CAVA) {
                    tvController.stopAudioVisualizer()
                    musicService?.syncSpectrumVisualizerState()
                } else {
                    musicService?.syncSpectrumVisualizerState()
                    if (mode == BackgroundAnimationMode.WAVES && musicService?.isPlaying() == true) {
                        startAudioVisualizer()
                    }
                }
            },
            onRequestCavaPermission = { onResult ->
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    onResult(true)
                } else {
                    pendingCavaPermissionCallback = onResult
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), reqCodeCavaAudio)
                }
            },
            onVinylSpinChanged = { enabled ->
                if (::imgVinyl.isInitialized) {
                    imgVinyl.spinEnabled = enabled
                }
            },
            getAudioSessionId = { musicService?.getActiveAudioSessionId() ?: 0 },
            onEqualizerSettingsChanged = { musicService?.applyEqualizerSettingsFromPrefs() },
            mostrarDialogoOpcionesDescarga = { mostrarDialogoOpcionesDescarga() }
        )
    }

    private fun refreshContainerOpacityLive() {
        val t = currentTheme
        settingsController.applyContainerOpacityLive(t)
        updateHomeSearchTheme(t)
        playlistSearchBar?.applyTheme(t)
        applyThemeToHomeSections(t)
        playlistsController.applyTheme(t)
        updateBottomNavTheme(t)
        updateNowPlayingSheetTheme(t)
        if (::downloadProgressBanner.isInitialized) {
            applyDownloadBannerTheme(t, polarityChanged = false)
        }
        artistChannelControllerInstance?.applyTheme(t)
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

    private fun syncCurrentTrackFavoriteButton() {
        if (!::btnFavRadial.isInitialized) return
        val songPath = playlistActual.getOrNull(currentIndex) ?: return
        val isStream = songPath.startsWith("LIVE_STREAM|") || songPath.startsWith("PENDING_YT|")
        if (isStream) {
            val rawTitle = songPath.split("|").getOrNull(2).orEmpty()
            val favName = MusicRepository.getActiveFavoritesPlaylistName(this@MainActivity)
            val estaEnFavs = mapPlaylists[favName]?.any { it.contains(rawTitle, ignoreCase = true) } == true
            btnFavRadial.setLikedState(estaEnFavs)
        } else {
            btnFavRadial.setLikedState(viewModel.isSongLiked(songPath))
        }
    }

    private fun buildPlaylistsViews(): PlaylistsViews = PlaylistsViews(
        foldersContainer = playlistFoldersContainer,
        btnCrearPlaylist = btnCrearPlaylist,
        txtFoldersHeader = txtFoldersHeader,
        txtFolderTitle = txtFolderTitle,
        btnPlaylistFavorite = btnPlaylistFavorite,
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
            onLoopChanged = { updateLoopToolbarButton(currentTheme) },
            currentTitle = { if (::txtTitle.isInitialized) txtTitle.text?.toString().orEmpty() else null },
            getMapPlaylists = { mapPlaylists },
            getFavoritesPlaylistName = { MusicRepository.getActiveFavoritesPlaylistName(this) },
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
            isVisualizerActive = { tvController.audioVisualizer != null || musicService?.isSpectrumVisualizerActive() == true },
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
            getCurrentPlayingPath = { playlistActual.getOrNull(currentIndex) },
            loadCoverListAsync = { p, img -> loadCoverListAsync(p, img) },
            loadExternalImageAsync = { u, img -> loadExternalImageAsync(u, img) },
            playQueue = { label, queue, idx -> playerControls.playQueue(label, queue, idx, true) },
            mostrarDialogoDescargaPlaylist = { mostrarDialogoDescargaPlaylist(it) },
            reproducirDesdeYoutube = { vid, t, th, origen, ir -> reproducirDesdeYoutube(vid, t, th, origen, ir) },
            loadLocalMusic = { viewModel.loadLocalMusic() },
            downloadSingleTrack = { url, folder, cb -> viewModel.downloadSingleTrack(url, folder, cb) },
            autoDownloadMatchingVideo = { url, dest -> autoDownloadMatchingVideo(url, dest) },
            onOpenArtistChannel = { artistName: String, channelUrl: String, avatarUrl: String ->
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
                openArtistChannelOverlay(stat, channelUrlHint = channelUrl, avatarHint = avatarUrl)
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
