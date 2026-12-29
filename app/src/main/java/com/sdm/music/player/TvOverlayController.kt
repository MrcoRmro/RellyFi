package com.sdm.music

import android.Manifest
import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.lifecycle.LifecycleCoroutineScope
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.hypot

/**
 * Controlador de Modo TV / video / clip / HUD / fullscreen / visualizador.
 * Las vistas se piden con lambdas porque en MainActivity son lateinit.
 */
class TvOverlayController(
    private val activity: Activity,
    private val scope: LifecycleCoroutineScope,
    private val handler: Handler,
    // Vistas
    private val tvContainer: () -> FrameLayout,
    private val tvTextureView: () -> TextureView,
    private val tvStaticView: () -> TvStaticView,
    private val tvFloatingHud: () -> FrameLayout?,
    private val tvFsTransportRow: () -> LinearLayout,
    private val tvOverlayLayout: () -> LinearLayout,
    private val txtTvStatus: () -> TextView,
    private val btnDownloadClip: () -> View,
    private val btnTvFullscreen: () -> TextView,
    private val btnTvFsPlayPause: () -> ImageView,
    private val txtTvSubtitle: () -> TextView?,
    private val imgVinyl: () -> VinylDiskView,
    private val waveBackgroundView: () -> WaveMeshGradientView,
    private val mediaStageContainer: () -> ViewGroup,
    private val mainLayout: () -> ViewGroup,
    private val bottomNavGlass: () -> View,
    private val nowPlayingSheet: () -> View?,
    // Callbacks hacia MainActivity
    private val theme: () -> ThemeColors,
    private val playlist: () -> List<String>,
    private val currentIndex: () -> Int,
    private val currentTitle: () -> String,
    private val isAudioPlaying: () -> Boolean,
    private val audioPositionMs: () -> Int,
    private val audioDurationMs: () -> Int,
    private val isLoopingEnabled: () -> Boolean,
    private val isDynamicThemeEnabled: () -> Boolean,
    private val onRefreshDynamicTheme: (Bitmap) -> Unit,
    private val startLiveVideoTheme: (TextureView) -> Unit,
    private val stopLiveVideoTheme: () -> Unit,
    private val updateTvSubtitleVisibility: () -> Unit,
    private val updateNowPlayingSheetModeButton: (ThemeColors) -> Unit,
    private val isNowPlayingSheetExpanded: () -> Boolean,
    private val getCachedVideoUrl: (String) -> String?,
    private val resolveDirectVideoStreamUrl: suspend (String) -> String?,
    private val isBaseNameDownloading: (String) -> Boolean
) {
    // Estado interno
    var videoMediaPlayer: MediaPlayer? = null
    var videoSurface: Surface? = null
    var isTvMode: Boolean = false
    var isVideoPrepared: Boolean = false
    var isTvFullscreen: Boolean = false
    var isVideoSeeking: Boolean = false
    var lastVideoSeekRealtimeMs: Long = 0L
    var isDownloadingClip: Boolean = false
    var audioVisualizer: Visualizer? = null

    private var tvFullscreenHost: FrameLayout? = null
    private var tvOriginalLp: ViewGroup.LayoutParams? = null
    private var tvOriginalIndex: Int = 1
    private var videoStreamJob: Job? = null

    val tvHudHideRunnable = Runnable {
        tvFloatingHud()?.let { hud ->
            hud.animate().alpha(0f).setDuration(240L).withEndAction {
                hud.visibility = View.GONE
                hud.alpha = 1f
            }.start()
        }
    }

    // ===================== BLOQUE A =====================

    fun toggleVinylTvMode() {
        isTvMode = !isTvMode
        updateNowPlayingSheetModeButton(theme())
        val vinyl = imgVinyl()
        val container = tvContainer()
        if (isTvMode) {
            vinyl.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(180).withEndAction {
                vinyl.visibility = View.GONE
                vinyl.alpha = 1f
                vinyl.scaleX = 1f
                vinyl.scaleY = 1f
            }.start()

            container.alpha = 0f
            container.visibility = View.VISIBLE
            container.animate().alpha(1f).setDuration(220).start()
            showTvHudTemporarily()
            updateTvSubtitleVisibility()
            loadVideoForCurrentTrack()
        } else {
            releaseVideoPlayer()
            container.animate().alpha(0f).setDuration(180).withEndAction {
                container.visibility = View.GONE
                container.alpha = 1f
            }.start()

            vinyl.alpha = 0f
            vinyl.visibility = View.VISIBLE
            vinyl.animate().alpha(1f).setDuration(220).start()

            if (isDynamicThemeEnabled()) {
                vinyl.bitmap?.let { onRefreshDynamicTheme(it) }
            }
        }
    }

    fun findLocalVideoForTrack(songPath: String): File? {
        val videoExts = setOf("mp4", "mkv", "mov", "3gp")
        val videosDir = File(activity.getExternalFilesDir(null), "Base-Videos")

        if (songPath.startsWith("LIVE_STREAM|")) {
            val rawTitle = songPath.split("|").getOrNull(2).orEmpty()
            val safeName = rawTitle.replace(Regex("""[^a-zA-Z0-9áéíóúÁÉÍÓÚñÑ _-]"""), "").trim()
            if (safeName.isNotEmpty() && videosDir.exists()) {
                videosDir.listFiles()?.firstOrNull {
                    it.isFile && it.nameWithoutExtension.equals(safeName, ignoreCase = true) && it.extension.lowercase() in videoExts
                }?.let { return it }
            }
            return null
        }

        val audioFile = File(songPath)
        if (audioFile.isFile && audioFile.length() > 0L && audioFile.extension.lowercase() in videoExts) {
            return audioFile
        }
        val baseName = audioFile.nameWithoutExtension
        val parentDir = audioFile.parentFile

        parentDir?.listFiles()?.firstOrNull {
            it.isFile &&
                it.absolutePath != audioFile.absolutePath &&
                it.nameWithoutExtension.equals(baseName, ignoreCase = true) &&
                (it.extension.lowercase() in videoExts || it.extension.equals("webm", ignoreCase = true))
        }?.let { return it }

        if (videosDir.exists()) {
            videosDir.listFiles()?.firstOrNull {
                it.isFile &&
                    it.nameWithoutExtension.equals(baseName, ignoreCase = true) &&
                    (it.extension.lowercase() in videoExts || it.extension.equals("webm", ignoreCase = true))
            }?.let { return it }
        }

        return null
    }

    fun loadVideoForCurrentTrack() {
        releaseVideoPlayer()
        if (!isTvMode) return

        tvStaticView().showStatic()
        val list = playlist()
        val idx = currentIndex()
        if (list.isEmpty() || idx !in list.indices) {
            tvOverlayLayout().visibility = View.VISIBLE
            txtTvStatus().text = "REPRODUCE UNA PISTA"
            btnDownloadClip().visibility = View.GONE
            return
        }

        val currentPath = list[idx]
        val videoFile = findLocalVideoForTrack(currentPath)
        if (videoFile != null) {
            iniciarReproduccionVideoEnTv(videoFile.absolutePath)
            return
        }

        if (currentPath.startsWith("LIVE_STREAM|")) {
            val ytUrl = currentPath.split("|").getOrNull(4).orEmpty()
            if (ytUrl.isNotEmpty()) {
                val cachedVideoUrl = getCachedVideoUrl(ytUrl)
                if (cachedVideoUrl != null) {
                    iniciarReproduccionVideoEnTv(cachedVideoUrl)
                    return
                }

                tvOverlayLayout().visibility = View.VISIBLE
                txtTvStatus().text = "CARGANDO VIDEOCLIP..."
                btnDownloadClip().visibility = View.GONE

                videoStreamJob?.cancel()
                videoStreamJob = scope.launch {
                    val streamVideoUrl = resolveDirectVideoStreamUrl(ytUrl)
                    if (streamVideoUrl != null) {
                        if (isTvMode && playlist().getOrNull(currentIndex()) == currentPath) {
                            iniciarReproduccionVideoEnTv(streamVideoUrl)
                        }
                    } else if (isTvMode && playlist().getOrNull(currentIndex()) == currentPath) {
                        tvOverlayLayout().visibility = View.VISIBLE
                        txtTvStatus().text = "SIN SEÑAL DE VIDEO"
                        btnDownloadClip().visibility = View.VISIBLE
                    }
                }
                return
            }
        }

        val currentBaseName = if (currentPath.startsWith("LIVE_STREAM|")) "" else File(currentPath).nameWithoutExtension
        val isDownloadingThis = isDownloadingClip || (currentBaseName.isNotEmpty() && isBaseNameDownloading(currentBaseName))

        tvOverlayLayout().visibility = View.VISIBLE
        txtTvStatus().text = if (isDownloadingThis) "DESCARGANDO VIDEOCLIP..." else "SIN SEÑAL DE VIDEO"
        btnDownloadClip().visibility = if (isDownloadingThis) View.GONE else View.VISIBLE
    }

    fun iniciarReproduccionVideoEnTv(videoSource: String) {
        if (!isTvMode) return
        tvOverlayLayout().visibility = View.GONE
        val texture = tvTextureView()
        if (!texture.isAvailable) return

        try {
            if (videoSurface == null && texture.surfaceTexture != null) {
                videoSurface = Surface(texture.surfaceTexture)
            }
            videoMediaPlayer?.release()
            videoMediaPlayer = MediaPlayer().apply {
                setSurface(videoSurface)
                setVolume(0f, 0f)
                isLooping = isLoopingEnabled()
                setDataSource(videoSource)
                setOnVideoSizeChangedListener { _, _, _ ->
                    adjustVideoAspectRatio(texture.width, texture.height)
                }
                setOnPreparedListener { vp ->
                    isVideoPrepared = true
                    adjustVideoAspectRatio(texture.width, texture.height)
                    val audioPos = audioPositionMs()
                    val audioDur = audioDurationMs()
                    val durationsMatch = audioDur <= 0 || vp.duration <= 0 || kotlin.math.abs(vp.duration - audioDur) <= 8000
                    if (audioPos > 500 && vp.duration > 0 && durationsMatch) {
                        seekVideoSafely(vp, audioPos, startAfterSeek = true)
                    } else if (isAudioPlaying()) {
                        vp.start()
                    }
                    tvStaticView().fadeOutStatic(380L)
                    if (isDynamicThemeEnabled()) {
                        startLiveVideoTheme(texture)
                    }
                }
                setOnErrorListener { _, _, _ ->
                    isVideoPrepared = false
                    tvStaticView().showStatic()
                    tvOverlayLayout().visibility = View.VISIBLE
                    txtTvStatus().text = "ERROR AL REPRODUCIR CLIP"
                    btnDownloadClip().visibility = View.VISIBLE
                    true
                }
                prepareAsync()
            }
        } catch (_: Exception) {
            tvStaticView().showStatic()
            tvOverlayLayout().visibility = View.VISIBLE
        }
    }

    fun adjustVideoAspectRatio(viewWidth: Int, viewHeight: Int) {
        val vp = videoMediaPlayer ?: return
        if (viewWidth <= 0 || viewHeight <= 0) return
        val videoWidth = try { vp.videoWidth } catch (_: Exception) { 0 }
        val videoHeight = try { vp.videoHeight } catch (_: Exception) { 0 }
        if (videoWidth <= 0 || videoHeight <= 0) return

        val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()
        val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()

        var scaleX = 1f
        var scaleY = 1f
        if (isTvFullscreen) {
            if (videoRatio > viewRatio) {
                scaleY = viewRatio / videoRatio
            } else {
                scaleX = videoRatio / viewRatio
            }
        } else {
            if (videoRatio > viewRatio) {
                scaleX = videoRatio / viewRatio
            } else {
                scaleY = viewRatio / videoRatio
            }
        }

        val matrix = Matrix().apply {
            setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
        }
        tvTextureView().setTransform(matrix)
    }

    fun triggerClipDownloadFromTv() {
        val list = playlist()
        val idx = currentIndex()
        if (isDownloadingClip || list.isEmpty() || idx !in list.indices) return
        val currentPath = list[idx]
        val title = currentTitle()

        isDownloadingClip = true
        btnDownloadClip().visibility = View.GONE
        txtTvStatus().text = "BUSCANDO Y DESCARGANDO (0%)..."

        scope.launch(Dispatchers.IO) {
            try {
                val videosDir = File(activity.getExternalFilesDir(null), "Base-Videos").apply { mkdirs() }
                val baseName = if (currentPath.startsWith("LIVE_STREAM|")) {
                    title.replace(Regex("""[^a-zA-Z0-9áéíóúÁÉÍÓÚñÑ _-]"""), "").trim().ifEmpty { "clip_stream" }
                } else {
                    File(currentPath).nameWithoutExtension
                }
                val outputFile = File(videosDir, "$baseName.mp4")

                val targetUrl = if (currentPath.startsWith("LIVE_STREAM|")) {
                    currentPath.split("|").getOrNull(4).orEmpty()
                } else {
                    val cleanQuery = title
                        .replace(Regex("""\s*[-–_]\s*(Topic|VEVO|Official|Oficial|Music|Records|Entertainment|Channel|TV|HD|4K|Audio|Video|Lyrics)(\s|$)""", RegexOption.IGNORE_CASE), "")
                        .replace(Regex("""\(.*?\)""", RegexOption.DOT_MATCHES_ALL), "")
                        .replace(Regex("""\[.*?\]""", RegexOption.DOT_MATCHES_ALL), "")
                        .replace("_", " ")
                        .replace(Regex("""\s{2,}"""), " ")
                        .trim()
                    val found = YtDlpRepository(activity).searchYoutube("$cleanQuery official video", 1)
                    val vid = found.firstOrNull()?.get("id").orEmpty()
                    if (vid.isNotEmpty()) "https://www.youtube.com/watch?v=$vid" else ""
                }

                if (targetUrl.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        isDownloadingClip = false
                        txtTvStatus().text = "NO SE ENCONTRÓ VIDEOCLIP"
                        btnDownloadClip().visibility = View.VISIBLE
                    }
                    return@launch
                }

                val req = YoutubeDLRequest(targetUrl).applySensitiveBypass(activity).apply {
                    addOption("--no-playlist")
                    addOption("--no-warnings")
                    addOption("--newline")
                    addOption("-f", "bestvideo[height<=480][ext=mp4]/best[height<=480][ext=mp4]/best[ext=mp4]")
                    addOption("--concurrent-fragments", "4")
                    addOption("-o", outputFile.absolutePath)
                }

                executeYtDlpTrackedDownload(
                    request = req,
                    tag = "TvManualVideoClip",
                    url = targetUrl,
                    folderName = "Base-Videos"
                ) { indeterminate, pct ->
                    handler.post {
                        txtTvStatus().text = if (indeterminate) {
                            "Preparando..."
                        } else {
                            "DESCARGANDO VIDEOCLIP ($pct%)..."
                        }
                    }
                }

                val success = outputFile.exists() && outputFile.length() > 0L
                withContext(Dispatchers.Main) {
                    isDownloadingClip = false
                    if (success) {
                        Toast.makeText(activity, "Videoclip listo", Toast.LENGTH_SHORT).show()
                        if (isTvMode) loadVideoForCurrentTrack()
                    } else {
                        txtTvStatus().text = "NO SE PUDO DESCARGAR"
                        btnDownloadClip().visibility = View.VISIBLE
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    isDownloadingClip = false
                    txtTvStatus().text = "ERROR AL DESCARGAR CLIP"
                    btnDownloadClip().visibility = View.VISIBLE
                }
            }
        }
    }

    fun seekVideoSafely(vp: MediaPlayer, targetMs: Int, startAfterSeek: Boolean = false) {
        try {
            val dur = vp.duration
            if (dur <= 0) {
                if (startAfterSeek && isAudioPlaying() && !vp.isPlaying) vp.start()
                return
            }
            val clampedMs = targetMs.coerceIn(0, (dur - 250).coerceAtLeast(0))
            isVideoSeeking = true
            lastVideoSeekRealtimeMs = SystemClock.elapsedRealtime()
            vp.setOnSeekCompleteListener { mp ->
                isVideoSeeking = false
                lastVideoSeekRealtimeMs = SystemClock.elapsedRealtime()
                if (startAfterSeek && isTvMode && isVideoPrepared && isAudioPlaying()) {
                    try {
                        if (!mp.isPlaying) mp.start()
                    } catch (_: Exception) {}
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vp.seekTo(clampedMs.toLong(), MediaPlayer.SEEK_CLOSEST)
            } else {
                vp.seekTo(clampedMs)
            }
        } catch (_: Exception) {
            isVideoSeeking = false
        }
    }

    fun releaseVideoPlayer() {
        videoStreamJob?.cancel()
        videoStreamJob = null
        stopLiveVideoTheme()
        isVideoPrepared = false
        isVideoSeeking = false
        lastVideoSeekRealtimeMs = 0L
        try {
            videoMediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            videoMediaPlayer?.release()
        } catch (_: Exception) {}
        videoMediaPlayer = null
    }

    // ===================== BLOQUE B =====================

    fun showTvHudTemporarily() {
        val hud = tvFloatingHud() ?: return
        handler.removeCallbacks(tvHudHideRunnable)
        hud.animate().cancel()
        hud.alpha = 1f
        hud.visibility = View.VISIBLE
        handler.postDelayed(tvHudHideRunnable, 3000L)
    }

    fun toggleTvFullscreen() {
        if (isTvFullscreen) exitTvFullscreen() else enterTvFullscreen()
    }

    fun enterTvFullscreen() {
        if (isTvFullscreen || !isTvMode) return
        isTvFullscreen = true
        val container = tvContainer()
        val stage = mediaStageContainer()
        val main = mainLayout()
        tvOriginalIndex = stage.indexOfChild(container).coerceAtLeast(0)
        tvOriginalLp = container.layoutParams
        stage.removeView(container)

        val host = FrameLayout(activity).apply {
            setBackgroundColor(Color.BLACK)
            elevation = 60f
            layoutParams = CoordinatorLayout.LayoutParams(
                CoordinatorLayout.LayoutParams.MATCH_PARENT,
                CoordinatorLayout.LayoutParams.MATCH_PARENT
            )
        }
        tvFullscreenHost = host
        main.addView(host)

        container.background = GradientDrawable().apply { setColor(Color.BLACK) }
        host.addView(container, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        bottomNavGlass().visibility = View.GONE
        nowPlayingSheet()?.visibility = View.GONE
        btnTvFullscreen().text = "SALIR"
        tvFsTransportRow().visibility = View.VISIBLE
        btnTvFsPlayPause().setImageResource(
            if (isAudioPlaying()) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        val subtitle = txtTvSubtitle()
        (subtitle?.layoutParams as? FrameLayout.LayoutParams)?.bottomMargin = 130
        subtitle?.requestLayout()

        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.window.insetsController?.let { ctrl ->
                ctrl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                ctrl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        container.post { adjustVideoAspectRatio(tvTextureView().width, tvTextureView().height) }
    }

    fun exitTvFullscreen() {
        if (!isTvFullscreen) return
        isTvFullscreen = false
        val container = tvContainer()
        val stage = mediaStageContainer()
        val main = mainLayout()
        tvFullscreenHost?.let { host ->
            host.removeView(container)
            main.removeView(host)
        }
        tvFullscreenHost = null

        container.background = GradientDrawable().apply {
            val d = activity.resources.displayMetrics.density
            setColor(Color.parseColor("#141414"))
            cornerRadius = 22f * d
        }
        val restoreLp = tvOriginalLp ?: FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 520, Gravity.CENTER)
        stage.addView(container, tvOriginalIndex.coerceAtMost(stage.childCount), restoreLp)

        val sheet = nowPlayingSheet()
        if (sheet != null) {
            sheet.visibility = View.VISIBLE
            bottomNavGlass().visibility = if (isNowPlayingSheetExpanded()) View.GONE else View.VISIBLE
        } else {
            bottomNavGlass().visibility = View.VISIBLE
        }
        btnTvFullscreen().text = "⛶"
        tvFsTransportRow().visibility = View.GONE
        val subtitle = txtTvSubtitle()
        (subtitle?.layoutParams as? FrameLayout.LayoutParams)?.bottomMargin = 24
        subtitle?.requestLayout()

        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.window.insetsController?.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
        }
        container.post { adjustVideoAspectRatio(tvTextureView().width, tvTextureView().height) }
    }

    fun startAudioVisualizer() {
        if (RellyAppearanceConfig.backgroundAnimationMode == BackgroundAnimationMode.CAVA) return
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (audioVisualizer != null) return
        try {
            val captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(512)
            audioVisualizer = Visualizer(0).apply {
                this.captureSize = captureSize
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {}
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        if (fft == null || fft.size < 32) return
                        var bassSum = 0.0
                        for (i in 1..6) {
                            val r = fft[2 * i].toDouble()
                            val im = fft[2 * i + 1].toDouble()
                            bassSum += hypot(r, im)
                        }
                        var midSum = 0.0
                        for (i in 7..20) {
                            val r = fft[2 * i].toDouble()
                            val im = fft[2 * i + 1].toDouble()
                            midSum += hypot(r, im)
                        }
                        val bassNorm = ((bassSum / 6.0) / 95.0).toFloat().coerceIn(0f, 1f)
                        val midNorm = ((midSum / 14.0) / 70.0).toFloat().coerceIn(0f, 1f)
                        val vinyl = imgVinyl()
                        val wave = waveBackgroundView()
                        if (bassNorm > vinyl.beatPulse) vinyl.beatPulse = bassNorm
                        if (bassNorm > wave.bassEnergy) wave.bassEnergy = bassNorm
                        if (midNorm > wave.midEnergy) wave.midEnergy = midNorm
                    }
                }, Visualizer.getMaxCaptureRate() / 2, false, true)
                enabled = true
            }
        } catch (_: Exception) {
            audioVisualizer = null
        }
    }

    fun stopAudioVisualizer() {
        try {
            audioVisualizer?.enabled = false
            audioVisualizer?.release()
        } catch (_: Exception) {}
        audioVisualizer = null
    }
}
