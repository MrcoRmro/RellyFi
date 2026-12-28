package com.sdm.music

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.Handler
import android.os.SystemClock
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sin

class PlayerControlsController(
    private val activity: Activity,
    private val scope: LifecycleCoroutineScope,
    private val handler: Handler,
    private val musicService: () -> MusicPlaybackService?,
    /** Hace startForegroundService/startService + bindService con el ServiceConnection de MainActivity. */
    private val startAndBindService: () -> Unit,
    private val theme: () -> ThemeColors,
    // Vistas
    private val wavySeekBar: () -> WavySeekBar,
    private val txtCurrentTime: () -> TextView,
    private val txtTotalTime: () -> TextView,
    private val btnPlayPause: () -> ImageButton,
    private val dotLoop: () -> View,
    private val btnFavRadial: () -> RadialLikeButton,
    private val onLoopChanged: ((Boolean) -> Unit)? = null,
    /** Título actual o null si la vista aún no existe. */
    private val currentTitle: () -> String?,
    // Cola / UI
    private val getMapPlaylists: () -> Map<String, List<String>>,
    private val getFavoritesPlaylistName: () -> String = { MusicRepository.FALLBACK_FAVORITES_PLAYLIST },
    private val updateQueueUi: (MutableList<String>) -> Unit,
    private val expandPlayerSheet: () -> Unit,
    private val updateMiniProgress: (Float) -> Unit,
    private val shouldRefreshHomeStats: () -> Boolean,
    private val refreshHomeStatsOnly: () -> Unit,
    // TV / video
    private val isTvMode: () -> Boolean,
    private val isVideoPrepared: () -> Boolean,
    private val isVideoSeeking: () -> Boolean,
    private val getVideoPlayer: () -> MediaPlayer?,
    private val setVideoLooping: (Boolean) -> Unit,
    private val getLastVideoSeekRealtimeMs: () -> Long,
    private val seekVideoSafely: (MediaPlayer, Int, Boolean) -> Unit,
    private val isVisualizerActive: () -> Boolean,
    // Letras / efectos
    private val updateLyricsForPosition: (Int) -> Unit,
    private val onSimulatedBeat: (Float) -> Unit,
    // Estadísticas
    private val usageStatsManager: () -> UsageStatsManager?,
    // ViewModel / descargas
    private val toggleLike: (String) -> Boolean,
    private val downloadSingleTrack: (url: String, folder: String, onResult: (Boolean) -> Unit) -> Unit,
    private val loadLocalMusic: () -> Unit,
    private val autoDownloadMatchingVideo: (String, File) -> Unit
) {
    // Estado de reproducción (MainActivity lo expone con propiedades delegadas)
    var playlistActual: MutableList<String> = mutableListOf()
    var currentIndex: Int = 0
    var nombrePlaylistActual: String = "General"
    var isLooping: Boolean = false
    var pendingPlayRequest: Boolean = false
    var lastRecordedStatTrackKey: String? = null
    var lastListenTickRealtimeMs: Long = 0L

    val trackArtistCache = ConcurrentHashMap<String, String>()
    private var pendingListenMs: Long = 0L
    private var lastStatsRefreshRealtimeMs: Long = 0L
    private var simBeatPhase: Float = 0f

    // ===================== Transporte =====================

    fun reproducirCancionActual() {
        if (playlistActual.isEmpty() || currentIndex !in playlistActual.indices) return
        val srv = musicService()
        if (srv != null) {
            if (srv.playlist !== playlistActual || srv.playlistName != nombrePlaylistActual) {
                srv.setQueueAndPlay(playlistActual, currentIndex, nombrePlaylistActual)
            } else {
                srv.playIndex(currentIndex)
            }
        } else {
            pendingPlayRequest = true
            startAndBindService()
        }
    }

    /** Patrón común: setear cola, reproducir y (opcional) expandir el reproductor. */
    fun playQueue(label: String, queue: MutableList<String>, index: Int, expand: Boolean) {
        resetLoopState()
        lastRecordedStatTrackKey = null
        nombrePlaylistActual = label
        playlistActual = queue
        currentIndex = index
        updateQueueUi(playlistActual)
        reproducirCancionActual()
        if (expand) expandPlayerSheet()
    }

    fun playLocalTrackWithQueue(
        trackFile: File,
        queueFiles: List<File>,
        playlistLabel: String,
        expandPlayer: Boolean
    ) {
        val validPaths = queueFiles.filter { it.exists() }.map { it.absolutePath }
        if (validPaths.isEmpty()) return
        val targetIdx = validPaths.indexOf(trackFile.absolutePath).coerceAtLeast(0)
        playQueue(playlistLabel, validPaths.toMutableList(), targetIdx, expandPlayer)
    }

    fun togglePlayPause() {
        if (playlistActual.isEmpty()) {
            val primeraConCanciones = getMapPlaylists().entries.firstOrNull { it.value.isNotEmpty() }
            if (primeraConCanciones != null) {
                nombrePlaylistActual = primeraConCanciones.key
                playlistActual = primeraConCanciones.value.toMutableList()
                currentIndex = 0
                updateQueueUi(playlistActual)
            } else {
                Toast.makeText(activity, "No hay canciones disponibles para reproducir", Toast.LENGTH_SHORT).show()
                return
            }
        }

        val srv = musicService()
        if (srv != null) {
            if (srv.playlist.isEmpty()) {
                reproducirCancionActual()
            } else {
                srv.togglePlayPause()
            }
        } else {
            reproducirCancionActual()
        }
    }

    fun reproducirSiguiente() {
        if (playlistActual.isEmpty()) return
        resetLoopState()
        lastRecordedStatTrackKey = null
        val srv = musicService()
        if (srv != null) {
            if (srv.playlist.isEmpty()) {
                currentIndex = (currentIndex + 1) % playlistActual.size
                reproducirCancionActual()
            } else {
                srv.playNext()
            }
        } else {
            currentIndex = (currentIndex + 1) % playlistActual.size
            reproducirCancionActual()
        }
    }

    fun reproducirAnterior() {
        if (playlistActual.isEmpty()) return
        lastRecordedStatTrackKey = null
        val srv = musicService()
        if (srv != null) {
            if (srv.playlist.isEmpty()) {
                currentIndex = if (currentIndex - 1 < 0) playlistActual.size - 1 else currentIndex - 1
                reproducirCancionActual()
            } else {
                srv.playPrevious()
            }
        } else {
            currentIndex = if (currentIndex - 1 < 0) playlistActual.size - 1 else currentIndex - 1
            reproducirCancionActual()
        }
    }

    // ===================== Repetición =====================

    fun resetLoopState() {
        isLooping = false
        musicService()?.isLooping = false
        setVideoLooping(false)
        (dotLoop().background as? GradientDrawable)?.setColor(Color.TRANSPARENT)
        dotLoop().invalidate()
        onLoopChanged?.invoke(false)
    }

    fun toggleLoop() {
        isLooping = !isLooping
        musicService()?.isLooping = isLooping
        setVideoLooping(isLooping)
        (dotLoop().background as? GradientDrawable)?.setColor(if (isLooping) neutralInvertedInk(theme()) else Color.TRANSPARENT)
        dotLoop().invalidate()
        onLoopChanged?.invoke(isLooping)
    }

    // ===================== Barra / progreso =====================

    fun resetBarraReproduccionCambioTema() {
        try { wavySeekBar().progress = 0f; wavySeekBar().isWaving = false } catch (_: Exception) { }
        try { txtCurrentTime().text = "00:00" } catch (_: Exception) { }
        try { txtTotalTime().text = "00:00" } catch (_: Exception) { }
        try { btnPlayPause().setImageResource(android.R.drawable.ic_media_play) } catch (_: Exception) { }
    }

    fun actualizarBarraProgreso() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                try {
                    val srv = musicService()
                    if (srv != null && srv.isPlaying()) {
                        val dur = srv.getDuration()
                        val pos = srv.getCurrentPosition()
                        if (dur > 0) {
                            val ratio = pos.toFloat() / dur.toFloat()
                            wavySeekBar().progress = ratio
                            updateMiniProgress(ratio)
                            txtCurrentTime().text = formatTime(pos)
                            if (isTvMode() && isVideoPrepared() && !isVideoSeeking()) {
                                getVideoPlayer()?.let { vp ->
                                    val now = SystemClock.elapsedRealtime()
                                    val durationsMatch = dur <= 0 || vp.duration <= 0 || kotlin.math.abs(vp.duration - dur) <= 8000
                                    if (vp.isPlaying && vp.duration > 0 && durationsMatch &&
                                        (now - getLastVideoSeekRealtimeMs()) > 4000L &&
                                        kotlin.math.abs(vp.currentPosition - pos) > 2200
                                    ) {
                                        seekVideoSafely(vp, pos, false)
                                    }
                                }
                            }
                        }

                        val nowElapsed = SystemClock.elapsedRealtime()
                        if (lastListenTickRealtimeMs > 0L) {
                            val delta = (nowElapsed - lastListenTickRealtimeMs).coerceIn(0L, 1500L)
                            pendingListenMs += delta
                        }
                        lastListenTickRealtimeMs = nowElapsed
                        if (pendingListenMs >= 2000L) {
                            flushPendingListenTime()
                            if (nowElapsed - lastStatsRefreshRealtimeMs >= 10_000L) {
                                lastStatsRefreshRealtimeMs = nowElapsed
                                if (shouldRefreshHomeStats()) {
                                    refreshHomeStatsOnly()
                                }
                            }
                        }
                    } else {
                        flushPendingListenTime()
                        lastListenTickRealtimeMs = 0L
                    }
                } catch (_: Exception) {}
                try {
                    val srv = musicService()
                    if (srv != null && srv.isPlaying()) {
                        updateLyricsForPosition(srv.getCurrentPosition())
                        if (!isVisualizerActive()) {
                            simBeatPhase += 0.35f
                            val sim = (0.14f + 0.14f * sin(simBeatPhase)).coerceIn(0f, 1f)
                            onSimulatedBeat(sim)
                        }
                    }
                } catch (_: Exception) {}
                handler.postDelayed(this, 250)
            }
        }, 250)
    }

    fun formatTime(ms: Int): String {
        val totalSecs = ms / 1000
        val h = totalSecs / 3600
        val m = (totalSecs % 3600) / 60
        val s = totalSecs % 60
        return if (h > 0) {
            String.format("%d:%02d:%02d", h, m, s)
        } else {
            String.format("%02d:%02d", m, s)
        }
    }

    // ===================== Favoritos =====================

    fun toggleFavCurrentSong() {
        if (playlistActual.isEmpty() || currentIndex !in playlistActual.indices) return
        val rutaArchivo = playlistActual[currentIndex]
        val fav = btnFavRadial()

        if (rutaArchivo.startsWith("LIVE_STREAM|")) {
            val parts = rutaArchivo.split("|")
            val ytUrl = parts.getOrNull(4)
            if (ytUrl.isNullOrEmpty()) return

            val isNowLiked = !fav.isLiked
            fav.setLikedState(isNowLiked)

            val favPlaylistName = getFavoritesPlaylistName().ifBlank { MusicRepository.FALLBACK_FAVORITES_PLAYLIST }
            if (isNowLiked) {
                Toast.makeText(activity, "Descargando a '$favPlaylistName' localmente...", Toast.LENGTH_SHORT).show()
                val destFolder = File(activity.getExternalFilesDir(null), "Base-Musica/$favPlaylistName").apply { mkdirs() }
                downloadSingleTrack(ytUrl, favPlaylistName) { success ->
                    if (success) {
                        autoDownloadMatchingVideo(ytUrl, destFolder)
                        loadLocalMusic()
                    }
                }
            } else {
                Toast.makeText(activity, "Para quitar el Like, bórrala desde la carpeta '$favPlaylistName'", Toast.LENGTH_LONG).show()
                fav.setLikedState(true)
            }
            return
        }

        val isNowLiked = toggleLike(rutaArchivo)
        fav.setLikedState(isNowLiked)
    }

    // ===================== Estadísticas de escucha =====================

    fun recordTrackStartedAsync(songPath: String, title: String, playlistName: String) {
        val stats = usageStatsManager() ?: return
        val isStream = songPath.startsWith("LIVE_STREAM|") || songPath.startsWith("PENDING_YT|")
        if (isStream) {
            stats.recordTrackStarted(songPath, title, null, playlistName)
            return
        }
        scope.launch(Dispatchers.IO) {
            val cached = trackArtistCache[songPath]
            val metaArtist = cached ?: try {
                MusicRepository(activity).getSongMetadata(songPath)["artist"]
                    ?.takeIf { !it.equals("Unknown", ignoreCase = true) && it.isNotBlank() }
                    ?.also { trackArtistCache[songPath] = it }
            } catch (_: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                stats.recordTrackStarted(songPath, title, metaArtist, playlistName)
                if (shouldRefreshHomeStats()) {
                    refreshHomeStatsOnly()
                }
            }
        }
    }

    fun flushPendingListenTime() {
        val ms = pendingListenMs
        val stats = usageStatsManager()
        if (ms <= 0L || stats == null) return
        pendingListenMs = 0L
        val currentPath = playlistActual.getOrNull(currentIndex) ?: return
        if (currentPath.startsWith("PENDING_YT|")) return
        val title = currentTitle() ?: currentPath.substringAfterLast("/")
        val cachedArtist = trackArtistCache[currentPath]
        stats.recordPlaybackTick(ms, currentPath, title, cachedArtist, nombrePlaylistActual)
    }
}
