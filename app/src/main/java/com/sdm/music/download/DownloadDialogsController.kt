package com.sdm.music

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.LifecycleCoroutineScope
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class CachedStream(val audioUrl: String?, val videoUrl: String?, val timestampMs: Long)

class DownloadDialogsController(
    private val activity: Activity,
    private val scope: LifecycleCoroutineScope,
    private val coverArtManager: () -> CoverArtManager,
    private val prefs: () -> SharedPreferences,
    private val theme: () -> ThemeColors,
    // Estado de opciones (viven en MainActivity)
    private val isStreamOnlyEnabled: () -> Boolean,
    private val setStreamOnlyEnabled: (Boolean) -> Unit,
    private val isAutoDownloadVideoEnabled: () -> Boolean,
    private val setAutoDownloadVideoEnabled: (Boolean) -> Unit,
    // Miniaturas de cola
    private val queueThumbMemoryCache: ConcurrentHashMap<String, Bitmap>,
    private val getOrFetchQueueThumbnail: suspend (String) -> Bitmap?,
    // Cola / reproducción
    private val getPlaylistActual: () -> MutableList<String>,
    private val getCurrentIndex: () -> Int,
    private val notifyQueueItemChanged: (Int) -> Unit,
    private val startPlaybackWithQueue: (origen: String, queue: MutableList<String>, index: Int, irAInicio: Boolean) -> Unit,
    private val getFypRecommendations: () -> List<Map<String, String?>>,
    // ViewModel
    private val loadLocalMusic: () -> Unit,
    private val downloadSingleTrack: (url: String, folder: String, onResult: (Boolean) -> Unit) -> Unit,
    private val registerPlaylistForDownload: (url: String, folder: String?, onStatus: (String) -> Unit, onFinished: (Int, String) -> Unit) -> Unit,
    // TV
    private val isTvMode: () -> Boolean,
    private val loadVideoForCurrentTrack: () -> Unit
) {
    val streamCache = ConcurrentHashMap<String, CachedStream>()
    val activeVideoDownloads: MutableSet<String> = ConcurrentHashMap.newKeySet<String>()

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    fun loadExternalImageAsync(urlString: String, imageView: ImageView) {
        if (urlString.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            try {
                val conn = URL(urlString).openConnection() as HttpURLConnection
                conn.connectTimeout = 5000; conn.doInput = true; conn.connect()
                if (conn.responseCode == 200) {
                    val bitmap = BitmapFactory.decodeStream(conn.inputStream)
                    withContext(Dispatchers.Main) { imageView.setImageBitmap(bitmap) }
                }
                conn.disconnect()
            } catch (e: Exception) {}
        }
    }

    fun extractStreamThumbInfo(entry: String): Pair<String, String>? {
        if (!entry.startsWith("LIVE_STREAM|") && !entry.startsWith("PENDING_YT|")) return null
        val parts = entry.split("|")
        val ytUrl = parts.getOrNull(4).orEmpty()
        val vid = when {
            entry.startsWith("PENDING_YT|") -> parts.getOrNull(1).orEmpty()
            else -> ytUrl.substringAfter("v=", "").substringBefore("&")
        }
        val rawThumb = parts.getOrNull(3).orEmpty()
        val thumbUrl = when {
            rawThumb.startsWith("http://") || rawThumb.startsWith("https://") -> rawThumb
            vid.isNotBlank() -> "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
            else -> ""
        }
        val key = vid.ifBlank { thumbUrl.hashCode().toString() }
        if (thumbUrl.isBlank()) return null
        return Pair(key, thumbUrl)
    }

    fun loadCoverListAsync(rutaArchivo: String, imageView: ImageView) {
        if (rutaArchivo.startsWith("LIVE_STREAM|") || rutaArchivo.startsWith("PENDING_YT|")) {
            val info = extractStreamThumbInfo(rutaArchivo)
            val memBmp = info?.first?.let { queueThumbMemoryCache[it] }
            if (memBmp != null) {
                imageView.setImageBitmap(memBmp)
                return
            }
            imageView.tag = rutaArchivo
            scope.launch {
                val bmp = getOrFetchQueueThumbnail(rutaArchivo)
                if (bmp != null && imageView.tag == rutaArchivo) {
                    imageView.setImageBitmap(bmp)
                }
            }
            return
        }

        val trackFile = File(rutaArchivo)
        if (trackFile.exists()) {
            coverArtManager().bindTrackCover(trackFile, imageView, 130)
        } else {
            imageView.setImageBitmap(null)
        }
    }

    fun mostrarDialogoOpcionesDescarga() {
        val t = theme()
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        val rowStream = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(3) }
        }
        applyM3SegmentedBackground(rowStream, 0, 2, t, ::dp, isActive = false, outerDp = 20, innerDp = 8, onElevatedSurface = true)

        val swStreamOnly = Switch(activity).apply {
            text = "Reproducir sin descargar"
            textSize = 15f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(neutralPrimaryInk(t))
            isChecked = isStreamOnlyEnabled()
            setPadding(0, 0, 0, dp(4))
            styleM3Switch(this, t)
            setOnCheckedChangeListener { _, checked ->
                setStreamOnlyEnabled(checked)
                prefs().edit().putBoolean("STREAM_ONLY_MODE", checked).apply()
            }
        }
        val descStreamOnly = TextView(activity).apply {
            text = "Activado: reproduce solo por internet sin guardar archivos. Desactivado: reproduce al instante y descarga en segundo plano."
            textSize = 12f
            setTextColor(neutralSecondaryInk(t, 0.74f))
        }
        rowStream.addView(swStreamOnly)
        rowStream.addView(descStreamOnly)

        val rowVideo = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        applyM3SegmentedBackground(rowVideo, 1, 2, t, ::dp, isActive = false, outerDp = 20, innerDp = 8, onElevatedSurface = true)

        val swAutoVideo = Switch(activity).apply {
            text = "Descargar videoclip automáticamente"
            textSize = 15f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(neutralPrimaryInk(t))
            isChecked = isAutoDownloadVideoEnabled()
            styleM3Switch(this, t)
            setOnCheckedChangeListener { _, checked ->
                setAutoDownloadVideoEnabled(checked)
                prefs().edit().putBoolean("AUTO_DOWNLOAD_VIDEO", checked).apply()
            }
        }
        rowVideo.addView(swAutoVideo)

        container.addView(rowStream)
        container.addView(rowVideo)

        showM3ExpressiveDialog(
            activity = activity,
            t = t,
            dp = ::dp,
            title = "Opciones de descargas",
            contentView = container,
            positiveText = "Listo"
        )
    }

    fun getCachedStreams(ytUrl: String): CachedStream? {
        val entry = streamCache[ytUrl] ?: return null
        val tresHorasMs = 3L * 60L * 60L * 1000L
        return if (System.currentTimeMillis() - entry.timestampMs < tresHorasMs) {
            entry
        } else {
            streamCache.remove(ytUrl)
            null
        }
    }

    suspend fun resolveDirectAudioStreamUrl(ytUrl: String): String? = withContext(Dispatchers.IO) {
        getCachedStreams(ytUrl)?.audioUrl?.let { cachedAudio ->
            if (FastAudioStreamCache.getIfValid(ytUrl) == null) {
                val vid = FastAudioStreamCache.extractVideoId(ytUrl)
                FastAudioStreamCache.put(
                    ytUrl,
                    CachedAudioStream(
                        videoId = vid.ifBlank { ytUrl },
                        directUrl = cachedAudio,
                        title = "",
                        ext = if (cachedAudio.contains("mime=audio%2Fwebm", true) || cachedAudio.contains("mime=audio/webm", true)) "webm" else "m4a",
                        contentLength = FastAudioDownloadEngine.extractContentLengthFromUrl(cachedAudio),
                        userAgent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36",
                        sourceClient = "STREAM_CACHE"
                    )
                )
            }
            return@withContext cachedAudio
        }

        val startMs = android.os.SystemClock.elapsedRealtime()
        try {
            logRellyDl("START [ResolveAudioUrl] +0ms url=$ytUrl")
            val resolved = FastAudioDownloadEngine.resolveStreamForPlayback(
                context = activity,
                ytUrl = ytUrl,
                tag = "ResolveAudioUrl"
            )
            val audioUrl = resolved?.directUrl
            if (audioUrl != null) {
                val prev = getCachedStreams(ytUrl)
                streamCache[ytUrl] = CachedStream(
                    audioUrl = audioUrl,
                    videoUrl = prev?.videoUrl,
                    timestampMs = System.currentTimeMillis()
                )
            }
            audioUrl
        } catch (e: Exception) {
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - startMs
            logRellyDl("FINISH_ERROR [ResolveAudioUrl] +${elapsedMs}ms url=$ytUrl error=${e.message?.lineSequence()?.firstOrNull()}")
            null
        }
    }

    suspend fun resolveDirectVideoStreamUrl(ytUrl: String): String? = withContext(Dispatchers.IO) {
        getCachedStreams(ytUrl)?.videoUrl?.let { return@withContext it }

        val startMs = android.os.SystemClock.elapsedRealtime()
        try {
            val req = YoutubeDLRequest(ytUrl).applySensitiveBypass(activity).apply {
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("-f", "bestvideo[height<=480][ext=mp4]/bestvideo[height<=480]/best[height<=480]/best")
                addOption("--get-url")
            }
            logRellyDl(
                "START [ResolveVideoUrl] +0ms url=$ytUrl " +
                    "cacheDir=${req.hasOption("--cache-dir")} noMtime=${req.hasOption("--no-mtime")}"
            )
            val (response, engineMode) = YtDlpConcurrencyGuard.secondaryBackground {
                YtDlpConcurrencyGuard.awaitDownloadsIdle()
                YtDlpWarmEngine.execute(
                    context = activity,
                    request = req,
                    tag = "ResolveVideoUrl"
                )
            }
            val videoUrl = response.out
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("http://") || it.startsWith("https://") }

            val elapsedMs = android.os.SystemClock.elapsedRealtime() - startMs
            logRellyDl("FINISH_OK [ResolveVideoUrl] +${elapsedMs}ms engine=$engineMode resolved=${videoUrl != null} url=$ytUrl")

            if (videoUrl != null) {
                val prev = getCachedStreams(ytUrl)
                streamCache[ytUrl] = CachedStream(
                    audioUrl = prev?.audioUrl,
                    videoUrl = videoUrl,
                    timestampMs = System.currentTimeMillis()
                )
            }
            videoUrl
        } catch (e: Exception) {
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - startMs
            logRellyDl("FINISH_ERROR [ResolveVideoUrl] +${elapsedMs}ms url=$ytUrl error=${e.message?.lineSequence()?.firstOrNull()}")
            null
        }
    }

    fun reproducirDesdeYoutube(
        vid: String,
        vtitle: String,
        vthumb: String,
        origen: String,
        irAInicio: Boolean
    ) {
        if (vid.isEmpty()) return
        val ytUrl = "https://www.youtube.com/watch?v=$vid"
        val soloInternet = isStreamOnlyEnabled()

        Toast.makeText(
            activity,
            if (soloInternet) "Cargando audio en streaming..." else "Reproduciendo y descargando en segundo plano...",
            Toast.LENGTH_SHORT
        ).show()

        scope.launch {
            val streamUrl = resolveDirectAudioStreamUrl(ytUrl)
            if (streamUrl != null && isTvMode()) {
                scope.launch { resolveDirectVideoStreamUrl(ytUrl) }
            }
            var liveEntry: String? = null

            if (streamUrl != null) {
                val safeTitle = vtitle.replace("|", "-").trim()
                liveEntry = "LIVE_STREAM|$streamUrl|$safeTitle|$vthumb|$ytUrl"
                val colaInicial = mutableListOf(liveEntry)
                for (rec in getFypRecommendations()) {
                    val rId = rec["id"].orEmpty()
                    val rTitle = rec["title"].orEmpty().replace("|", "-").trim()
                    val rThumb = rec["thumbnail"].orEmpty()
                    if (rId.isNotBlank() && rId != vid && rTitle.isNotBlank()) {
                        colaInicial.add("PENDING_YT|$rId|$rTitle|$rThumb|https://www.youtube.com/watch?v=$rId")
                    }
                }
                startPlaybackWithQueue(origen, colaInicial, 0, irAInicio)
            } else if (soloInternet) {
                Toast.makeText(activity, "No se pudo obtener el audio en streaming", Toast.LENGTH_SHORT).show()
                return@launch
            }

            if (!soloInternet) {
                val destFolder = File(activity.getExternalFilesDir(null), "Base-Musica/Recien agregados").apply { mkdirs() }
                loadLocalMusic()
                downloadSingleTrack(ytUrl, "Recien agregados") { success ->
                    if (success) {
                        autoDownloadMatchingVideo(ytUrl, destFolder)
                        loadLocalMusic()

                        val audioFiles = destFolder.listFiles { file ->
                            file.isFile &&
                                !file.name.contains(".temp.", true) && (
                                file.extension.equals("mp4", true) ||
                                file.extension.equals("m4a", true) ||
                                file.extension.equals("mp3", true) ||
                                file.extension.equals("webm", true))
                        }?.sortedByDescending { it.lastModified() }

                        val downloadedFile = audioFiles?.firstOrNull()
                        if (downloadedFile != null) {
                            if (liveEntry == null) {
                                val newQueue = audioFiles.orEmpty().map { it.absolutePath }.toMutableList()
                                val idx = newQueue.indexOf(downloadedFile.absolutePath).coerceAtLeast(0)
                                startPlaybackWithQueue("Recien agregados", newQueue, idx, irAInicio)
                            } else {
                                val queue = getPlaylistActual()
                                val idxInQueue = queue.indexOf(liveEntry)
                                if (idxInQueue >= 0) {
                                    queue[idxInQueue] = downloadedFile.absolutePath
                                    notifyQueueItemChanged(idxInQueue)
                                }
                                Toast.makeText(activity, "Descarga guardada en 'Recien agregados'", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } else {
                        Toast.makeText(activity, "Error al descargar canción", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun autoDownloadMatchingVideo(ytUrl: String, destFolder: File) {
        if (!isAutoDownloadVideoEnabled() || ytUrl.isEmpty()) return

        val latestAudio = destFolder.listFiles { file ->
            file.isFile &&
                !file.name.contains(".temp.", true) && (
                file.extension.equals("mp4", true) ||
                file.extension.equals("m4a", true) ||
                file.extension.equals("mp3", true) ||
                file.extension.equals("webm", true))
        }?.maxByOrNull { it.lastModified() } ?: return

        if (latestAudio.extension.equals("mp4", true)) {
            if (isTvMode()) {
                mainHandler.post { loadVideoForCurrentTrack() }
            }
            return
        }

        val exactBaseName = latestAudio.nameWithoutExtension
        val videosDir = File(activity.getExternalFilesDir(null), "Base-Videos").apply { mkdirs() }
        val outputFile = File(videosDir, "$exactBaseName.mp4")

        if (outputFile.exists() && outputFile.length() > 0L) return
        if (!activeVideoDownloads.add(exactBaseName)) return

        if (isTvMode()) {
            mainHandler.post { loadVideoForCurrentTrack() }
        }

        scope.launch(Dispatchers.IO) {
            try {
                val req = YoutubeDLRequest(ytUrl).applySensitiveBypass(activity).apply {
                    addOption("--no-playlist")
                    addOption("--no-warnings")
                    addOption("--newline")
                    addOption("-f", "bestvideo[height<=480][ext=mp4]/best[height<=480][ext=mp4]/best[ext=mp4]")
                    addOption("--concurrent-fragments", "4")
                    addOption("-o", outputFile.absolutePath)
                }
                com.sdm.music.YtDlpConcurrencyGuard.secondaryBackground {
                    YtDlpConcurrencyGuard.awaitDownloadsIdle()
                    executeYtDlpTrackedDownload(
                        request = req,
                        tag = "AutoVideoClip",
                        url = ytUrl,
                        folderName = "Base-Videos"
                    )
                }
            } catch (_: Exception) {
                if (outputFile.exists() && outputFile.length() == 0L) outputFile.delete()
            } finally {
                activeVideoDownloads.remove(exactBaseName)
                withContext(Dispatchers.Main) {
                    val currentPlayingBase = getPlaylistActual().getOrNull(getCurrentIndex())
                        ?.takeIf { !it.startsWith("LIVE_STREAM|") }
                        ?.let { File(it).nameWithoutExtension }

                    if (isTvMode() && currentPlayingBase == exactBaseName && outputFile.exists()) {
                        loadVideoForCurrentTrack()
                    }
                }
            }
        }
    }

    fun mostrarDialogoDescargaPlaylist(initialUrl: String = "") {
        val t = theme()
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val inputUrl = EditText(activity).apply {
            hint = "Enlace de la playlist (YouTube)"
            styleM3DialogEditText(this, t, ::dp)
            if (initialUrl.isNotEmpty()) setText(initialUrl)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val inputFolder = EditText(activity).apply {
            hint = "Nombre de carpeta destino (opcional)"
            styleM3DialogEditText(this, t, ::dp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(inputUrl)
        container.addView(inputFolder)

        showM3ExpressiveDialog(
            activity = activity,
            t = t,
            dp = ::dp,
            title = "Descargar Playlist Inteligente",
            message = "Se registrarán las canciones en la cola persistente sin descargar audio de inmediato. Luego WorkManager las descargará una a una en segundo plano.",
            contentView = container,
            positiveText = "Registrar y Descargar",
            onPositive = { dlg ->
                val url = inputUrl.text.toString().trim()
                val folder = inputFolder.text.toString().trim().takeIf { it.isNotBlank() }
                if (url.isEmpty()) {
                    Toast.makeText(activity, "Por favor ingresa un enlace válido", Toast.LENGTH_SHORT).show()
                    return@showM3ExpressiveDialog
                }
                dlg.dismiss()

                val (progressDialog, progressMsgTv) = showM3ExpressiveProgressDialog(
                    activity = activity,
                    t = theme(),
                    dp = ::dp,
                    title = "Analizando Playlist",
                    initialMessage = "Extrayendo lista de canciones sin descargar..."
                )

                registerPlaylistForDownload(
                    url,
                    folder,
                    { status -> progressMsgTv.text = status },
                    { count, folderName ->
                        try { if (progressDialog.isShowing) progressDialog.dismiss() } catch (_: Exception) {}
                        if (count > 0) {
                            showM3ExpressiveDialog(
                                activity = activity,
                                t = theme(),
                                dp = ::dp,
                                title = "Playlist Registrada",
                                message = "Se añadieron $count canciones a la cola de SQLite.\n\nLa descarga se procesará una a una en segundo plano con notificación activa. Si se corta internet o se cierra la app, se reanudará automáticamente.",
                                positiveText = "Entendido"
                            )
                            loadLocalMusic()
                        } else {
                            Toast.makeText(activity, folderName, Toast.LENGTH_LONG).show()
                        }
                    }
                )
            },
            negativeText = "Cancelar"
        )
    }
}
