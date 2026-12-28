package com.sdm.music

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

class PlaylistDownloadWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val downloadDao = AppDatabase.getInstance(context).downloadDao()

    companion object {
        const val CHANNEL_ID = "RELLYFI_PLAYLIST_CHANNEL"
        const val NOTIFICATION_ID = 9992

        fun enqueueWork(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val workRequest = OneTimeWorkRequestBuilder<PlaylistDownloadWorker>()
                .setConstraints(constraints)
                .addTag("PLAYLIST_DOWNLOAD_WORK")
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "PlaylistDownloadWork",
                ExistingWorkPolicy.KEEP,
                workRequest
            )
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        createNotificationChannel()

        // Asegurar que yt-dlp y ffmpeg están inicializados
        try {
            val appCtx = context.applicationContext as android.app.Application
            YoutubeDL.getInstance().init(appCtx)
            FFmpeg.getInstance().init(appCtx)
            com.sdm.music.MiApp.awaitReady()
        } catch (e: Exception) { }

        // Recuperación ante fallos: Si se cerró la app o falló el proceso,
        // cualquier pista en 'DESCARGANDO' vuelve a 'PENDIENTE'
        downloadDao.resetDownloadingToPending()
        cleanIncompleteTempFiles()

        while (true) {
            if (isStopped) {
                // WorkManager detuvo el trabajo (por ejemplo, desconexión de red)
                cleanIncompleteTempFiles()
                downloadDao.resetDownloadingToPending()
                return@withContext Result.retry()
            }

            val nextItem = downloadDao.getNextPending() ?: break // Cola finalizada

            // Cambiar estado a DESCARGANDO
            downloadDao.updateStatus(nextItem.id, "DESCARGANDO")

            // Actualizar Foreground Service con notificación activa
            try {
                val fgInfo = createForegroundInfo(
                    title = "Descargando: ${nextItem.title}",
                    subtitle = "Preparando... • ${nextItem.playlistName}",
                    progress = 0,
                    indeterminate = true
                )
                setForeground(fgInfo)
            } catch (e: Exception) {
                android.util.Log.e("PlaylistDownloadWorker", "Error iniciando Foreground: ${e.message}")
            }

            // Ejecutar descarga con yt-dlp
            val success = downloadSingleTrackInternal(nextItem)

            if (success) {
                downloadDao.updateStatus(nextItem.id, "COMPLETADA")
                cleanIncompleteTempFiles(nextItem.playlistName)
            } else {
                if (!isNetworkConnected()) {
                    // Se interrumpió la conexión: limpiar temp y reintentar cuando vuelva la red
                    cleanIncompleteTempFiles(nextItem.playlistName)
                    downloadDao.updateStatus(nextItem.id, "PENDIENTE")
                    return@withContext Result.retry()
                } else {
                    // Error irrecuperable en esta pista (video bloqueado, borrado, etc.)
                    cleanIncompleteTempFiles(nextItem.playlistName)
                    downloadDao.updateStatus(nextItem.id, "FALLIDA")
                }
            }
        }

        showCompletedNotification()
        Result.success()
    }

    private val coverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun downloadSingleTrackInternal(item: DownloadItemEntity): Boolean {
        val jobId = RellyDownloadProgressBus.beginJob(RellyDownloadProgressBus.Source.WORKER, item.playlistName)
        val coverDeferred = coverScope.async {
            CoverArtManager.fetchThumbnailBytes(item.videoUrl, item.thumbnail)
        }
        return try {
            val destFolder = File(context.getExternalFilesDir(null), "Base-Musica/${item.playlistName}").apply { mkdirs() }

            LrcManager.saveVideoSourceForSong(context, item.videoUrl, item.title, item.videoUrl)
            saveRellySourceUrl(item.videoUrl, item.title)

            var lastNotifElapsed = 0L
            var lastNotifIndeterminate: Boolean? = null
            var lastNotifPct = -1

            val result = com.sdm.music.YtDlpConcurrencyGuard.downloadWorker {
                FastAudioDownloadEngine.downloadAudioTrack(
                    context = context,
                    url = item.videoUrl,
                    destFolder = destFolder,
                    tag = "PlaylistWorker#${item.id}",
                    folderName = item.playlistName,
                    titleHint = item.title,
                    progressSource = RellyDownloadProgressBus.Source.WORKER,
                    progressJobId = jobId
                ) { indeterminate, pctInt ->
                    val now = android.os.SystemClock.elapsedRealtime()
                    val stateChanged = lastNotifIndeterminate != indeterminate
                    val shouldNotify = stateChanged || pctInt >= 100 || (pctInt > lastNotifPct && now - lastNotifElapsed >= 500L)
                    if (shouldNotify) {
                        lastNotifElapsed = now
                        lastNotifIndeterminate = indeterminate
                        lastNotifPct = pctInt
                        val subtitle = if (indeterminate) {
                            "Preparando... • ${item.playlistName}"
                        } else {
                            "Descargando... ${pctInt}% • ${item.playlistName}"
                        }
                        try {
                            notificationManager.notify(
                                NOTIFICATION_ID,
                                buildProgressNotification(
                                    title = "Descargando: ${item.title}",
                                    subtitle = subtitle,
                                    progress = pctInt,
                                    indeterminate = indeterminate
                                )
                            )
                        } catch (_: Exception) {}
                    }
                }
            }
            val validExts = setOf("mp4", "m4a", "mp3", "webm", "opus", "ogg")
            val createdOrUpdatedFile = result.audioFile
            if (createdOrUpdatedFile != null) {
                LyricsRepository.prefetchLyricsForDownloadAsync(
                    context = context,
                    targetAudioFile = createdOrUpdatedFile,
                    videoUrl = item.videoUrl,
                    titleHint = item.title
                )
            }

            if (createdOrUpdatedFile != null && CoverArtManager.findSidecarCover(createdOrUpdatedFile) == null) {
                if (coverDeferred.isCompleted) {
                    val bytes = try { coverDeferred.await() } catch (_: Exception) { null }
                    if (bytes != null) {
                        CoverArtManager.saveSidecarCoverBytes(createdOrUpdatedFile, bytes)
                    }
                } else {
                    coverScope.launch {
                        val bytes = try { coverDeferred.await() } catch (_: Exception) { null }
                        if (bytes != null && CoverArtManager.findSidecarCover(createdOrUpdatedFile) == null) {
                            CoverArtManager.saveSidecarCoverBytes(createdOrUpdatedFile, bytes)
                        }
                    }
                }
            } else {
                coverDeferred.cancel()
            }

            createdOrUpdatedFile != null || destFolder.listFiles()?.any { f ->
                f.isFile && f.length() > 0L && f.extension.lowercase() in validExts
            } == true
        } catch (e: Exception) {
            coverDeferred.cancel()
            android.util.Log.e("PlaylistDownloadWorker", "Error descargando ${item.title}: ${e.message}", e)
            false
        } finally {
            RellyDownloadProgressBus.endJob(RellyDownloadProgressBus.Source.WORKER, jobId, item.playlistName)
        }
    }

    private fun cleanIncompleteTempFiles(playlistName: String? = null) {
        try {
            val baseDir = File(context.getExternalFilesDir(null), "Base-Musica")
            val targetDir = if (playlistName != null) File(baseDir, playlistName) else baseDir
            if (targetDir.exists()) {
                targetDir.walkTopDown().forEach { file ->
                    if (file.isFile && (file.extension == "part" || file.extension == "ytdl" || file.name.endsWith(".temp"))) {
                        file.delete()
                    }
                }
            }
        } catch (e: Exception) { }
    }

    private fun isNetworkConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun buildProgressNotification(
        title: String,
        subtitle: String,
        progress: Int,
        indeterminate: Boolean
    ) = NotificationCompat.Builder(context, CHANNEL_ID)
        .setContentTitle(title)
        .setContentText(subtitle)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setProgress(100, progress.coerceIn(0, 100), indeterminate)
        .build()

    private fun createForegroundInfo(
        title: String,
        subtitle: String,
        progress: Int = 0,
        indeterminate: Boolean = true
    ): ForegroundInfo {
        val notification = buildProgressNotification(title, subtitle, progress, indeterminate)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun showCompletedNotification() {
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle("Descarga de Playlist finalizada")
            .setContentText("Todas las pistas pendientes han sido procesadas con éxito.")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        notificationManager.notify(NOTIFICATION_ID + 2, notification)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Descargas de Playlists",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Progreso de descarga en segundo plano para playlists"
            }
            notificationManager.createNotificationChannel(channel)
        }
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
