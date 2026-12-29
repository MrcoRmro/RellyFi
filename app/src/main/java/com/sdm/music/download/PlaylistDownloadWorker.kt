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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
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
        const val KEY_QUEUE_JSON_PATH = "queue_json_path"
        const val KEY_PLAYLIST_URL = "playlist_url"
        const val KEY_FOLDER_NAME = "folder_name"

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

        fun enqueueFromJsonFile(context: Context, jsonFile: File) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val input = workDataOf(KEY_QUEUE_JSON_PATH to jsonFile.absolutePath)
            val workRequest = OneTimeWorkRequestBuilder<PlaylistDownloadWorker>()
                .setConstraints(constraints)
                .setInputData(input)
                .addTag("PLAYLIST_DOWNLOAD_WORK")
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "PlaylistDownloadWork",
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                workRequest
            )
        }

        fun enqueueFromPlaylistUrl(context: Context, playlistUrl: String, folderName: String? = null) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val input = workDataOf(
                KEY_PLAYLIST_URL to playlistUrl,
                KEY_FOLDER_NAME to folderName.orEmpty()
            )
            val workRequest = OneTimeWorkRequestBuilder<PlaylistDownloadWorker>()
                .setConstraints(constraints)
                .setInputData(input)
                .addTag("PLAYLIST_DOWNLOAD_WORK")
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "PlaylistDownloadWork",
                ExistingWorkPolicy.APPEND_OR_REPLACE,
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
        } catch (_: Exception) { }

        // Recuperación ante fallos: si se cerró la app o falló el proceso,
        // cualquier pista en 'DESCARGANDO' vuelve a 'PENDIENTE'
        downloadDao.resetDownloadingToPending()
        cleanIncompleteTempFiles()
        ingestOptionalWorkInput()

        var workerJobId: Long? = null
        var lastPlaylistName = "Playlist"
        var foregroundStarted = false
        var lastNotifElapsedMs = 0L
        val folderIndexes = HashMap<String, FolderDiskIndex>()
        val pendingSkipIds = ArrayList<Int>(50)

        suspend fun flushSkippedIds() {
            if (pendingSkipIds.isNotEmpty()) {
                downloadDao.markCompletedBatch(pendingSkipIds.toList())
                pendingSkipIds.clear()
            }
        }

        try {
            while (true) {
                if (isStopped) {
                    flushSkippedIds()
                    cleanIncompleteTempFiles()
                    downloadDao.resetDownloadingToPending()
                    return@withContext Result.retry()
                }

                val pendingBatch = downloadDao.getNextPendingBatch(50)
                if (pendingBatch.isEmpty()) break

                val totalTracks = downloadDao.getTotalCount().coerceAtLeast(1)
                val finishedBeforeBatch = downloadDao.getFinishedCount().coerceAtLeast(0)
                var processedInBatch = 0

                for (nextItem in pendingBatch) {
                    if (isStopped) {
                        flushSkippedIds()
                        cleanIncompleteTempFiles()
                        downloadDao.resetDownloadingToPending()
                        return@withContext Result.retry()
                    }

                    lastPlaylistName = nextItem.playlistName
                    if (workerJobId == null) {
                        workerJobId = RellyDownloadProgressBus.beginJob(
                            RellyDownloadProgressBus.Source.WORKER,
                            nextItem.playlistName
                        )
                    }

                    val finishedBefore = (finishedBeforeBatch + processedInBatch).coerceAtLeast(0)
                    val currentTrack = (finishedBefore + 1).coerceIn(1, totalTracks)
                    val resolvedVideoId = nextItem.videoId.trim()
                        .ifBlank { FastAudioStreamCache.extractVideoId(nextItem.videoUrl) }

                    if (!YtDlpRepository.isValidVideoEntry(resolvedVideoId, nextItem.title)) {
                        flushSkippedIds()
                        logRellyDl(
                            "TRACK_SKIP_INVALID [PlaylistWorker#${nextItem.id}] " +
                                "track=$currentTrack/$totalTracks title=${nextItem.title} url=${nextItem.videoUrl}"
                        )
                        downloadDao.updateStatus(nextItem.id, "FALLIDA")
                        processedInBatch++
                        val afterPct = ((finishedBefore + 1f) / totalTracks.toFloat()) * 100f
                        RellyDownloadProgressBus.reportPlaylistProgress(
                            source = RellyDownloadProgressBus.Source.WORKER,
                            jobId = workerJobId,
                            folderName = nextItem.playlistName,
                            currentTrack = currentTrack,
                            totalTracks = totalTracks,
                            overallPercentFloat = afterPct,
                            indeterminate = false
                        )
                        continue
                    }

                    val destFolder = File(context.getExternalFilesDir(null), "Base-Musica/${nextItem.playlistName}")
                        .apply { mkdirs() }
                    val diskIndex = folderIndexes.getOrPut(destFolder.absolutePath) {
                        buildFolderDiskIndex(destFolder)
                    }
                    val existingAudio = diskIndex.findExisting(resolvedVideoId, nextItem.title)
                    if (existingAudio != null) {
                        logRellyDl(
                            "TRACK_SKIP_EXISTING [PlaylistWorker#${nextItem.id}] " +
                                "track=$currentTrack/$totalTracks file=${existingAudio.name} " +
                                "videoId=$resolvedVideoId folder=${nextItem.playlistName}"
                        )
                        if (diskIndex.record(resolvedVideoId, existingAudio)) {
                            MusicRepository.recordDownloadedTrackId(destFolder, resolvedVideoId, existingAudio.name)
                        }
                        if (CoverArtManager.findSidecarCover(existingAudio) == null) {
                            coverScope.launch {
                                val bytes = try {
                                    CoverArtManager.fetchThumbnailBytes(nextItem.videoUrl, nextItem.thumbnail)
                                } catch (_: Exception) { null }
                                if (bytes != null && CoverArtManager.findSidecarCover(existingAudio) == null) {
                                    CoverArtManager.saveSidecarCoverBytes(existingAudio, bytes)
                                }
                            }
                        }
                        pendingSkipIds.add(nextItem.id)
                        processedInBatch++
                        val afterPct = ((finishedBefore + 1f) / totalTracks.toFloat()) * 100f
                        RellyDownloadProgressBus.reportPlaylistProgress(
                            source = RellyDownloadProgressBus.Source.WORKER,
                            jobId = workerJobId,
                            folderName = nextItem.playlistName,
                            currentTrack = currentTrack,
                            totalTracks = totalTracks,
                            overallPercentFloat = afterPct,
                            indeterminate = false
                        )
                        val nowMs = android.os.SystemClock.elapsedRealtime()
                        if (!foregroundStarted || (nowMs - lastNotifElapsedMs >= 250L)) {
                            lastNotifElapsedMs = nowMs
                            val notifTitle = formatNotifTitle(currentTrack, totalTracks, nextItem.title)
                            val notifSub = "Ya descargado · Total ${afterPct.toInt()}% • ${nextItem.playlistName}"
                            val notifProg = if (totalTracks > 1) afterPct.toInt() else 100
                            foregroundStarted = postForegroundOrNotify(
                                alreadyForeground = foregroundStarted,
                                title = notifTitle,
                                subtitle = notifSub,
                                progress = notifProg,
                                indeterminate = false
                            )
                        }
                        continue
                    }

                    flushSkippedIds()
                    downloadDao.updateStatus(nextItem.id, "DESCARGANDO")

                    val startOverallPct = (finishedBefore.toFloat() / totalTracks.toFloat()) * 100f
                    val isVeryFirstTrack = finishedBefore == 0
                    RellyDownloadProgressBus.reportPlaylistProgress(
                        source = RellyDownloadProgressBus.Source.WORKER,
                        jobId = workerJobId,
                        folderName = nextItem.playlistName,
                        currentTrack = currentTrack,
                        totalTracks = totalTracks,
                        overallPercentFloat = startOverallPct,
                        indeterminate = isVeryFirstTrack
                    )

                    val nowInitMs = android.os.SystemClock.elapsedRealtime()
                    if (!foregroundStarted || (nowInitMs - lastNotifElapsedMs >= 240L)) {
                        lastNotifElapsedMs = nowInitMs
                        val initProg = if (totalTracks > 1) startOverallPct.toInt() else 0
                        foregroundStarted = postForegroundOrNotify(
                            alreadyForeground = foregroundStarted,
                            title = formatNotifTitle(currentTrack, totalTracks, nextItem.title),
                            subtitle = if (totalTracks > 1) {
                                "Preparando · Total ${startOverallPct.toInt()}% • ${nextItem.playlistName}"
                            } else {
                                "Preparando... • ${nextItem.playlistName}"
                            },
                            progress = initProg,
                            indeterminate = isVeryFirstTrack
                        )
                    }

                    val downloadedFile = downloadSingleTrackInternal(
                        item = nextItem,
                        resolvedVideoId = resolvedVideoId,
                        destFolder = destFolder,
                        workerJobId = workerJobId,
                        currentTrack = currentTrack,
                        totalTracks = totalTracks,
                        finishedBefore = finishedBefore
                    )

                    if (downloadedFile != null) {
                        diskIndex.record(resolvedVideoId, downloadedFile)
                        MusicRepository.recordDownloadedTrackId(destFolder, resolvedVideoId, downloadedFile.name)
                        downloadDao.updateStatus(nextItem.id, "COMPLETADA")
                        processedInBatch++
                        val donePct = ((finishedBefore + 1f) / totalTracks.toFloat()) * 100f
                        RellyDownloadProgressBus.reportPlaylistProgress(
                            source = RellyDownloadProgressBus.Source.WORKER,
                            jobId = workerJobId,
                            folderName = nextItem.playlistName,
                            currentTrack = currentTrack,
                            totalTracks = totalTracks,
                            overallPercentFloat = donePct,
                            indeterminate = false
                        )
                    } else {
                        if (!isNetworkConnected()) {
                            cleanIncompleteTempFiles(nextItem.playlistName)
                            downloadDao.updateStatus(nextItem.id, "PENDIENTE")
                            return@withContext Result.retry()
                        } else {
                            logRellyDl(
                                "TRACK_FAILED [PlaylistWorker#${nextItem.id}] " +
                                    "track=$currentTrack/$totalTracks title=${nextItem.title} url=${nextItem.videoUrl}"
                            )
                            cleanIncompleteTempFiles(nextItem.playlistName)
                            downloadDao.updateStatus(nextItem.id, "FALLIDA")
                            processedInBatch++
                            val afterFailPct = ((finishedBefore + 1f) / totalTracks.toFloat()) * 100f
                            RellyDownloadProgressBus.reportPlaylistProgress(
                                source = RellyDownloadProgressBus.Source.WORKER,
                                jobId = workerJobId,
                                folderName = nextItem.playlistName,
                                currentTrack = currentTrack,
                                totalTracks = totalTracks,
                                overallPercentFloat = afterFailPct,
                                indeterminate = false
                            )
                        }
                    }
                }
                flushSkippedIds()
            }

            cleanIncompleteTempFiles()
            val completedCount = downloadDao.getCompletedCountSync()
            val failedCount = downloadDao.getFailedCountSync()
            logRellyDl("PLAYLIST_QUEUE_FINISHED completed=$completedCount failed=$failedCount")
            showCompletedNotification(completedCount, failedCount)
            downloadDao.clearFinished()
            Result.success()
        } finally {
            workerJobId?.let {
                RellyDownloadProgressBus.endJob(RellyDownloadProgressBus.Source.WORKER, it, lastPlaylistName)
            }
        }
    }

    private suspend fun ingestOptionalWorkInput() {
        val jsonPath = inputData.getString(KEY_QUEUE_JSON_PATH)?.trim().orEmpty()
        if (jsonPath.isNotEmpty()) {
            val file = File(jsonPath)
            try {
                if (file.isFile) {
                    val arr = JSONArray(file.readText(Charsets.UTF_8))
                    val seen = HashSet<String>()
                    val byFolderActive = HashMap<String, MutableSet<String>>()
                    val items = mutableListOf<DownloadItemEntity>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val folder = obj.optString("playlistName", "").trim().ifBlank { "Playlist Descargada" }
                        val plUrl = obj.optString("playlistUrl", "").trim()
                        val vid = obj.optString("videoId", "").trim()
                            .ifBlank { FastAudioStreamCache.extractVideoId(obj.optString("videoUrl", "")) }
                        val title = obj.optString("title", "").trim()
                        val thumb = obj.optString("thumbnail", "").trim()
                        if (!YtDlpRepository.isValidVideoEntry(vid, title)) continue
                        val activeSet = byFolderActive.getOrPut(folder) {
                            downloadDao.getActiveVideoIdsForPlaylist(folder).toMutableSet()
                        }
                        if (!seen.add("$folder|$vid") || vid in activeSet) continue
                        items.add(
                            DownloadItemEntity(
                                playlistName = folder,
                                playlistUrl = plUrl,
                                videoId = vid,
                                videoUrl = "https://www.youtube.com/watch?v=$vid",
                                title = title,
                                thumbnail = thumb,
                                status = "PENDIENTE"
                            )
                        )
                    }
                    if (items.isNotEmpty()) {
                        downloadDao.insertPlaylistBatch(items, clearFinishedIfIdle = true)
                    }
                }
            } catch (e: Exception) {
                logRellyDl("QUEUE_JSON_INGEST_ERROR path=$jsonPath error=${e.message}")
            } finally {
                try {
                    if (file.exists()) file.delete()
                } catch (_: Exception) {}
            }
            return
        }

        val playlistUrl = inputData.getString(KEY_PLAYLIST_URL)?.trim().orEmpty()
        if (playlistUrl.isNotEmpty()) {
            val folderHint = inputData.getString(KEY_FOLDER_NAME)?.trim().orEmpty()
            try {
                val (resolvedTitle, tracks) = YtDlpRepository(context).extractPlaylistTracks(playlistUrl)
                if (tracks.isEmpty()) return
                val folderName = folderHint.ifBlank { resolvedTitle }
                    .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
                    .trim()
                    .ifBlank { "Playlist Descargada" }
                val activeSet = downloadDao.getActiveVideoIdsForPlaylist(folderName).toHashSet()
                val seen = HashSet<String>()
                val items = tracks.mapNotNull { t ->
                    val vid = t["id"]?.trim().orEmpty()
                    val title = t["title"]?.trim().orEmpty()
                    if (!YtDlpRepository.isValidVideoEntry(vid, title)) return@mapNotNull null
                    if (!seen.add(vid) || vid in activeSet) return@mapNotNull null
                    DownloadItemEntity(
                        playlistName = folderName,
                        playlistUrl = playlistUrl,
                        videoId = vid,
                        videoUrl = "https://www.youtube.com/watch?v=$vid",
                        title = title,
                        thumbnail = t["thumbnail"].orEmpty(),
                        status = "PENDIENTE"
                    )
                }
                if (items.isNotEmpty()) {
                    downloadDao.insertPlaylistBatch(items, clearFinishedIfIdle = true)
                }
            } catch (e: Exception) {
                logRellyDl("WORKER_PLAYLIST_RESOLVE_ERROR url=$playlistUrl error=${e.message}")
            }
        }
    }

    private fun formatNotifTitle(currentTrack: Int, totalTracks: Int, songTitle: String): String {
        return if (totalTracks > 1) {
            "Descargando ($currentTrack/$totalTracks): $songTitle"
        } else {
            "Descargando: $songTitle"
        }
    }

    private suspend fun postForegroundOrNotify(
        alreadyForeground: Boolean,
        title: String,
        subtitle: String,
        progress: Int,
        indeterminate: Boolean
    ): Boolean {
        if (!alreadyForeground) {
            try {
                val fgInfo = createForegroundInfo(title, subtitle, progress, indeterminate)
                setForeground(fgInfo)
                return true
            } catch (e: Exception) {
                android.util.Log.e("PlaylistDownloadWorker", "Error iniciando Foreground: ${e.message}")
            }
        }
        try {
            notificationManager.notify(
                NOTIFICATION_ID,
                buildProgressNotification(title, subtitle, progress, indeterminate)
            )
        } catch (_: Exception) {}
        return alreadyForeground
    }

    private val coverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun downloadSingleTrackInternal(
        item: DownloadItemEntity,
        resolvedVideoId: String,
        destFolder: File,
        workerJobId: Long,
        currentTrack: Int,
        totalTracks: Int,
        finishedBefore: Int
    ): File? {
        val coverDeferred = coverScope.async {
            CoverArtManager.fetchThumbnailBytes(item.videoUrl, item.thumbnail)
        }
        return try {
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
                    progressSource = null,
                    progressJobId = null
                ) { indeterminate, pctInt ->
                    val overallFloat = ((finishedBefore + (if (indeterminate) 0f else pctInt / 100f)) / totalTracks.toFloat()) * 100f
                    val barIndeterminate = indeterminate && finishedBefore == 0
                    RellyDownloadProgressBus.reportPlaylistProgress(
                        source = RellyDownloadProgressBus.Source.WORKER,
                        jobId = workerJobId,
                        folderName = item.playlistName,
                        currentTrack = currentTrack,
                        totalTracks = totalTracks,
                        overallPercentFloat = overallFloat,
                        indeterminate = barIndeterminate
                    )

                    val now = android.os.SystemClock.elapsedRealtime()
                    val stateChanged = lastNotifIndeterminate != indeterminate
                    val shouldNotify = stateChanged || pctInt >= 100 || (pctInt > lastNotifPct && now - lastNotifElapsed >= 250L)
                    if (shouldNotify) {
                        lastNotifElapsed = now
                        lastNotifIndeterminate = indeterminate
                        lastNotifPct = pctInt
                        val overallInt = overallFloat.toInt().coerceIn(0, 100)
                        val subtitle = when {
                            indeterminate && totalTracks > 1 ->
                                "Preparando · Total ${overallInt}% • ${item.playlistName}"
                            indeterminate ->
                                "Preparando... • ${item.playlistName}"
                            totalTracks > 1 ->
                                "Tema ${pctInt}% · Total ${overallInt}% • ${item.playlistName}"
                            else ->
                                "Descargando... ${pctInt}% • ${item.playlistName}"
                        }
                        try {
                            notificationManager.notify(
                                NOTIFICATION_ID,
                                buildProgressNotification(
                                    title = formatNotifTitle(currentTrack, totalTracks, item.title),
                                    subtitle = subtitle,
                                    progress = if (totalTracks > 1) overallInt else pctInt,
                                    indeterminate = barIndeterminate
                                )
                            )
                        } catch (_: Exception) {}
                    }
                }
            }

            val createdOrUpdatedFile = result.audioFile?.takeIf { MusicRepository.isValidAudioDiskFile(it) }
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

            createdOrUpdatedFile
        } catch (e: Exception) {
            coverDeferred.cancel()
            logRellyDl(
                "TRACK_ERROR [PlaylistWorker#${item.id}] track=$currentTrack/$totalTracks " +
                    "videoId=$resolvedVideoId title=${item.title} error=${e.message?.lineSequence()?.firstOrNull()}"
            )
            android.util.Log.e("PlaylistDownloadWorker", "Error descargando ${item.title}: ${e.message}", e)
            null
        }
    }

    private class FolderDiskIndex(private val folder: File) {
        private val videoIdToFile = HashMap<String, File>()
        private val nameKeyToFile = HashMap<String, File>()
        private val persistedIds = HashSet<String>()

        fun seedFromDisk() {
            val idFile = File(folder, MusicRepository.DOWNLOADED_IDS_FILE_NAME)
            val idMap = HashMap<String, String>()
            if (idFile.isFile) {
                try {
                    val json = JSONObject(idFile.readText(Charsets.UTF_8))
                    val keys = json.keys()
                    while (keys.hasNext()) {
                        val vid = keys.next()
                        val fname = json.optString(vid, "")
                        if (vid.isNotBlank() && fname.isNotBlank()) {
                            idMap[vid] = fname
                        }
                    }
                } catch (_: Exception) {}
            }

            val filesByName = HashMap<String, File>()
            folder.listFiles()?.forEach { f ->
                if (!MusicRepository.isValidAudioDiskFile(f)) return@forEach
                filesByName[f.name] = f
                indexAudioFile(f)
            }

            for ((vid, fname) in idMap) {
                val matched = filesByName[fname] ?: File(folder, fname).takeIf { MusicRepository.isValidAudioDiskFile(it) }
                if (matched != null) {
                    persistedIds.add(vid)
                    videoIdToFile[vid] = matched
                }
            }
        }

        private fun indexAudioFile(file: File) {
            val base = file.nameWithoutExtension
            if (base.isBlank()) return
            nameKeyToFile.putIfAbsent(base.lowercase(Locale.ROOT), file)
            val norm = MusicRepository.normalizeMatchKey(base)
            if (norm.length >= 3) {
                nameKeyToFile.putIfAbsent(norm, file)
            }
        }

        fun findExisting(videoId: String, title: String?): File? {
            val cleanId = videoId.trim()
            if (cleanId.isNotEmpty()) {
                videoIdToFile[cleanId]?.let { return it }
                nameKeyToFile["audio_${cleanId.lowercase(Locale.ROOT)}"]?.let { return it }
            }

            val cleanTitle = title.orEmpty().trim()
            val safeHint = if (cleanTitle.isNotEmpty() || cleanId.isNotEmpty()) {
                FastAudioDownloadEngine.sanitizeTrackFilename(cleanTitle, cleanId)
            } else ""
            if (safeHint.isNotEmpty()) {
                nameKeyToFile[safeHint.lowercase(Locale.ROOT)]?.let { return it }
                val normHint = MusicRepository.normalizeMatchKey(safeHint)
                if (normHint.length >= 3) {
                    nameKeyToFile[normHint]?.let { return it }
                }
            }

            if (cleanTitle.isNotEmpty()) {
                val normTitle = MusicRepository.normalizeMatchKey(cleanTitle)
                if (normTitle.length >= 3) {
                    nameKeyToFile[normTitle]?.let { return it }
                }
            }

            if (cleanId.length == 11) {
                for (candidate in nameKeyToFile.values) {
                    if (candidate.nameWithoutExtension.contains(cleanId)) {
                        videoIdToFile[cleanId] = candidate
                        return candidate
                    }
                }
            }
            return null
        }

        /** Devuelve true si hace falta persistir `.downloaded_ids.json` para este videoId. */
        fun record(videoId: String, file: File): Boolean {
            indexAudioFile(file)
            val cleanId = videoId.trim()
            if (cleanId.isEmpty()) return false
            videoIdToFile[cleanId] = file
            return persistedIds.add(cleanId)
        }
    }

    private fun buildFolderDiskIndex(destFolder: File): FolderDiskIndex {
        return FolderDiskIndex(destFolder).apply { seedFromDisk() }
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

    private fun showCompletedNotification(completedCount: Int, failedCount: Int) {
        val total = completedCount + failedCount
        val summary = when {
            total <= 0 -> "Todas las pistas pendientes han sido procesadas con éxito."
            failedCount > 0 -> "Se descargaron $completedCount de $total canciones ($failedCount omitidas)."
            else -> "Se descargaron $completedCount de $total canciones con éxito."
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle("Descarga de Playlist finalizada")
            .setContentText(summary)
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
