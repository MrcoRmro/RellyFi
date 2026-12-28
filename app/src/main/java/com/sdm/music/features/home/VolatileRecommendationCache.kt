package com.sdm.music

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Caché volátil de audio liviano para las recomendaciones de la Fila 2 de Inicio.
 * Guarda <cacheDir>/volatile_recs/<videoId>.m4a (vía .tmp + renameTo), máx. 2 descargas concurrentes,
 * y borra los archivos de recomendaciones anteriores en cada prefetch().
 *
 * [resolveAudioUrl] debe ser el resolvedor que ya llena streamCache (así, al tocar una tarjeta
 * cuya descarga aún no terminó, la URL pre-resuelta ya está lista para reproducirDesdeYoutube).
 */
class VolatileRecommendationCache(
    context: Context,
    private val scope: CoroutineScope,
    private val resolveAudioUrl: suspend (ytUrl: String) -> String?
) {
    private val dir = File(context.cacheDir, "volatile_recs").apply { mkdirs() }
    private val gate = Semaphore(2)
    private val jobs = ConcurrentHashMap<String, Job>()
    @Volatile private var currentIds: Set<String> = emptySet()

    fun fileFor(videoId: String): File = File(dir, "$videoId.m4a")

    fun getReadyFile(videoId: String): File? =
        fileFor(videoId).takeIf { it.isFile && it.length() > 0L }

    fun isDownloading(videoId: String): Boolean = jobs[videoId]?.isActive == true

    @Synchronized
    fun prefetch(videoIds: List<String>) {
        val keep = videoIds.filter { it.isNotBlank() }.toSet()
        currentIds = keep

        // Cancelar y limpiar lo que ya no pertenece al set actual
        jobs.keys.filter { it !in keep }.forEach { cancel(it) }
        dir.listFiles()?.forEach { f ->
            if (f.name.substringBefore('.') !in keep) f.delete()
        }

        for (id in keep) {
            if (getReadyFile(id) != null || isDownloading(id)) continue
            val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                try { download(id) } finally { jobs.remove(id) }
            }
            jobs[id] = job
            job.start()
        }
    }

    @Synchronized
    fun clearAll() {
        currentIds = emptySet()
        jobs.keys.toList().forEach { cancel(it) }
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun procId(id: String) = "volrec_$id"

    private fun cancel(id: String) {
        jobs.remove(id)?.cancel()
        try { YoutubeDL.getInstance().destroyProcessById(procId(id)) } catch (_: Exception) {}
    }

    private suspend fun download(id: String) {
        val out = fileFor(id)
        val tmp = File(dir, "$id.tmp")
        YtDlpConcurrencyGuard.secondaryBackground {
            if (getReadyFile(id) != null || id !in currentIds) return@secondaryBackground
            YtDlpConcurrencyGuard.awaitDownloadsIdle()
            if (id !in currentIds) return@secondaryBackground
            tmp.delete()
            val ytUrl = "https://www.youtube.com/watch?v=$id"
            var ok = false
            try {
                val cachedEntry = FastAudioStreamCache.getIfValid(id)
                    ?: FastAudioDownloadEngine.resolveViaInnerTubeFast(id)
                if (cachedEntry != null && !cachedEntry.isHlsManifest) {
                    ok = FastAudioDownloadEngine.downloadDirectHttpToFile(cachedEntry, tmp)
                }
                if (!ok && id in currentIds && !YtDlpConcurrencyGuard.isDownloadActive()) {
                    val direct = resolveAudioUrl(ytUrl)
                    val resolvedCached = FastAudioStreamCache.getIfValid(id)
                    if (resolvedCached != null && !resolvedCached.isHlsManifest) {
                        ok = FastAudioDownloadEngine.downloadDirectHttpToFile(resolvedCached, tmp)
                    } else if (direct != null) {
                        ok = downloadHttp(direct, tmp)
                    }
                }
                if (!ok && id in currentIds) {
                    YtDlpConcurrencyGuard.awaitDownloadsIdle()
                    if (id in currentIds) {
                        ok = downloadYtDlp(ytUrl, id, tmp)
                    }
                }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (ok && id in currentIds && tmp.length() > 0L) {
                    ok = tmp.renameTo(out)
                } else {
                    ok = false
                }
            } catch (e: CancellationException) {
                tmp.delete()
                throw e
            } catch (_: Exception) {
                ok = false
            }
            if (!ok) tmp.delete()
        }
    }

    private fun downloadHttp(url: String, dest: File): Boolean {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
            }
            if (conn.responseCode !in 200..299) return false
            conn.inputStream.use { input -> dest.outputStream().use { output -> input.copyTo(output) } }
            dest.length() > 0L
        } catch (_: Exception) {
            dest.delete()
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun downloadYtDlp(ytUrl: String, id: String, dest: File): Boolean {
        return try {
            val req = YoutubeDLRequest(ytUrl).applyFastNoJsStreamOptions().apply {
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("--no-part")
                addOption("-f", "bestaudio[ext=m4a]/bestaudio/best")
                addOption("-o", dest.absolutePath)
            }
            YoutubeDL.getInstance().execute(req, procId(id), null)
            dest.isFile && dest.length() > 0L
        } catch (_: Exception) {
            dest.delete()
            false
        }
    }
}
