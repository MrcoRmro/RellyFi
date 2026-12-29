package com.sdm.music

import android.net.wifi.WifiManager
import androidx.core.app.ServiceCompat

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Visualizer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections

class MusicPlaybackService : Service() {

    private var rellyWakeLock: PowerManager.WakeLock? = null
    private var rellyWifiLock: WifiManager.WifiLock? = null

    private fun initRellyLocks() {
        if (rellyWakeLock == null) {
            val pm = getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
            rellyWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RellyFi::PlaybackWakeLock").apply {
                setReferenceCounted(false)
            }
        }
        if (rellyWifiLock == null) {
            val wm = applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as WifiManager
            val mode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            rellyWifiLock = wm.createWifiLock(mode, "RellyFi::PlaybackWifiLock").apply {
                setReferenceCounted(false)
            }
        }
    }

    private fun setRellyLocksActive(active: Boolean) {
        try {
            initRellyLocks()
            if (active) {
                if (rellyWakeLock?.isHeld == false) rellyWakeLock?.acquire(4 * 60 * 60 * 1000L)
                if (rellyWifiLock?.isHeld == false) rellyWifiLock?.acquire()
            } else {
                if (rellyWakeLock?.isHeld == true) rellyWakeLock?.release()
                if (rellyWifiLock?.isHeld == true) rellyWifiLock?.release()
            }
        } catch (_: Exception) {}
    }


    companion object {
        const val CHANNEL_ID = "SDM_CHANNEL"
        const val NOTIFICATION_ID = 101
        const val ACTION_PREV = "com.sdm.music.ACTION_PREV"
        const val ACTION_PLAY_PAUSE = "com.sdm.music.ACTION_PLAY_PAUSE"
        const val ACTION_NEXT = "com.sdm.music.ACTION_NEXT"
        const val ACTION_STOP = "com.sdm.music.ACTION_STOP"
    }

    interface PlaybackListener {
        fun onTrackChanged(songPath: String, index: Int, title: String, playlistName: String)
        fun onPlaybackStateChanged(isPlaying: Boolean)
        fun onDurationReady(durationMs: Int)
        fun onAlbumArtLoaded(bitmap: Bitmap?)
        fun onQueueUpdated(newList: MutableList<String>, currentIndex: Int)
        fun onPlayerStopped()
    }

    inner class LocalBinder : Binder() {
        fun getService(): MusicPlaybackService = this@MusicPlaybackService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())

    private var mediaPlayer: MediaPlayer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var attachedEffectsSessionId: Int = -1
    private var spectrumVisualizer: Visualizer? = null
    private var attachedVisualizerSessionId: Int = -1
    private lateinit var mediaSession: MediaSession
    private lateinit var notificationManager: NotificationManager
    private lateinit var audioManager: AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null

    private var listener: PlaybackListener? = null
    private var artJob: Job? = null
    private var streamResolveJob: Job? = null

    var playlist: MutableList<String> = mutableListOf()
        private set
    var playlistName: String = "General"
        private set
    var currentIndex: Int = 0
        private set
    var isLooping: Boolean = false
        set(value) {
            field = value
            try { mediaPlayer?.isLooping = value } catch (_: Exception) {}
        }
    var isCrossfadeEnabled: Boolean = false

    var currentTitle: String = "Selecciona una pista"
        private set
    var currentArtist: String = "Lista de Reproduccion"
        private set
    var currentAlbumArt: Bitmap? = null
        private set
    private var isPrepared: Boolean = false
    private var resumeOnFocusGain: Boolean = false
    private var noisyReceiverRegistered: Boolean = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && isPlaying()) {
                pausePlayback()
            }
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                pausePlayback()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (isPlaying()) {
                    resumeOnFocusGain = true
                    pausePlayback()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                try { mediaPlayer?.setVolume(0.25f, 0.25f) } catch (_: Exception) {}
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                try { mediaPlayer?.setVolume(1f, 1f) } catch (_: Exception) {}
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    resumePlayback()
                }
            }
        }
    }

    private val crossfadeRunnable = object : Runnable {
        override fun run() {
            try {
                val mp = mediaPlayer
                if (mp != null && isPrepared && mp.isPlaying && mp.duration > 0) {
                    if (isCrossfadeEnabled) {
                        val remaining = mp.duration - mp.currentPosition
                        if (remaining in 1..4000) {
                            val vol = (remaining / 4000f).coerceIn(0.05f, 1f)
                            mp.setVolume(vol, vol)
                        } else {
                            mp.setVolume(1f, 1f)
                        }
                    } else {
                        mp.setVolume(1f, 1f)
                    }
                }
            } catch (_: Exception) {}
            handler.postDelayed(this, 500L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        RellyAppearanceConfig.loadFromPrefs(getSharedPreferences("SDM_SESSION", Context.MODE_PRIVATE))
        setRellyLocksActive(true)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Reproductor RellyFi",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }

        mediaSession = MediaSession(this, "RELLYFI_MEDIA_SESSION").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { resumePlayback() }
                override fun onPause() { pausePlayback() }
                override fun onSkipToNext() { playNext() }
                override fun onSkipToPrevious() { playPrevious() }
                override fun onSeekTo(pos: Long) { seekTo(pos.toInt()) }
                override fun onStop() { stopAndClear() }
            })
            isActive = true
        }

        handler.post(crossfadeRunnable)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREV -> playPrevious()
            ACTION_PLAY_PAUSE -> togglePlayPause()
            ACTION_NEXT -> playNext()
            ACTION_STOP -> stopAndClear()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    fun setPlaybackListener(playbackListener: PlaybackListener?) {
        this.listener = playbackListener
        if (playbackListener != null && playlist.isNotEmpty() && currentIndex in playlist.indices) {
            playbackListener.onQueueUpdated(playlist, currentIndex)
            playbackListener.onTrackChanged(playlist[currentIndex], currentIndex, currentTitle, playlistName)
            playbackListener.onAlbumArtLoaded(currentAlbumArt)
            if (isPrepared) {
                playbackListener.onDurationReady(getDuration())
            }
            playbackListener.onPlaybackStateChanged(isPlaying())
        }
    }

    fun isPlaying(): Boolean {
        return try {
            isPrepared && (mediaPlayer?.isPlaying == true)
        } catch (_: Exception) {
            false
        }
    }

    fun getCurrentPosition(): Int {
        return try {
            if (isPrepared) mediaPlayer?.currentPosition ?: 0 else 0
        } catch (_: Exception) {
            0
        }
    }

    fun getDuration(): Int {
        return try {
            if (isPrepared) mediaPlayer?.duration ?: 0 else 0
        } catch (_: Exception) {
            0
        }
    }

    fun getCurrentSongPath(): String? {
        return playlist.getOrNull(currentIndex)
    }

    fun getActiveAudioSessionId(): Int {
        return try {
            mediaPlayer?.audioSessionId ?: 0
        } catch (_: Throwable) {
            0
        }
    }

    fun isSpectrumVisualizerActive(): Boolean = spectrumVisualizer != null

    fun applyEqualizerSettingsFromPrefs() {
        val prefs = getSharedPreferences("SDM_SESSION", Context.MODE_PRIVATE)
        val eqEnabled = RellyEqualizerConfig.isEnabled(prefs)
        val eq = equalizer
        if (eq != null) {
            try {
                val numBands = eq.numberOfBands.toInt().coerceIn(1, 16)
                val range = eq.bandLevelRange
                val minMb = range.getOrNull(0) ?: (-1500).toShort()
                val maxMb = range.getOrNull(1) ?: 1500.toShort()
                val bands = (0 until numBands).map { b ->
                    val hz = (eq.getCenterFreq(b.toShort()) / 1000).coerceAtLeast(20)
                    RellyEqualizerConfig.BandSpec(b, hz, RellyEqualizerConfig.formatFreqLabel(hz))
                }
                val meta = RellyEqualizerConfig.EqualizerMeta(bands, minMb, maxMb)
                val levels = RellyEqualizerConfig.loadBandLevelsMb(prefs, meta)
                eq.enabled = eqEnabled
                if (eqEnabled) {
                    for (b in 0 until minOf(numBands, levels.size)) {
                        try {
                            eq.setBandLevel(b.toShort(), levels[b].coerceIn(minMb, maxMb))
                        } catch (_: Throwable) {}
                    }
                }
            } catch (_: Throwable) {}
        }

        val bb = bassBoost
        if (bb != null) {
            try {
                val strength = RellyEqualizerConfig.getBassBoostStrength(prefs)
                val bbOn = eqEnabled && strength > 0
                bb.enabled = bbOn
                if (bbOn && bb.strengthSupported) {
                    bb.setStrength(strength.toShort())
                }
            } catch (_: Throwable) {}
        }
    }

    private fun attachOrUpdateAudioEffects(sessionId: Int) {
        if (sessionId <= 0) return
        if (attachedEffectsSessionId != sessionId || equalizer == null) {
            releaseAudioEffects()
            equalizer = try {
                Equalizer(0, sessionId)
            } catch (_: Throwable) {
                null
            }
            bassBoost = try {
                BassBoost(0, sessionId)
            } catch (_: Throwable) {
                null
            }
            attachedEffectsSessionId = sessionId
        }
        applyEqualizerSettingsFromPrefs()
    }

    private fun releaseAudioEffects() {
        try {
            equalizer?.enabled = false
            equalizer?.release()
        } catch (_: Throwable) {}
        equalizer = null
        try {
            bassBoost?.enabled = false
            bassBoost?.release()
        } catch (_: Throwable) {}
        bassBoost = null
        attachedEffectsSessionId = -1
    }

    fun syncSpectrumVisualizerState() {
        val playing = isPlaying()
        AudioSpectrumBus.setPlaybackActive(playing)

        val wantsCava = playing &&
            RellyAppearanceConfig.backgroundAnimationMode == BackgroundAnimationMode.CAVA &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        if (!wantsCava) {
            releaseSpectrumVisualizer()
            return
        }

        val sessionId = getActiveAudioSessionId()
        if (spectrumVisualizer != null && attachedVisualizerSessionId == sessionId) {
            try {
                if (spectrumVisualizer?.enabled == false) {
                    spectrumVisualizer?.enabled = true
                }
                return
            } catch (_: Throwable) {
                releaseSpectrumVisualizer()
            }
        }

        releaseSpectrumVisualizer()
        val candidateSessions = if (sessionId > 0) intArrayOf(sessionId, 0) else intArrayOf(0)
        for (sid in candidateSessions) {
            try {
                val range = Visualizer.getCaptureSizeRange()
                val minCap = range.getOrNull(0) ?: 128
                val maxCap = range.getOrNull(1) ?: 1024
                val cap = 512.coerceIn(minCap, maxCap)
                val vis = Visualizer(sid).apply {
                    captureSize = cap
                    setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {}
                        override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                            if (fft != null && isPlaying()) {
                                AudioSpectrumBus.publishFft(fft)
                            }
                        }
                    }, Visualizer.getMaxCaptureRate() / 2, false, true)
                    enabled = true
                }
                spectrumVisualizer = vis
                attachedVisualizerSessionId = sessionId
                return
            } catch (_: Throwable) {
                releaseSpectrumVisualizer()
            }
        }
    }

    private fun releaseSpectrumVisualizer() {
        try {
            spectrumVisualizer?.enabled = false
            spectrumVisualizer?.release()
        } catch (_: Throwable) {}
        spectrumVisualizer = null
        attachedVisualizerSessionId = -1
    }

    fun setQueueAndPlay(newList: List<String>, startIndex: Int, folderName: String) {
        resetLoop()
        playlist = newList.toMutableList()
        playlistName = folderName
        currentIndex = startIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0))
        listener?.onQueueUpdated(playlist, currentIndex)
        playCurrentTrack()
    }

    fun appendToQueue(items: List<String>) {
        if (items.isEmpty()) return
        var added = false
        for (item in items) {
            val itemKey = when {
                item.startsWith("PENDING_YT|") -> item.split("|").getOrNull(1)
                item.startsWith("LIVE_STREAM|") -> item.split("|").getOrNull(4)?.substringAfter("v=")?.substringBefore("&")
                else -> item
            }
            val alreadyExists = playlist.any { existing ->
                val exKey = when {
                    existing.startsWith("PENDING_YT|") -> existing.split("|").getOrNull(1)
                    existing.startsWith("LIVE_STREAM|") -> existing.split("|").getOrNull(4)?.substringAfter("v=")?.substringBefore("&")
                    else -> existing
                }
                !itemKey.isNullOrBlank() && itemKey == exKey
            }
            if (!alreadyExists) {
                playlist.add(item)
                added = true
            }
        }
        if (added) {
            listener?.onQueueUpdated(playlist, currentIndex)
        }
    }

    fun playIndex(index: Int) {
        if (index !in playlist.indices) return
        resetLoop()
        currentIndex = index
        playCurrentTrack()
    }

    fun shuffleQueue() {
        if (playlist.size <= 1) return
        resetLoop()
        if (currentIndex in playlist.indices) {
            val currentTrack = playlist[currentIndex]
            val remaining = playlist.filterIndexed { idx, _ -> idx != currentIndex }.shuffled()
            playlist.clear()
            playlist.add(currentTrack)
            playlist.addAll(remaining)
            currentIndex = 0
        } else {
            playlist.shuffle()
            currentIndex = 0
        }
        listener?.onQueueUpdated(playlist, currentIndex)
    }

    fun moveQueueItem(fromPosition: Int, toPosition: Int) {
        if (fromPosition !in playlist.indices || toPosition !in playlist.indices) return
        if (fromPosition == currentIndex) {
            currentIndex = toPosition
        } else if (fromPosition < currentIndex && toPosition >= currentIndex) {
            currentIndex--
        } else if (fromPosition > currentIndex && toPosition <= currentIndex) {
            currentIndex++
        }
        if (fromPosition < toPosition) {
            for (i in fromPosition until toPosition) Collections.swap(playlist, i, i + 1)
        } else {
            for (i in fromPosition downTo toPosition + 1) Collections.swap(playlist, i, i - 1)
        }
    }

    fun resetLoop() {
        isLooping = false
    }

    fun playCurrentTrack() {
        if (playlist.isEmpty() || currentIndex !in playlist.indices) return
        streamResolveJob?.cancel()
        releaseSpectrumVisualizer()
        releaseAudioEffects()
        AudioSpectrumBus.setPlaybackActive(false)
        try {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.pause()
            }
            mediaPlayer?.release()
            mediaPlayer = null
        } catch (_: Exception) { }
        isPrepared = false
        listener?.onPlaybackStateChanged(false)
        listener?.onDurationReady(0)
        val songPath = playlist[currentIndex]

        if (songPath.startsWith("PENDING_YT|")) {
            val parts = songPath.split("|")
            val vid = parts.getOrNull(1).orEmpty()
            val rawTitle = parts.getOrNull(2)?.replace("_", " ") ?: "Cargando stream..."
            val thumb = parts.getOrNull(3).orEmpty()
            val ytUrl = parts.getOrNull(4).orEmpty().ifBlank { "https://www.youtube.com/watch?v=$vid" }

            currentTitle = rawTitle
            currentArtist = "Cargando stream • $playlistName"
            currentAlbumArt = null
            isPrepared = false

            listener?.onTrackChanged(songPath, currentIndex, currentTitle, playlistName)
            listener?.onAlbumArtLoaded(null)
            loadAlbumArtAsync("LIVE_STREAM||$rawTitle|$thumb|$ytUrl")
            startServiceInForeground()
            updateNotification()

            val targetIndex = currentIndex
            streamResolveJob = serviceScope.launch(Dispatchers.IO) {
                val directUrl = try {
                    getRellyAppContext()?.let { c -> prefetchLyricsForDownloadedTrack(c, ytUrl, rawTitle) }
                    saveRellySourceUrl(ytUrl, rawTitle)
                    FastAudioDownloadEngine.resolveStreamForPlayback(
                        context = this@MusicPlaybackService,
                        ytUrl = ytUrl,
                        tag = "ServicePendingYt",
                        titleHint = rawTitle
                    )?.directUrl
                } catch (_: Exception) {
                    null
                }

                withContext(Dispatchers.Main) {
                    if (currentIndex != targetIndex || playlist.getOrNull(targetIndex) != songPath) return@withContext
                    if (directUrl != null) {
                        val safeTitle = rawTitle.replace("|", "-").trim()
                        val resolvedEntry = "LIVE_STREAM|$directUrl|$safeTitle|$thumb|$ytUrl"
                        playlist[targetIndex] = resolvedEntry
                        listener?.onQueueUpdated(playlist, currentIndex)
                        playCurrentTrack()
                    } else {
                        // Si un tema falla o está restringido, salta automáticamente al siguiente del FYP
                        if (playlist.size > 1) {
                            playNext()
                        } else {
                            listener?.onPlaybackStateChanged(false)
                        }
                    }
                }
            }
            return
        }

        val rawTitle = if (songPath.startsWith("LIVE_STREAM|") || songPath.startsWith("PENDING_YT|")) {
            songPath.split("|").getOrNull(2)?.replace("_", " ") ?: "Stream"
        } else {
            songPath.substringAfterLast("/").substringBeforeLast(".").replace("_", " ")
        }

        currentTitle = rawTitle
        currentArtist = "Playlist: $playlistName"
        currentAlbumArt = null
        isPrepared = false

        listener?.onTrackChanged(songPath, currentIndex, currentTitle, playlistName)
        listener?.onAlbumArtLoaded(null)
        loadAlbumArtAsync(songPath)

        val dataSource = if (songPath.startsWith("LIVE_STREAM|")) {
            songPath.split("|").getOrNull(1) ?: return
        } else {
            songPath
        }

        startServiceInForeground()

        try {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                isLooping = this@MusicPlaybackService.isLooping
                setOnErrorListener { _, _, _ ->
                    isPrepared = false
                    releaseSpectrumVisualizer()
                    AudioSpectrumBus.setPlaybackActive(false)
                    listener?.onPlaybackStateChanged(false)
                    true
                }
                setDataSource(dataSource)
                setOnPreparedListener { mp ->
                    isPrepared = true
                    val sessionId = try { mp.audioSessionId } catch (_: Throwable) { 0 }
                    attachOrUpdateAudioEffects(sessionId)
                    if (requestAudioFocus()) {
                        mp.start()
                        registerNoisyReceiver()
                    }
                    syncSpectrumVisualizerState()
                    listener?.onDurationReady(mp.duration)
                    listener?.onPlaybackStateChanged(mp.isPlaying)
                    updateNotification()
                }
                setOnCompletionListener {
                    playNext()
                }
                prepareAsync()
            }
        } catch (_: Exception) {
            isPrepared = false
            listener?.onPlaybackStateChanged(false)
        }
    }

    fun togglePlayPause() {
        val mp = mediaPlayer
        if (mp != null && isPrepared) {
            if (mp.isPlaying) {
                pausePlayback()
            } else {
                resumePlayback()
            }
        } else if (playlist.isNotEmpty()) {
            playCurrentTrack()
        }
    }

    fun pausePlayback() {
        try {
            mediaPlayer?.let {
                if (it.isPlaying) it.pause()
            }
        } catch (_: Exception) {}
        releaseSpectrumVisualizer()
        AudioSpectrumBus.setPlaybackActive(false)
        unregisterNoisyReceiver()
        listener?.onPlaybackStateChanged(false)
        updateNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_DETACH)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(false)
        }
    }

    fun resumePlayback() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        if (requestAudioFocus()) {
            try {
                attachOrUpdateAudioEffects(getActiveAudioSessionId())
                mp.start()
                registerNoisyReceiver()
                startServiceInForeground()
                syncSpectrumVisualizerState()
                listener?.onPlaybackStateChanged(true)
                updateNotification()
            } catch (_: Exception) {}
        }
    }

    fun playNext() {
        if (playlist.isEmpty()) return
        resetLoop()
        currentIndex = (currentIndex + 1) % playlist.size
        listener?.onQueueUpdated(playlist, currentIndex)
        playCurrentTrack()
    }

    fun playPrevious() {
        if (playlist.isEmpty()) return
        if (getCurrentPosition() > 3000) {
            seekTo(0)
            return
        }
        resetLoop()
        currentIndex = if (currentIndex - 1 < 0) playlist.size - 1 else currentIndex - 1
        listener?.onQueueUpdated(playlist, currentIndex)
        playCurrentTrack()
    }

    fun seekTo(positionMs: Int) {
        try {
            if (isPrepared) {
                mediaPlayer?.seekTo(positionMs)
                updateNotification()
            }
        } catch (_: Exception) {}
    }

    fun handleDeletedSongs(deletedPaths: Set<String>) {
        if (deletedPaths.isEmpty() || playlist.isEmpty()) return
        val currentPath = getCurrentSongPath()
        val wasPlayingDeleted = currentPath != null && deletedPaths.contains(currentPath)

        playlist.removeAll(deletedPaths)
        if (playlist.isEmpty()) {
            stopAndClear()
            return
        }

        if (wasPlayingDeleted) {
            currentIndex = currentIndex.coerceAtMost(playlist.size - 1)
            listener?.onQueueUpdated(playlist, currentIndex)
            playCurrentTrack()
        } else if (currentPath != null) {
            val newIdx = playlist.indexOf(currentPath)
            if (newIdx >= 0) currentIndex = newIdx
            listener?.onQueueUpdated(playlist, currentIndex)
        }
    }

    fun handleDeletedFolder(folderName: String) {
        if (playlistName == folderName) {
            stopAndClear()
        }
    }

    fun updatePlaylistName(oldName: String, newName: String) {
        if (playlistName == oldName) {
            playlistName = newName
            currentArtist = "Playlist: $newName"
            getCurrentSongPath()?.let {
                listener?.onTrackChanged(it, currentIndex, currentTitle, playlistName)
            }
            updateNotification()
        }
    }

    fun stopAndClear() {
        streamResolveJob?.cancel()
        isPrepared = false
        releaseSpectrumVisualizer()
        releaseAudioEffects()
        AudioSpectrumBus.setPlaybackActive(false)
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        try { mediaPlayer?.release() } catch (_: Exception) {}
        mediaPlayer = null
        unregisterNoisyReceiver()
        abandonAudioFocus()

        playlist.clear()
        currentIndex = 0
        playlistName = "General"
        currentTitle = "Selecciona una pista"
        currentArtist = "Lista de Reproduccion"
        currentAlbumArt = null

        listener?.onQueueUpdated(playlist, 0)
        listener?.onPlayerStopped()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        notificationManager.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    private fun startServiceInForeground() {
        val startIntent = Intent(this, MusicPlaybackService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(startIntent)
        } else {
            startService(startIntent)
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        }
    }

    private fun updateNotification() {
        if (playlist.isEmpty()) return
        try {
            val playing = isPlaying()
            val stateBuilder = PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or
                        PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_STOP
                )
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    getCurrentPosition().toLong(),
                    1f
                )
            mediaSession.setPlaybackState(stateBuilder.build())

            val metaBuilder = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, currentTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, currentArtist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, getDuration().toLong())
            currentAlbumArt?.let { metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
            mediaSession.setMetadata(metaBuilder.build())

            notificationManager.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {}
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevPending = PendingIntent.getService(
            this, 1,
            Intent(this, MusicPlaybackService::class.java).setAction(ACTION_PREV),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val playPausePending = PendingIntent.getService(
            this, 2,
            Intent(this, MusicPlaybackService::class.java).setAction(ACTION_PLAY_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nextPending = PendingIntent.getService(
            this, 3,
            Intent(this, MusicPlaybackService::class.java).setAction(ACTION_NEXT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val playing = isPlaying()
        val playPauseIcon = if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseLabel = if (playing) "Pausar" else "Reproducir"

        val prevAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_previous),
            "Anterior",
            prevPending
        ).build()

        val playPauseAction = Notification.Action.Builder(
            Icon.createWithResource(this, playPauseIcon),
            playPauseLabel,
            playPausePending
        ).build()

        val nextAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_next),
            "Siguiente",
            nextPending
        ).build()

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(currentTitle)
            .setContentText(currentArtist)
            .setContentIntent(contentPendingIntent)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setLargeIcon(currentAlbumArt?.let { Icon.createWithBitmap(it) })
            .addAction(prevAction)
            .addAction(playPauseAction)
            .addAction(nextAction)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .setOngoing(true).setOnlyAlertOnce(true).build()
    }

    fun refreshCurrentAlbumArt() {
        val currentPath = getCurrentSongPath() ?: return
        loadAlbumArtAsync(currentPath)
    }

    private fun loadAlbumArtAsync(songPath: String) {
        artJob?.cancel()
        artJob = serviceScope.launch(Dispatchers.IO) {
            var bmp: Bitmap? = null
            try {
                if (songPath.startsWith("LIVE_STREAM|")) {
                    val urlImg = songPath.split("|").getOrNull(3).orEmpty()
                    if (urlImg.isNotEmpty()) {
                        val conn = URL(urlImg).openConnection() as HttpURLConnection
                        conn.connectTimeout = 5000
                        conn.doInput = true
                        conn.connect()
                        if (conn.responseCode == 200) {
                            bmp = BitmapFactory.decodeStream(conn.inputStream)
                        }
                        conn.disconnect()
                    }
                } else {
                    val audioFile = File(songPath)
                    // 1. Priorizar portada sidecar (.jpg/.jpeg/.png/.webp) junto al audio.
                    val sidecar = CoverArtManager.findSidecarCover(audioFile)
                    if (sidecar != null) {
                        bmp = BitmapFactory.decodeFile(sidecar.absolutePath)
                    }
                    // 2. Fallback: carátula incrustada o primer frame para .mp4 antiguos.
                    if (bmp == null && audioFile.exists()) {
                        val mmr = MediaMetadataRetriever()
                        try {
                            mmr.setDataSource(songPath)
                            val pic = mmr.embeddedPicture
                            bmp = if (pic != null) {
                                BitmapFactory.decodeByteArray(pic, 0, pic.size)
                            } else if (audioFile.extension.equals("mp4", ignoreCase = true)) {
                                mmr.getFrameAtTime(2_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            } else {
                                null
                            }
                        } finally {
                            try { mmr.release() } catch (_: Exception) {}
                        }
                    }
                }
            } catch (_: Exception) {}

            withContext(Dispatchers.Main) {
                currentAlbumArt = bmp
                listener?.onAlbumArtLoaded(bmp)
                updateNotification()
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
                .also { audioFocusRequest = it }
            audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusChangeListener)
        }
    }

    private fun registerNoisyReceiver() {
        if (!noisyReceiverRegistered) {
            registerReceiver(becomingNoisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            noisyReceiverRegistered = true
        }
    }

    private fun unregisterNoisyReceiver() {
        if (noisyReceiverRegistered) {
            try { unregisterReceiver(becomingNoisyReceiver) } catch (_: Exception) {}
            noisyReceiverRegistered = false
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!isPlaying()) {
            stopAndClear()
        }
    }

    override fun onDestroy() {
        setRellyLocksActive(false)
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        releaseSpectrumVisualizer()
        releaseAudioEffects()
        AudioSpectrumBus.setPlaybackActive(false)
        unregisterNoisyReceiver()
        abandonAudioFocus()
        try { mediaPlayer?.release() } catch (_: Exception) {}
        mediaPlayer = null
        try {
            mediaSession.isActive = false
            mediaSession.release()
        } catch (_: Exception) {}
    }
}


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
