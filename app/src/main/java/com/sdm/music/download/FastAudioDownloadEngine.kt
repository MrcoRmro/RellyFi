package com.sdm.music

import android.content.Context
import android.os.SystemClock
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class DownloadRoute {
    FAST_CACHE_HTTP,
    FAST_INNERTUBE_HTTP,
    WARM_YTDLP_FAST,
    WARM_YTDLP_FALLBACK
}

data class CachedAudioStream(
    val videoId: String,
    val directUrl: String,
    val title: String,
    val ext: String,
    val contentLength: Long,
    val userAgent: String,
    val headers: Map<String, String> = emptyMap(),
    val sourceClient: String,
    val resolvedAtElapsedMs: Long = SystemClock.elapsedRealtime()
) {
    val isHlsManifest: Boolean
        get() = directUrl.contains(".m3u8", ignoreCase = true) ||
            directUrl.contains("manifest.googlevideo.com", ignoreCase = true)
}

data class FastDownloadResult(
    val audioFile: File?,
    val route: DownloadRoute,
    val firstProgressMs: Long,
    val totalMs: Long
)

/**
 * Caché en memoria compartida de URLs directas de audio (TTL = 20 min) entre reproducción en streaming,
 * precargas y descargas directas por HTTP nativo.
 */
object FastAudioStreamCache {
    private const val TTL_MS = 20L * 60L * 1000L
    private const val MAX_ENTRIES = 250
    private val YT_VIDEO_ID_REGEX = Regex("""(?:v=|youtu\.be/|shorts/|embed/)([a-zA-Z0-9_-]{11})""")
    private val cache = ConcurrentHashMap<String, CachedAudioStream>()

    fun extractVideoId(rawUrlOrId: String?): String {
        val raw = rawUrlOrId?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        if (raw.length == 11 && raw.all { it.isLetterOrDigit() || it == '_' || it == '-' }) {
            return raw
        }
        return YT_VIDEO_ID_REGEX.find(raw)?.groupValues?.getOrNull(1).orEmpty()
    }

    fun cacheKey(urlOrId: String): String {
        val vid = extractVideoId(urlOrId)
        return vid.ifBlank { urlOrId.trim() }
    }

    fun put(urlOrId: String, entry: CachedAudioStream) {
        val key = cacheKey(urlOrId)
        if (key.isBlank() || !entry.directUrl.startsWith("http")) return
        if (cache.size >= MAX_ENTRIES) {
            val now = SystemClock.elapsedRealtime()
            val expiredKeys = cache.entries
                .filter { (now - it.value.resolvedAtElapsedMs) >= TTL_MS }
                .map { it.key }
            expiredKeys.forEach { cache.remove(it) }
            if (cache.size >= MAX_ENTRIES) {
                cache.clear()
            }
        }
        cache[key] = entry
    }

    fun getIfValid(urlOrId: String): CachedAudioStream? {
        val key = cacheKey(urlOrId)
        if (key.isBlank()) return null
        val entry = cache[key] ?: return null
        val ageMs = SystemClock.elapsedRealtime() - entry.resolvedAtElapsedMs
        if (ageMs >= TTL_MS || !entry.directUrl.startsWith("http")) {
            cache.remove(key, entry)
            return null
        }
        return entry
    }

    fun invalidate(urlOrId: String) {
        val key = cacheKey(urlOrId)
        if (key.isNotBlank()) cache.remove(key)
    }
}

/**
 * Motor rápido de resolución y descarga de audio sin invocar libqjs.so (QuickJS) cuando no es necesario:
 *  1. FAST_CACHE_HTTP     : descarga nativa por OkHttp usando URL ya cacheada en memoria.
 *  2. FAST_INNERTUBE_HTTP : resuelve formato de audio en Kotlin via InnerTube IOS_PRODUCER (~300 ms) y descarga por HTTP nativo en chunks.
 *  3. WARM_YTDLP_FAST     : fallback sin JS en YtDlpWarmEngine (`ios_producer,visionos,android_vr` + `player_skip=webpage,configs,js` + `--no-js-runtimes`).
 *  4. WARM_YTDLP_FALLBACK : fallback completo actual (`tv,mweb,web` + QuickJS en YtDlpWarmEngine).
 */
object FastAudioDownloadEngine {
    private const val IOS_PRODUCER_CLIENT_NAME = "IOS_PRODUCER"
    private const val IOS_PRODUCER_CLIENT_ID = "92"
    private const val IOS_PRODUCER_CLIENT_VERSION = "0.147.945"
    private const val IOS_PRODUCER_USER_AGENT =
        "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

    private const val SMALL_FILE_THRESHOLD_BYTES = 4L * 1024L * 1024L
    private const val SMALL_CHUNK_BYTES = 512 * 1024L
    private const val LARGE_CHUNK_BYTES = 1024 * 1024L
    private const val IO_BUFFER_BYTES = 64 * 1024
    private const val PROGRESS_EMIT_INTERVAL_MS = 120L

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val CLEN_QUERY_REGEX = Regex("""[?&]clen=(\d+)""")
    private val RANGE_QUERY_REGEX = Regex("""([?&])range=[^&]*""")
    private val CONTENT_RANGE_TOTAL_REGEX = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE)
    private val VALID_AUDIO_EXTS = setOf("mp4", "m4a", "mp3", "webm", "opus", "ogg")

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Resuelve por InnerTube IOS_PRODUCER en Kotlin (~250-400 ms, sin QuickJS ni Python).
     * Devuelve null si el video requiere login/edad o no trae URL directa no cifrada.
     */
    suspend fun resolveViaInnerTubeFast(videoIdOrUrl: String): CachedAudioStream? = withContext(Dispatchers.IO) {
        val vid = FastAudioStreamCache.extractVideoId(videoIdOrUrl)
        if (vid.isBlank()) return@withContext null

        try {
            val payload = JSONObject()
                .put("videoId", vid)
                .put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject()
                            .put("clientName", IOS_PRODUCER_CLIENT_NAME)
                            .put("clientVersion", IOS_PRODUCER_CLIENT_VERSION)
                            .put("deviceMake", "Apple")
                            .put("deviceModel", "iPhone16,2")
                            .put("osName", "iPhone")
                            .put("osVersion", "18.3.2.22D82")
                            .put("hl", "es-419")
                    )
                )
                .put("contentCheckOk", true)
                .put("racyCheckOk", true)

            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                .header("User-Agent", IOS_PRODUCER_USER_AGENT)
                .header("X-YouTube-Client-Name", IOS_PRODUCER_CLIENT_ID)
                .header("X-YouTube-Client-Version", IOS_PRODUCER_CLIENT_VERSION)
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()

            val bodyText = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                resp.body?.string().orEmpty()
            }
            if (bodyText.isBlank()) return@withContext null

            val root = JSONObject(bodyText)
            val status = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
            if (!status.equals("OK", ignoreCase = true)) {
                return@withContext null
            }

            val title = root.optJSONObject("videoDetails")?.optString("title").orEmpty().trim()
            val adaptive = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: return@withContext null

            var bestUrl = ""
            var bestExt = "m4a"
            var bestClen = -1L
            var bestScore = Long.MIN_VALUE

            for (i in 0 until adaptive.length()) {
                val fmt = adaptive.optJSONObject(i) ?: continue
                if (fmt.has("drmFamilies") || fmt.has("signatureCipher") || fmt.has("cipher")) continue

                val mime = fmt.optString("mimeType").lowercase(Locale.ROOT)
                if (!mime.startsWith("audio/")) continue

                val directUrl = fmt.optString("url").trim()
                if (!directUrl.startsWith("http://") && !directUrl.startsWith("https://")) continue

                val isMp4 = mime.startsWith("audio/mp4")
                val isWebm = mime.startsWith("audio/webm")
                val ext = when {
                    isMp4 -> "m4a"
                    isWebm -> "webm"
                    else -> "m4a"
                }

                val audioTrack = fmt.optJSONObject("audioTrack")
                val isDefaultAudio = audioTrack == null ||
                    audioTrack.optBoolean("audioIsDefault", false) ||
                    audioTrack.optString("displayName").contains("original", ignoreCase = true)
                val isDrc = fmt.optBoolean("isDrc", false)
                val bitrate = fmt.optLong("averageBitrate", fmt.optLong("bitrate", 0L))

                var score = 0L
                if (isMp4) score += 10_000_000L
                if (isDefaultAudio) score += 5_000_000L
                if (!isDrc) score += 1_000_000L
                score += bitrate.coerceAtMost(999_999L)

                if (score > bestScore) {
                    bestScore = score
                    bestUrl = directUrl
                    bestExt = ext
                    bestClen = fmt.optString("contentLength").toLongOrNull()
                        ?: extractContentLengthFromUrl(directUrl)
                }
            }

            if (bestUrl.isBlank()) return@withContext null

            CachedAudioStream(
                videoId = vid,
                directUrl = bestUrl,
                title = title,
                ext = bestExt,
                contentLength = bestClen,
                userAgent = IOS_PRODUCER_USER_AGENT,
                sourceClient = IOS_PRODUCER_CLIENT_NAME
            ).also { cached ->
                FastAudioStreamCache.put(vid, cached)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Resuelve una URL directa de audio para reproducción en streaming o caché volátil:
     * caché -> InnerTube IOS_PRODUCER -> yt-dlp warm rápido (sin JS) -> yt-dlp warm fallback (tv,mweb,web).
     */
    suspend fun resolveStreamForPlayback(
        context: Context,
        ytUrl: String,
        tag: String = "ResolveAudioUrl",
        titleHint: String? = null
    ): CachedAudioStream? = withContext(Dispatchers.IO) {
        val vid = FastAudioStreamCache.extractVideoId(ytUrl)
        val startMs = SystemClock.elapsedRealtime()

        if (vid.isNotBlank()) {
            FastAudioStreamCache.getIfValid(vid)?.let { hit ->
                logRellyDl(
                    "FINISH_OK [$tag] +${SystemClock.elapsedRealtime() - startMs}ms " +
                        "route=${DownloadRoute.FAST_CACHE_HTTP.name} resolved=true url=$ytUrl"
                )
                return@withContext hit
            }
        }

        val innerTubeHit = resolveViaInnerTubeFast(ytUrl)
        if (innerTubeHit != null) {
            logRellyDl(
                "FINISH_OK [$tag] +${SystemClock.elapsedRealtime() - startMs}ms " +
                    "route=${DownloadRoute.FAST_INNERTUBE_HTTP.name} resolved=true clen=${innerTubeHit.contentLength} url=$ytUrl"
            )
            return@withContext innerTubeHit
        }

        val fastUrl = tryResolveUrlWithWarmYtDlp(
            context = context,
            ytUrl = ytUrl,
            tag = tag,
            noJsFast = true
        )
        if (!fastUrl.isNullOrBlank()) {
            val cached = buildCachedEntryFromYtDlpUrl(
                vid = vid.ifBlank { ytUrl },
                directUrl = fastUrl,
                title = titleHint.orEmpty(),
                sourceClient = DownloadRoute.WARM_YTDLP_FAST.name
            )
            FastAudioStreamCache.put(ytUrl, cached)
            logRellyDl(
                "FINISH_OK [$tag] +${SystemClock.elapsedRealtime() - startMs}ms " +
                    "route=${DownloadRoute.WARM_YTDLP_FAST.name} resolved=true url=$ytUrl"
            )
            return@withContext cached
        }

        val fallbackUrl = tryResolveUrlWithWarmYtDlp(
            context = context,
            ytUrl = ytUrl,
            tag = tag,
            noJsFast = false
        )
        if (!fallbackUrl.isNullOrBlank()) {
            val cached = buildCachedEntryFromYtDlpUrl(
                vid = vid.ifBlank { ytUrl },
                directUrl = fallbackUrl,
                title = titleHint.orEmpty(),
                sourceClient = DownloadRoute.WARM_YTDLP_FALLBACK.name
            )
            FastAudioStreamCache.put(ytUrl, cached)
            logRellyDl(
                "FINISH_OK [$tag] +${SystemClock.elapsedRealtime() - startMs}ms " +
                    "route=${DownloadRoute.WARM_YTDLP_FALLBACK.name} resolved=true url=$ytUrl"
            )
            return@withContext cached
        }

        logRellyDl(
            "FINISH_ERROR [$tag] +${SystemClock.elapsedRealtime() - startMs}ms " +
                "route=${DownloadRoute.WARM_YTDLP_FALLBACK.name} resolved=false url=$ytUrl"
        )
        null
    }

    private suspend fun tryResolveUrlWithWarmYtDlp(
        context: Context,
        ytUrl: String,
        tag: String,
        noJsFast: Boolean
    ): String? {
        return try {
            val req = YoutubeDLRequest(ytUrl).apply {
                if (noJsFast) {
                    applyFastNoJsStreamOptions(context)
                } else {
                    applySensitiveBypass(context)
                }
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("-f", "bestaudio[ext=m4a]/bestaudio/best")
                addOption("--get-url")
            }
            val (resp, _) = YtDlpWarmEngine.execute(context = context, request = req, tag = tag)
            resp.out.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Descarga completa en 4 niveles con medición clara en RellyFiDL (`START` -> `FIRST_PROGRESS` -> `FINISH_OK`):
     *  1. FAST_CACHE_HTTP
     *  2. FAST_INNERTUBE_HTTP
     *  3. WARM_YTDLP_FAST (sin JS / QuickJS)
     *  4. WARM_YTDLP_FALLBACK (`tv,mweb,web` + QuickJS)
     */
    suspend fun downloadAudioTrack(
        context: Context,
        url: String,
        destFolder: File,
        tag: String,
        folderName: String,
        titleHint: String? = null,
        progressSource: RellyDownloadProgressBus.Source? = null,
        progressJobId: Long? = null,
        onNormalizedProgress: ((indeterminate: Boolean, percentInt: Int) -> Unit)? = null
    ): FastDownloadResult {
        val startElapsed = SystemClock.elapsedRealtime()
        val videoId = FastAudioStreamCache.extractVideoId(url)
        val beforeFiles = destFolder.listFiles()?.associate { it.name to Pair(it.lastModified(), it.length()) }.orEmpty()

        val cachedHit = if (videoId.isNotBlank()) FastAudioStreamCache.getIfValid(videoId) else null
        logRellyDl(
            "START [$tag] +0ms videoId=$videoId folder=$folderName cacheHit=${cachedHit != null} url=$url"
        )

        if (progressSource != null && progressJobId != null) {
            RellyDownloadProgressBus.resetJobForCurrentExecution(progressSource, progressJobId, folderName)
        }
        onNormalizedProgress?.invoke(true, 0)

        // 1. FAST_CACHE_HTTP
        if (cachedHit != null && !cachedHit.isHlsManifest) {
            val cacheOutcome = downloadCachedStreamNative(
                cached = cachedHit,
                destFolder = destFolder,
                url = url,
                tag = tag,
                folderName = folderName,
                titleHint = titleHint,
                route = DownloadRoute.FAST_CACHE_HTTP,
                startElapsed = startElapsed,
                progressSource = progressSource,
                progressJobId = progressJobId,
                onNormalizedProgress = onNormalizedProgress
            )
            if (cacheOutcome != null) {
                return cacheOutcome
            }
            if (videoId.isNotBlank()) FastAudioStreamCache.invalidate(videoId)
            logRellyDl(
                "ROUTE_FALLBACK [$tag] +${SystemClock.elapsedRealtime() - startElapsed}ms " +
                    "from=${DownloadRoute.FAST_CACHE_HTTP.name} to=${DownloadRoute.FAST_INNERTUBE_HTTP.name} url=$url"
            )
        }

        // 2. FAST_INNERTUBE_HTTP (IOS_PRODUCER directo en Kotlin, sin Python ni QuickJS)
        val tInnerStart = SystemClock.elapsedRealtime()
        val innerTubeResolved = resolveViaInnerTubeFast(url)
        if (innerTubeResolved != null && !innerTubeResolved.isHlsManifest) {
            val resolveMs = SystemClock.elapsedRealtime() - tInnerStart
            logRellyDl(
                "ROUTE [$tag] +${SystemClock.elapsedRealtime() - startElapsed}ms " +
                    "route=${DownloadRoute.FAST_INNERTUBE_HTTP.name} resolveMs=${resolveMs}ms " +
                    "clen=${innerTubeResolved.contentLength} ext=${innerTubeResolved.ext} url=$url"
            )
            val innerOutcome = downloadCachedStreamNative(
                cached = innerTubeResolved,
                destFolder = destFolder,
                url = url,
                tag = tag,
                folderName = folderName,
                titleHint = titleHint,
                route = DownloadRoute.FAST_INNERTUBE_HTTP,
                startElapsed = startElapsed,
                progressSource = progressSource,
                progressJobId = progressJobId,
                onNormalizedProgress = onNormalizedProgress
            )
            if (innerOutcome != null) {
                return innerOutcome
            }
            if (videoId.isNotBlank()) FastAudioStreamCache.invalidate(videoId)
        } else {
            logRellyDl(
                "ROUTE_SKIP [$tag] +${SystemClock.elapsedRealtime() - startElapsed}ms " +
                    "route=${DownloadRoute.FAST_INNERTUBE_HTTP.name} reason=unresolved url=$url"
            )
        }

        // 3. WARM_YTDLP_FAST (clientes rápidos sin JS ni QuickJS en YtDlpWarmEngine)
        val outputTemplate = File(destFolder, "%(title)s.%(ext)s").absolutePath
        var resolvedOutputFile: File? = null
        try {
            val fastReq = YoutubeDLRequest(url).applyFastNoJsAudioDownloadOptions(context, outputTemplate)
            var fastFirstProgressMs = -1L
            logRellyDl(
                "ROUTE [$tag] +${SystemClock.elapsedRealtime() - startElapsed}ms " +
                    "route=${DownloadRoute.WARM_YTDLP_FAST.name} url=$url"
            )
            executeYtDlpTrackedDownload(
                request = fastReq,
                tag = tag,
                url = url,
                folderName = folderName,
                routeName = DownloadRoute.WARM_YTDLP_FAST.name,
                overallStartElapsed = startElapsed,
                progressSource = progressSource,
                progressJobId = progressJobId,
                onResolvedOutputFile = { candidate -> resolvedOutputFile = candidate },
                onNormalizedProgress = { indet, pct ->
                    if (!indet && fastFirstProgressMs < 0L) {
                        fastFirstProgressMs = SystemClock.elapsedRealtime() - startElapsed
                    }
                    onNormalizedProgress?.invoke(indet, pct)
                }
            )
            val targetAudio = resolveOutputAudioFile(destFolder, resolvedOutputFile, beforeFiles)
            if (targetAudio != null) {
                val totalMs = SystemClock.elapsedRealtime() - startElapsed
                return FastDownloadResult(
                    audioFile = targetAudio,
                    route = DownloadRoute.WARM_YTDLP_FAST,
                    firstProgressMs = fastFirstProgressMs,
                    totalMs = totalMs
                )
            }
        } catch (e: Exception) {
            logRellyDl(
                "ROUTE_FALLBACK [$tag] +${SystemClock.elapsedRealtime() - startElapsed}ms " +
                    "from=${DownloadRoute.WARM_YTDLP_FAST.name} to=${DownloadRoute.WARM_YTDLP_FALLBACK.name} " +
                    "error=${e.message?.lineSequence()?.firstOrNull()}"
            )
        }

        // 4. WARM_YTDLP_FALLBACK (tv,mweb,web + QuickJS)
        resolvedOutputFile = null
        var fbFirstProgressMs = -1L
        val fallbackReq = YoutubeDLRequest(url).applyFastAudioDownloadOptions(context, outputTemplate)
        logRellyDl(
            "ROUTE [$tag] +${SystemClock.elapsedRealtime() - startElapsed}ms " +
                "route=${DownloadRoute.WARM_YTDLP_FALLBACK.name} url=$url"
        )
        executeYtDlpTrackedDownload(
            request = fallbackReq,
            tag = tag,
            url = url,
            folderName = folderName,
            routeName = DownloadRoute.WARM_YTDLP_FALLBACK.name,
            overallStartElapsed = startElapsed,
            progressSource = progressSource,
            progressJobId = progressJobId,
            onResolvedOutputFile = { candidate -> resolvedOutputFile = candidate },
            onNormalizedProgress = { indet, pct ->
                if (!indet && fbFirstProgressMs < 0L) {
                    fbFirstProgressMs = SystemClock.elapsedRealtime() - startElapsed
                }
                onNormalizedProgress?.invoke(indet, pct)
            }
        )
        val targetAudio = resolveOutputAudioFile(destFolder, resolvedOutputFile, beforeFiles)
        val totalMs = SystemClock.elapsedRealtime() - startElapsed
        return FastDownloadResult(
            audioFile = targetAudio,
            route = DownloadRoute.WARM_YTDLP_FALLBACK,
            firstProgressMs = fbFirstProgressMs,
            totalMs = totalMs
        )
    }

    /**
     * Descarga un archivo por HTTP nativo directamente a `destFile` (usado también por VolatileRecommendationCache).
     */
    fun downloadDirectHttpToFile(
        cached: CachedAudioStream,
        destFile: File,
        onBytesProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): Boolean {
        if (cached.isHlsManifest || !cached.directUrl.startsWith("http")) return false
        destFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        if (partFile.exists()) partFile.delete()

        val totalBytes = if (cached.contentLength > 0L) {
            cached.contentLength
        } else {
            extractContentLengthFromUrl(cached.directUrl)
        }

        return try {
            val ok = if (totalBytes > 0L) {
                downloadChunked(cached, partFile, totalBytes, onBytesProgress)
            } else {
                downloadSingleStream(cached, partFile, onBytesProgress)
            }

            if (!ok || !partFile.isFile || partFile.length() <= 0L) {
                partFile.delete()
                return false
            }
            if (totalBytes > 0L && partFile.length() != totalBytes) {
                partFile.delete()
                return false
            }

            if (destFile.exists()) destFile.delete()
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }
            destFile.isFile && destFile.length() > 0L
        } catch (_: Exception) {
            try { partFile.delete() } catch (_: Exception) {}
            false
        }
    }

    private fun downloadCachedStreamNative(
        cached: CachedAudioStream,
        destFolder: File,
        url: String,
        tag: String,
        folderName: String,
        titleHint: String?,
        route: DownloadRoute,
        startElapsed: Long,
        progressSource: RellyDownloadProgressBus.Source?,
        progressJobId: Long?,
        onNormalizedProgress: ((indeterminate: Boolean, percentInt: Int) -> Unit)?
    ): FastDownloadResult? {
        val chosenTitle = cached.title.ifBlank { titleHint.orEmpty() }
        val safeTitle = sanitizeTrackFilename(chosenTitle, cached.videoId)
        val ext = cached.ext.ifBlank { "m4a" }
        val finalFile = File(destFolder, "$safeTitle.$ext")
        val expectedBytes = if (cached.contentLength > 0L) {
            cached.contentLength
        } else {
            extractContentLengthFromUrl(cached.directUrl)
        }

        if (finalFile.isFile && finalFile.length() > 0L && (expectedBytes <= 0L || finalFile.length() == expectedBytes)) {
            finalFile.setLastModified(System.currentTimeMillis())
            val firstMs = SystemClock.elapsedRealtime() - startElapsed
            logRellyDl(
                "FIRST_PROGRESS [$tag] +${firstMs}ms route=${route.name} progress=100.0% alreadyDownloaded=true url=$url"
            )
            if (progressSource != null && progressJobId != null) {
                RellyDownloadProgressBus.reportDeterminate(progressSource, progressJobId, folderName, 100f)
            }
            onNormalizedProgress?.invoke(false, 100)
            val totalMs = SystemClock.elapsedRealtime() - startElapsed
            logRellyDl(
                "FINISH_OK [$tag] +${totalMs}ms route=${route.name} firstProgressAt=${firstMs}ms " +
                    "maxProgress=100.0% size=${finalFile.length()} file=${finalFile.name} url=$url"
            )
            return FastDownloadResult(finalFile, route, firstMs, totalMs)
        }

        var firstProgressMs = -1L
        var lastEmitElapsed = 0L
        var lastEmitPct = -1
        var maxPct = 0f

        val ok = downloadDirectHttpToFile(cached, finalFile) { downloaded, total ->
            val now = SystemClock.elapsedRealtime()
            val pctFloat = if (total > 0L) {
                ((downloaded.toDouble() / total.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f)
            } else {
                -1f
            }
            if (pctFloat < 0f) return@downloadDirectHttpToFile

            if (firstProgressMs < 0L) {
                firstProgressMs = now - startElapsed
                logRellyDl(
                    "FIRST_PROGRESS [$tag] +${firstProgressMs}ms route=${route.name} " +
                        "progress=${String.format(Locale.US, "%.1f", pctFloat)}% bytes=$downloaded/$total url=$url"
                )
            }

            if (pctFloat > maxPct) maxPct = pctFloat
            val pctInt = maxPct.toInt().coerceIn(0, 100)
            val isFirst = lastEmitPct < 0
            val reachedHundred = pctInt >= 100 && lastEmitPct < 100
            val throttleReady = (now - lastEmitElapsed) >= PROGRESS_EMIT_INTERVAL_MS && pctInt > lastEmitPct

            if (isFirst || reachedHundred || throttleReady) {
                lastEmitElapsed = now
                lastEmitPct = pctInt
                if (progressSource != null && progressJobId != null) {
                    RellyDownloadProgressBus.reportDeterminate(progressSource, progressJobId, folderName, maxPct)
                }
                onNormalizedProgress?.invoke(false, pctInt)
            }
        }

        if (!ok || !finalFile.isFile || finalFile.length() <= 0L) {
            return null
        }

        if (lastEmitPct < 100) {
            if (firstProgressMs < 0L) {
                firstProgressMs = SystemClock.elapsedRealtime() - startElapsed
            }
            if (progressSource != null && progressJobId != null) {
                RellyDownloadProgressBus.reportDeterminate(progressSource, progressJobId, folderName, 100f)
            }
            onNormalizedProgress?.invoke(false, 100)
        }

        val totalMs = SystemClock.elapsedRealtime() - startElapsed
        logRellyDl(
            "FINISH_OK [$tag] +${totalMs}ms route=${route.name} firstProgressAt=${firstProgressMs}ms " +
                "maxProgress=100.0% size=${finalFile.length()} file=${finalFile.name} url=$url"
        )
        return FastDownloadResult(finalFile, route, firstProgressMs, totalMs)
    }

    private fun downloadChunked(
        cached: CachedAudioStream,
        partFile: File,
        totalBytes: Long,
        onBytesProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)?
    ): Boolean {
        val chunkSize = if (totalBytes <= SMALL_FILE_THRESHOLD_BYTES) SMALL_CHUNK_BYTES else LARGE_CHUNK_BYTES
        val buf = ByteArray(IO_BUFFER_BYTES)
        var downloaded = 0L

        BufferedOutputStream(FileOutputStream(partFile, false), IO_BUFFER_BYTES).use { out ->
            while (downloaded < totalBytes) {
                val end = minOf(downloaded + chunkSize - 1L, totalBytes - 1L)
                val chunkUrl = appendOrReplaceRangeQuery(cached.directUrl, downloaded, end)
                val reqBuilder = Request.Builder()
                    .url(chunkUrl)
                    .header("User-Agent", cached.userAgent)
                cached.headers.forEach { (k, v) ->
                    if (!k.equals("Range", ignoreCase = true) && !k.equals("User-Agent", ignoreCase = true)) {
                        reqBuilder.header(k, v)
                    }
                }

                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return false
                    }
                    val stream = resp.body?.byteStream() ?: return false
                    var chunkReceived = 0L
                    while (true) {
                        val read = stream.read(buf)
                        if (read < 0) break
                        if (read > 0) {
                            out.write(buf, 0, read)
                            downloaded += read
                            chunkReceived += read
                            onBytesProgress?.invoke(downloaded, totalBytes)
                        }
                    }
                    if (chunkReceived <= 0L) return false
                }
            }
            out.flush()
        }
        return downloaded == totalBytes
    }

    private fun downloadSingleStream(
        cached: CachedAudioStream,
        partFile: File,
        onBytesProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)?
    ): Boolean {
        val reqBuilder = Request.Builder()
            .url(cached.directUrl)
            .header("User-Agent", cached.userAgent)
            .header("Range", "bytes=0-")
        cached.headers.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true) && !k.equals("User-Agent", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }

        val buf = ByteArray(IO_BUFFER_BYTES)
        var downloaded = 0L
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return false
            val body = resp.body ?: return false
            val contentRangeTotal = resp.header("Content-Range")
                ?.let { CONTENT_RANGE_TOTAL_REGEX.find(it)?.groupValues?.getOrNull(1)?.toLongOrNull() }
            val totalBytes = contentRangeTotal ?: body.contentLength().takeIf { it > 0L } ?: -1L

            BufferedOutputStream(FileOutputStream(partFile, false), IO_BUFFER_BYTES).use { out ->
                body.byteStream().use { stream ->
                    while (true) {
                        val read = stream.read(buf)
                        if (read < 0) break
                        if (read > 0) {
                            out.write(buf, 0, read)
                            downloaded += read
                            onBytesProgress?.invoke(downloaded, totalBytes)
                        }
                    }
                }
                out.flush()
            }
        }
        return downloaded > 0L
    }

    private fun resolveOutputAudioFile(
        destFolder: File,
        resolvedOutputFile: File?,
        beforeFiles: Map<String, Pair<Long, Long>>
    ): File? {
        return resolvedOutputFile?.takeIf { it.isFile && it.length() > 0L && it.extension.lowercase(Locale.ROOT) in VALID_AUDIO_EXTS }
            ?: destFolder.listFiles()?.filter { f ->
                if (!f.isFile || f.length() <= 0L || f.extension.lowercase(Locale.ROOT) !in VALID_AUDIO_EXTS) return@filter false
                val prev = beforeFiles[f.name]
                prev == null || prev.first != f.lastModified() || prev.second != f.length()
            }?.maxByOrNull { it.lastModified() }
    }

    private fun buildCachedEntryFromYtDlpUrl(
        vid: String,
        directUrl: String,
        title: String,
        sourceClient: String
    ): CachedAudioStream {
        val ext = when {
            directUrl.contains("mime=audio%2Fwebm", ignoreCase = true) ||
                directUrl.contains("mime=audio/webm", ignoreCase = true) -> "webm"
            else -> "m4a"
        }
        val ua = if (directUrl.contains("c=IOS_PRODUCER")) {
            IOS_PRODUCER_USER_AGENT
        } else {
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"
        }
        return CachedAudioStream(
            videoId = vid,
            directUrl = directUrl,
            title = title,
            ext = ext,
            contentLength = extractContentLengthFromUrl(directUrl),
            userAgent = ua,
            sourceClient = sourceClient
        )
    }

    fun extractContentLengthFromUrl(url: String): Long {
        return CLEN_QUERY_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: -1L
    }

    private fun appendOrReplaceRangeQuery(url: String, start: Long, end: Long): String {
        val rangeVal = "range=$start-$end"
        return if (RANGE_QUERY_REGEX.containsMatchIn(url)) {
            RANGE_QUERY_REGEX.replaceFirst(url, "$1$rangeVal")
        } else {
            val sep = if ('?' in url) '&' else '?'
            "$url$sep$rangeVal"
        }
    }

    fun sanitizeTrackFilename(rawTitle: String, videoId: String): String {
        val cleaned = rawTitle
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
            .trim('.')
            .trim()
        val capped = if (cleaned.length > 140) cleaned.substring(0, 140).trim() else cleaned
        return capped.ifBlank { "audio_${videoId.ifBlank { System.currentTimeMillis().toString() }}" }
    }
}
