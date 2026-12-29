package com.sdm.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.CookieManager
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val RELLY_DL_LOG_TAG = "RellyFiDL"
private const val PROGRESS_THROTTLE_MS = 200L
private val DOWNLOAD_PCT_REGEX = Regex("""\[download\]\s+(\d{1,3}(?:\.\d+)?)%""")
private val DOWNLOAD_DEST_REGEX = Regex("""\[download\]\s+Destination:\s+(.+)""")
private val DOWNLOAD_ALREADY_REGEX = Regex("""\[download\]\s+(.+?)\s+has already been downloaded""")

@Volatile
private var cachedAppContext: Context? = null

internal fun resolveCachedAppContext(): Context? = resolveAppContext()

private fun resolveAppContext(): Context? {
    cachedAppContext?.let { return it }
    return try {
        val atClass = Class.forName("android.app.ActivityThread")
        val app = atClass.getMethod("currentApplication").invoke(null) as? Context
        (app?.applicationContext ?: app)?.also { cachedAppContext = it }
    } catch (_: Exception) {
        null
    }
}

fun resolveYtDlpCacheDir(context: Context? = null): File? {
    val ctx = (context?.applicationContext ?: context) ?: resolveAppContext() ?: return null
    cachedAppContext = ctx
    return File(ctx.cacheDir, "yt-dlp").apply {
        if (!exists()) mkdirs()
    }
}

fun YoutubeDLRequest.applySensitiveBypass(context: Context? = null): YoutubeDLRequest {
    // Prioriza clientes tv y mweb para conceder avisos de contenido sensible automaticamente
    if (!hasOption("--extractor-args")) {
        addOption("--extractor-args", "youtube:player_client=tv,mweb,web")
    }
    if (!hasOption("--geo-bypass")) {
        addOption("--geo-bypass")
    }
    if (!hasOption("--no-mtime")) {
        addOption("--no-mtime")
    }

    val ctx = (context?.applicationContext ?: context) ?: resolveAppContext()
    if (ctx != null) {
        cachedAppContext = ctx
        if (!hasOption("--cache-dir")) {
            val cacheDir = File(ctx.cacheDir, "yt-dlp").apply { if (!exists()) mkdirs() }
            addOption("--cache-dir", cacheDir.absolutePath)
        }
        if (!hasOption("--cookies")) {
            val cookieFile = File(ctx.filesDir, "youtube_cookies.txt")
            if (cookieFile.isFile && cookieFile.length() > 0L) {
                addOption("--cookies", cookieFile.absolutePath)
            }
        }
    }
    return this
}

fun YoutubeDLRequest.applyFastNoJsStreamOptions(context: Context? = null): YoutubeDLRequest {
    if (!hasOption("--extractor-args")) {
        addOption("--extractor-args", "youtube:player_client=ios_producer,visionos,android_vr;player_skip=webpage,configs,js")
    }
    if (!hasOption("--no-js-runtimes")) {
        addOption("--no-js-runtimes")
    }
    return applySensitiveBypass(context)
}

fun YoutubeDLRequest.applyFastNoJsAudioDownloadOptions(
    context: Context,
    outputTemplate: String
): YoutubeDLRequest {
    applyFastNoJsStreamOptions(context)
    addOption("--compat-options", "no-youtube-unavailable-videos")
    addOption("--no-playlist")
    addOption("--no-warnings")
    addOption("--newline")
    addOption("--concurrent-fragments", "4")
    addOption("-f", "bestaudio[ext=m4a]/bestaudio/best")
    addOption("-o", outputTemplate)
    return this
}

fun YoutubeDLRequest.applyFastAudioDownloadOptions(
    context: Context,
    outputTemplate: String
): YoutubeDLRequest {
    applySensitiveBypass(context)
    if (!hasOption("--cache-dir")) {
        val cacheDir = File(context.cacheDir, "yt-dlp").apply { if (!exists()) mkdirs() }
        addOption("--cache-dir", cacheDir.absolutePath)
    }
    if (!hasOption("--no-mtime")) {
        addOption("--no-mtime")
    }
    addOption("--compat-options", "no-youtube-unavailable-videos")
    addOption("--no-playlist")
    addOption("--no-warnings")
    addOption("--newline")
    addOption("--concurrent-fragments", "4")
    addOption("-f", "bestaudio[ext=m4a]/bestaudio/best")
    addOption("-o", outputTemplate)
    return this
}

fun saveYoutubeCookiesForYtDlp(context: Context) {
    val rawCookies = CookieManager.getInstance()
        .getCookie("https://www.youtube.com")
        .orEmpty()
    if (rawCookies.isBlank()) return

    val sb = StringBuilder().appendLine("# Netscape HTTP Cookie File")
    rawCookies.split(";").forEach { pair ->
        val idx = pair.indexOf('=')
        if (idx > 0) {
            val name = pair.substring(0, idx).trim()
            val value = pair.substring(idx + 1).trim()
            if (name.isNotEmpty()) {
                sb.append(".youtube.com")
                    .append('\t').append("TRUE")
                    .append('\t').append('/')
                    .append('\t').append("TRUE")
                    .append('\t').append("2147483647")
                    .append('\t').append(name)
                    .append('\t').appendLine(value)
            }
        }
    }
    File(context.filesDir, "youtube_cookies.txt").writeText(sb.toString())
}

fun formatRellyDlTimestamp(): String {
    return SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
}

fun logRellyDl(message: String) {
    Log.d(RELLY_DL_LOG_TAG, "[${formatRellyDlTimestamp()}] $message")
}

data class DownloadBarUiState(
    val visible: Boolean = false,
    val indeterminate: Boolean = false,
    val progressPercent: Int = 0,
    val statusText: String = "",
    val folderName: String = "",
    val currentTrack: Int = 0,
    val totalTracks: Int = 0
)

object RellyDownloadProgressBus {
    enum class Source { SINGLE, WORKER }

    private const val UI_EMIT_THROTTLE_MS = 200L

    private data class SlotState(
        val jobId: Long,
        val ui: DownloadBarUiState
    )

    private data class PendingUpdate(
        val source: Source,
        val jobId: Long,
        val ui: DownloadBarUiState
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val nextJobId = AtomicLong(1L)
    private val activeJobIds = ConcurrentHashMap.newKeySet<Long>()
    private val throttleLock = Any()

    private var lastFlushElapsedMs = 0L
    private var flushScheduled = false
    private var pendingSingleUpdate: PendingUpdate? = null
    private var pendingWorkerUpdate: PendingUpdate? = null
    private var lastEmittedKeyBySource = HashMap<Source, String>()

    // Estructuras mutadas exclusivamente en Main thread
    private val singleQueue = LinkedHashMap<Long, String>()
    private val workerQueue = LinkedHashMap<Long, String>()
    private var singleSlot: SlotState? = null
    private var workerSlot: SlotState? = null

    private val _barState = MutableStateFlow(DownloadBarUiState())
    val barState: StateFlow<DownloadBarUiState> = _barState

    private val flushRunnable = Runnable {
        val toApply = mutableListOf<PendingUpdate>()
        synchronized(throttleLock) {
            flushScheduled = false
            pendingSingleUpdate?.let {
                if (activeJobIds.contains(it.jobId)) toApply.add(it)
            }
            pendingWorkerUpdate?.let {
                if (activeJobIds.contains(it.jobId)) toApply.add(it)
            }
            pendingSingleUpdate = null
            pendingWorkerUpdate = null
            lastFlushElapsedMs = SystemClock.elapsedRealtime()
        }
        if (toApply.isEmpty()) return@Runnable
        var changed = false
        for (upd in toApply) {
            if (!activeJobIds.contains(upd.jobId)) continue
            val currentSlot = slotFor(upd.source)
            if (currentSlot != null && currentSlot.jobId != upd.jobId) continue
            if (upd.ui.indeterminate && currentSlot != null && currentSlot.jobId == upd.jobId && !currentSlot.ui.indeterminate && upd.ui.totalTracks <= 1) {
                continue
            }
            val finalUi = if (!upd.ui.indeterminate && upd.ui.totalTracks <= 1 &&
                currentSlot != null && currentSlot.jobId == upd.jobId && !currentSlot.ui.indeterminate
            ) {
                val mono = maxOf(currentSlot.ui.progressPercent, upd.ui.progressPercent)
                upd.ui.copy(progressPercent = mono, statusText = "Descargando · ${mono}%")
            } else {
                upd.ui
            }
            if (currentSlot?.ui != finalUi) {
                setSlotFor(upd.source, SlotState(upd.jobId, finalUi))
                changed = true
            }
        }
        if (changed) recomputeBarOnMain()
    }

    private fun postMain(block: () -> Unit) {
        mainHandler.post(block)
    }

    private fun queueFor(source: Source): LinkedHashMap<Long, String> =
        if (source == Source.SINGLE) singleQueue else workerQueue

    private fun slotFor(source: Source): SlotState? =
        if (source == Source.SINGLE) singleSlot else workerSlot

    private fun setSlotFor(source: Source, slot: SlotState?) {
        if (source == Source.SINGLE) singleSlot = slot else workerSlot = slot
    }

    private fun recomputeBarOnMain() {
        val chosen = singleSlot?.ui ?: workerSlot?.ui ?: DownloadBarUiState(visible = false)
        if (_barState.value != chosen) {
            _barState.value = chosen
        }
    }

    private fun dispatchThrottledUpdate(
        source: Source,
        jobId: Long,
        ui: DownloadBarUiState,
        immediate: Boolean
    ) {
        val stateKey = "${jobId}|${ui.indeterminate}|${ui.progressPercent}|${ui.currentTrack}|${ui.totalTracks}|${ui.folderName}"
        val now = SystemClock.elapsedRealtime()
        var postNow = false
        synchronized(throttleLock) {
            if (!immediate && lastEmittedKeyBySource[source] == stateKey) return
            lastEmittedKeyBySource[source] = stateKey
            val elapsed = now - lastFlushElapsedMs
            if (immediate || elapsed >= UI_EMIT_THROTTLE_MS) {
                if (source == Source.SINGLE) pendingSingleUpdate = null else pendingWorkerUpdate = null
                lastFlushElapsedMs = now
                postNow = true
            } else {
                val upd = PendingUpdate(source, jobId, ui)
                if (source == Source.SINGLE) pendingSingleUpdate = upd else pendingWorkerUpdate = upd
                if (!flushScheduled) {
                    flushScheduled = true
                    mainHandler.postDelayed(flushRunnable, (UI_EMIT_THROTTLE_MS - elapsed).coerceAtLeast(16L))
                }
            }
        }
        if (!postNow) return
        postMain {
            if (!activeJobIds.contains(jobId)) return@postMain
            val currentSlot = slotFor(source)
            if (currentSlot != null && currentSlot.jobId != jobId) return@postMain
            if (ui.indeterminate && currentSlot != null && currentSlot.jobId == jobId && !currentSlot.ui.indeterminate && ui.totalTracks <= 1) {
                return@postMain
            }
            val finalUi = if (!ui.indeterminate && ui.totalTracks <= 1 &&
                currentSlot != null && currentSlot.jobId == jobId && !currentSlot.ui.indeterminate
            ) {
                val mono = maxOf(currentSlot.ui.progressPercent, ui.progressPercent)
                ui.copy(progressPercent = mono, statusText = "Descargando · ${mono}%")
            } else {
                ui
            }
            if (currentSlot?.ui != finalUi) {
                setSlotFor(source, SlotState(jobId, finalUi))
                recomputeBarOnMain()
            }
        }
    }

    fun beginJob(source: Source, folderName: String): Long {
        val jobId = nextJobId.getAndIncrement()
        activeJobIds.add(jobId)

        postMain {
            if (!activeJobIds.contains(jobId)) return@postMain
            queueFor(source)[jobId] = folderName
            if (slotFor(source) == null) {
                val initial = DownloadBarUiState(
                    visible = true,
                    indeterminate = true,
                    progressPercent = 0,
                    statusText = "Preparando...",
                    folderName = folderName
                )
                setSlotFor(source, SlotState(jobId, initial))
                recomputeBarOnMain()
            }
        }
        return jobId
    }

    fun resetJobForCurrentExecution(source: Source, jobId: Long, folderName: String) {
        if (!activeJobIds.contains(jobId)) return
        synchronized(throttleLock) {
            if (source == Source.SINGLE) pendingSingleUpdate = null else pendingWorkerUpdate = null
            lastEmittedKeyBySource.remove(source)
            lastFlushElapsedMs = SystemClock.elapsedRealtime()
        }
        postMain {
            if (!activeJobIds.contains(jobId)) return@postMain
            queueFor(source)[jobId] = folderName
            val prep = DownloadBarUiState(
                visible = true,
                indeterminate = true,
                progressPercent = 0,
                statusText = "Preparando...",
                folderName = folderName
            )
            setSlotFor(source, SlotState(jobId, prep))
            recomputeBarOnMain()
        }
    }

    fun reportIndeterminate(source: Source, jobId: Long, folderName: String) {
        if (!activeJobIds.contains(jobId)) return
        val prep = DownloadBarUiState(
            visible = true,
            indeterminate = true,
            progressPercent = 0,
            statusText = "Preparando...",
            folderName = folderName
        )
        dispatchThrottledUpdate(source, jobId, prep, immediate = false)
    }

    fun reportDeterminate(source: Source, jobId: Long, folderName: String, percentFloat: Float) {
        if (!activeJobIds.contains(jobId)) return
        val clampedInt = percentFloat.coerceIn(0f, 100f).toInt().coerceIn(0, 100)
        val updated = DownloadBarUiState(
            visible = true,
            indeterminate = false,
            progressPercent = clampedInt,
            statusText = "Descargando · ${clampedInt}%",
            folderName = folderName
        )
        dispatchThrottledUpdate(source, jobId, updated, immediate = clampedInt >= 100)
    }

    fun reportPlaylistProgress(
        source: Source,
        jobId: Long,
        folderName: String,
        currentTrack: Int,
        totalTracks: Int,
        overallPercentFloat: Float,
        indeterminate: Boolean
    ) {
        if (!activeJobIds.contains(jobId)) return
        val clampedInt = overallPercentFloat.coerceIn(0f, 100f).toInt().coerceIn(0, 100)
        val safeTotal = totalTracks.coerceAtLeast(1)
        val safeCurrent = currentTrack.coerceIn(1, safeTotal)
        val updated = DownloadBarUiState(
            visible = true,
            indeterminate = indeterminate,
            progressPercent = if (indeterminate) 0 else clampedInt,
            statusText = if (indeterminate) {
                "Preparando $safeCurrent / $safeTotal"
            } else {
                "Descargando $safeCurrent / $safeTotal · ${clampedInt}%"
            },
            folderName = folderName,
            currentTrack = safeCurrent,
            totalTracks = safeTotal
        )
        val isCompletion = !indeterminate && safeCurrent >= safeTotal && clampedInt >= 100
        dispatchThrottledUpdate(source, jobId, updated, immediate = isCompletion)
    }

    fun endJob(source: Source, jobId: Long, folderName: String) {
        activeJobIds.remove(jobId)
        synchronized(throttleLock) {
            if (source == Source.SINGLE && pendingSingleUpdate?.jobId == jobId) {
                pendingSingleUpdate = null
            } else if (source == Source.WORKER && pendingWorkerUpdate?.jobId == jobId) {
                pendingWorkerUpdate = null
            }
            lastEmittedKeyBySource.remove(source)
        }
        postMain {
            val q = queueFor(source)
            q.remove(jobId)
            val currentSlot = slotFor(source)
            if (currentSlot?.jobId == jobId) {
                val nextEntry = q.entries.firstOrNull()
                if (nextEntry != null) {
                    setSlotFor(
                        source,
                        SlotState(
                            nextEntry.key,
                            DownloadBarUiState(
                                visible = true,
                                indeterminate = true,
                                progressPercent = 0,
                                statusText = "Preparando...",
                                folderName = nextEntry.value
                            )
                        )
                    )
                } else {
                    setSlotFor(source, null)
                }
            }
            recomputeBarOnMain()
        }
    }
}

/**
 * Ejecuta `YoutubeDL.getInstance().execute(...)` instrumentando tiempos por etapa en Logcat (`RellyFiDL`)
 * y normalizando el callback de progreso:
 *  - progress < 0 -> modo indeterminado ("Preparando...")
 *  - 0..100       -> actualización en Main thread con throttle >= 150 ms y progreso monotónico sin retrocesos
 */
suspend fun executeYtDlpTrackedDownload(
    request: YoutubeDLRequest,
    tag: String,
    url: String,
    folderName: String,
    processId: String? = null,
    routeName: String = "WARM_YTDLP_FALLBACK",
    overallStartElapsed: Long? = null,
    progressSource: RellyDownloadProgressBus.Source? = null,
    progressJobId: Long? = null,
    onResolvedOutputFile: ((File) -> Unit)? = null,
    onNormalizedProgress: ((indeterminate: Boolean, percentInt: Int) -> Unit)? = null
): YoutubeDLResponse {
    val startElapsed = overallStartElapsed ?: SystemClock.elapsedRealtime()
    val stageStartElapsed = SystemClock.elapsedRealtime()
    var phaseStartElapsed = stageStartElapsed
    var currentPhase = "EXTRACTION"
    var firstProgressElapsed: Long = -1L
    var hasDeterminateProgress = false
    var emittedIndeterminate = false
    var maxProgressPct = 0f
    var lastEmittedFloat = -1f
    var lastEmittedInt = -1
    var lastEmitElapsed = 0L
    val callbackActive = AtomicBoolean(true)

    val cmdString = try {
        request.buildCommand().joinToString(" ")
    } catch (_: Exception) {
        "<buildCommand unavailable>"
    }

    logRellyDl(
        "YTDLP_START [$tag] +${stageStartElapsed - startElapsed}ms route=$routeName " +
            "engine=${if (YtDlpWarmEngine.isAliveAndReady()) "WARM" else "BOOTING"} " +
            "phase=$currentPhase url=$url folder=$folderName " +
            "cacheDir=${request.hasOption("--cache-dir")} noMtime=${request.hasOption("--no-mtime")} " +
            "noJs=${request.hasOption("--no-js-runtimes")} cmd=$cmdString"
    )

    if (progressSource != null && progressJobId != null) {
        RellyDownloadProgressBus.resetJobForCurrentExecution(progressSource, progressJobId, folderName)
        emittedIndeterminate = true
    }
    onNormalizedProgress?.invoke(true, 0)

    fun switchPhase(newPhase: String, detail: String = "") {
        if (newPhase == currentPhase) return
        val now = SystemClock.elapsedRealtime()
        val prevDuration = now - phaseStartElapsed
        val totalElapsed = now - startElapsed
        val prev = currentPhase
        currentPhase = newPhase
        phaseStartElapsed = now
        val extra = if (detail.isNotBlank()) " detail=$detail" else ""
        logRellyDl("PHASE [$tag] +${totalElapsed}ms $prev -> $newPhase (prevStageMs=${prevDuration}ms) url=$url$extra")
    }

    var usedEngine = "UNKNOWN"
    return try {
        val (response, engineMode) = YtDlpWarmEngine.execute(
            context = resolveAppContext(),
            request = request,
            tag = tag,
            processId = processId
        ) { rawProgress, etaSeconds, rawLine ->
            if (!callbackActive.get()) return@execute

            val line = rawLine
            val lower = line.lowercase(Locale.ROOT)
            if (onResolvedOutputFile != null && lower.contains("[download]")) {
                val destMatch = DOWNLOAD_DEST_REGEX.find(line)?.groupValues?.getOrNull(1)
                    ?: DOWNLOAD_ALREADY_REGEX.find(line)?.groupValues?.getOrNull(1)
                if (!destMatch.isNullOrBlank()) {
                    val cleaned = destMatch.trim()
                    if (!cleaned.endsWith(".part", true) && !cleaned.endsWith(".ytdl", true) && !cleaned.endsWith(".temp", true)) {
                        onResolvedOutputFile.invoke(File(cleaned))
                    }
                }
            }
            val linePct = DOWNLOAD_PCT_REGEX.find(line)?.groupValues?.getOrNull(1)?.toFloatOrNull()

            val effectiveProgress: Float = when {
                rawProgress in 0f..100f -> {
                    if (linePct != null && linePct in 0f..100f && linePct > rawProgress) linePct else rawProgress
                }
                linePct != null && linePct in 0f..100f -> linePct
                else -> -1f
            }

            when {
                lower.contains("[fixup") || lower.contains("[merger]") || lower.contains("[extractaudio]") -> {
                    switchPhase("POSTPROCESS", line.trim())
                }
                effectiveProgress >= 0f || lower.contains("[download] destination:") -> {
                    if (currentPhase == "EXTRACTION") {
                        switchPhase("DOWNLOADING")
                    }
                }
            }

            if (effectiveProgress < 0f) {
                if (!hasDeterminateProgress && !emittedIndeterminate) {
                    emittedIndeterminate = true
                    if (progressSource != null && progressJobId != null) {
                        RellyDownloadProgressBus.reportIndeterminate(progressSource, progressJobId, folderName)
                    }
                    onNormalizedProgress?.invoke(true, 0)
                }
                return@execute
            }

            val now = SystemClock.elapsedRealtime()
            if (firstProgressElapsed < 0L) {
                firstProgressElapsed = now - startElapsed
                logRellyDl(
                    "FIRST_PROGRESS [$tag] +${firstProgressElapsed}ms route=$routeName " +
                        "progress=${String.format(Locale.US, "%.1f", effectiveProgress)}% eta=${etaSeconds}s url=$url"
                )
            }

            val isFirstDeterminate = !hasDeterminateProgress
            hasDeterminateProgress = true

            val clamped = effectiveProgress.coerceIn(0f, 100f)
            val monotonic = if (clamped < maxProgressPct) maxProgressPct else clamped
            maxProgressPct = monotonic
            val pctInt = monotonic.toInt().coerceIn(0, 100)

            val reachedHundred = pctInt >= 100 && lastEmittedInt < 100
            val throttleReady = (now - lastEmitElapsed) >= PROGRESS_THROTTLE_MS && monotonic > lastEmittedFloat

            if (isFirstDeterminate || reachedHundred || throttleReady) {
                lastEmitElapsed = now
                lastEmittedFloat = monotonic
                lastEmittedInt = pctInt
                if (progressSource != null && progressJobId != null) {
                    RellyDownloadProgressBus.reportDeterminate(progressSource, progressJobId, folderName, monotonic)
                }
                onNormalizedProgress?.invoke(false, pctInt)
            }
        }
        usedEngine = engineMode

        callbackActive.set(false)
        val endElapsed = SystemClock.elapsedRealtime()
        val totalMs = endElapsed - startElapsed
        val lastStageMs = endElapsed - phaseStartElapsed
        logRellyDl(
            "FINISH_OK [$tag] +${totalMs}ms route=$routeName engine=$usedEngine lastPhase=$currentPhase (lastStageMs=${lastStageMs}ms) " +
                "firstProgressAt=${firstProgressElapsed}ms maxProgress=${String.format(Locale.US, "%.1f", maxProgressPct)}% " +
                "exitCode=${response.exitCode} url=$url"
        )
        response
    } catch (e: Exception) {
        callbackActive.set(false)
        val endElapsed = SystemClock.elapsedRealtime()
        val totalMs = endElapsed - startElapsed
        val lastStageMs = endElapsed - phaseStartElapsed
        logRellyDl(
            "FINISH_ERROR [$tag] +${totalMs}ms route=$routeName engine=$usedEngine phase=$currentPhase (stageMs=${lastStageMs}ms) " +
                "firstProgressAt=${firstProgressElapsed}ms maxProgress=${String.format(Locale.US, "%.1f", maxProgressPct)}% " +
                "url=$url error=${e.message?.lineSequence()?.firstOrNull()}"
        )
        throw e
    }
}
