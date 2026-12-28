package com.sdm.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Motor persistente en memoria para `yt-dlp` sobre `libpython.so`.
 *
 * Arranca Python una sola vez, mantiene `yt_dlp`, `yt_dlp.extractor.youtube`, `ssl` y la caché
 * (`--cache-dir <cacheDir>/yt-dlp`) ya cargados en RAM, y ejecuta comandos en JSON lines evitando
 * el cold start de proceso e importación del zipapp en cada descarga.
 *
 * Si el demonio no está disponible o falla al arrancar, `executeTracked(...)` hace fallback limpio
 * a `YoutubeDL.getInstance().execute(...)`.
 */
object YtDlpWarmEngine {
    private const val BOOT_WAIT_TIMEOUT_MS = 25_000L
    private const val DAEMON_SCRIPT = """
import json, os, sys, time, threading

ytdlp_path = sys.argv[1]
cache_dir = sys.argv[2]
os.makedirs(cache_dir, exist_ok=True)

proto_out = os.fdopen(os.dup(1), "w", encoding="utf-8", buffering=1)
proto_lock = threading.Lock()

def emit(obj):
    line = json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
    with proto_lock:
        proto_out.write(line + "\n")
        proto_out.flush()

t0 = time.monotonic()
sys.path.insert(0, ytdlp_path)
import ssl
import urllib.request
import yt_dlp
import yt_dlp.extractor.youtube
from yt_dlp.postprocessor.ffmpeg import FFmpegPostProcessor

try:
    with yt_dlp.YoutubeDL({"cachedir": cache_dir, "quiet": True, "no_warnings": True, "no_color": True}) as _w:
        _ = _w.cache
        _w.get_info_extractor("Youtube")
except Exception:
    pass

boot_ms = int((time.monotonic() - t0) * 1000)
emit({
    "event": "ready",
    "boot_ms": boot_ms,
    "python": sys.version.split()[0],
    "yt_dlp": getattr(yt_dlp.version, "__version__", "unknown"),
    "cache_dir": cache_dir,
})

class _LineStream:
    encoding = "utf-8"
    errors = "replace"
    def __init__(self, job_id, stream_name):
        self.job_id = job_id
        self.stream_name = stream_name
        self._buf = ""
    def writable(self):
        return True
    def readable(self):
        return False
    def seekable(self):
        return False
    def isatty(self):
        return False
    def write(self, s):
        if not s:
            return 0
        if isinstance(s, (bytes, bytearray)):
            s = s.decode("utf-8", "replace")
        self._buf += str(s)
        while True:
            ni = self._buf.find("\n")
            ri = self._buf.find("\r")
            if ni == -1 and ri == -1:
                break
            if ni == -1:
                idx = ri
            elif ri == -1:
                idx = ni
            else:
                idx = min(ni, ri)
            line = self._buf[:idx]
            self._buf = self._buf[idx + 1:]
            if line:
                emit({"event": self.stream_name, "id": self.job_id, "text": line})
        return len(s)
    def writelines(self, lines):
        for line in lines:
            self.write(line)
    def flush(self):
        if self._buf:
            emit({"event": self.stream_name, "id": self.job_id, "text": self._buf})
            self._buf = ""

def handle_run(msg):
    job_id = msg.get("id", "")
    args = msg.get("args", [])
    t_start = time.monotonic()
    orig_out = sys.stdout
    orig_err = sys.stderr
    out_stream = _LineStream(job_id, "stdout")
    err_stream = _LineStream(job_id, "stderr")
    sys.stdout = out_stream
    sys.stderr = err_stream
    exit_code = 0
    error_msg = ""
    last_prog_ts = 0.0
    last_status = None
    parse_ms = 0
    ydl_init_ms = 0
    run_ms = 0
    try:
        parser, opts, all_urls, ydl_opts = yt_dlp.parse_options(args)
        parse_ms = int((time.monotonic() - t_start) * 1000)
        if opts.ffmpeg_location:
            FFmpegPostProcessor._ffmpeg_location.set(opts.ffmpeg_location)
        ydl_opts["no_color"] = True

        def _hook(d):
            nonlocal last_prog_ts, last_status
            status = d.get("status")
            now = time.monotonic()
            total = d.get("total_bytes") or d.get("total_bytes_estimate") or 0
            downloaded = d.get("downloaded_bytes") or 0
            frag_cnt = d.get("fragment_count") or 0
            frag_idx = d.get("fragment_index") or 0
            pct = -1.0
            if total and total > 0:
                pct = max(0.0, min(100.0, (downloaded * 100.0) / float(total)))
            elif frag_cnt and frag_cnt > 0:
                pct = max(0.0, min(100.0, (frag_idx * 100.0) / float(frag_cnt)))
            if status == "finished":
                pct = 100.0
            if status != last_status or status in ("finished", "error") or (now - last_prog_ts) >= 0.1:
                last_prog_ts = now
                last_status = status
                eta = d.get("eta")
                emit({
                    "event": "progress",
                    "id": job_id,
                    "status": status or "",
                    "pct": round(pct, 2),
                    "eta": int(eta) if isinstance(eta, (int, float)) else -1,
                })

        hooks = list(ydl_opts.get("progress_hooks") or [])
        hooks.append(_hook)
        ydl_opts["progress_hooks"] = hooks

        t_init = time.monotonic()
        with yt_dlp.YoutubeDL(ydl_opts) as ydl:
            ydl_init_ms = int((time.monotonic() - t_init) * 1000)
            t_run = time.monotonic()
            if all_urls:
                ret = ydl.download(all_urls)
                exit_code = int(ret) if isinstance(ret, int) else (ydl._download_retcode or 0)
            run_ms = int((time.monotonic() - t_run) * 1000)
    except SystemExit as e:
        exit_code = int(e.code) if isinstance(e.code, int) else 1
        if exit_code != 0:
            error_msg = f"SystemExit({e.code})"
    except yt_dlp.utils.DownloadError as e:
        exit_code = 1
        error_msg = str(e)
    except Exception as e:
        exit_code = 1
        error_msg = f"{type(e).__name__}: {e}"
    finally:
        out_stream.flush()
        err_stream.flush()
        sys.stdout = orig_out
        sys.stderr = orig_err
    total_ms = int((time.monotonic() - t_start) * 1000)
    emit({"event": "timing", "id": job_id, "parse_ms": parse_ms, "ydl_init_ms": ydl_init_ms, "run_ms": run_ms, "total_ms": total_ms})
    emit({"event": "done", "id": job_id, "exit_code": exit_code, "error": error_msg, "elapsed_ms": total_ms})

for raw in sys.stdin:
    raw = raw.strip()
    if not raw:
        continue
    try:
        msg = json.loads(raw)
    except Exception:
        continue
    cmd = msg.get("cmd")
    if cmd == "ping":
        emit({"event": "pong", "id": msg.get("id", ""), "ok": True})
    elif cmd == "run":
        handle_run(msg)
    elif cmd == "shutdown":
        emit({"event": "bye"})
        break
"""

    private val lifecycleLock = Any()
    private val commandMutex = Mutex()
    private val commandSeq = AtomicLong(1L)
    private val bootInProgress = AtomicBoolean(false)

    @Volatile private var process: Process? = null
    @Volatile private var stdinWriter: BufferedWriter? = null
    @Volatile private var stdoutReader: BufferedReader? = null
    @Volatile private var readySignal: CompletableDeferred<Boolean> = CompletableDeferred()
    @Volatile private var ready: Boolean = false
    @Volatile private var lastBootElapsedMs: Long = 0L
    @Volatile private var cachedEnvPaths: EnvPaths? = null
    @Volatile private var lastKeepAliveLogMs: Long = 0L

    private data class EnvPaths(
        val binDir: File,
        val pythonPath: File,
        val ffmpegPath: File,
        val quickJsPath: File,
        val ytdlpPath: File,
        val cacheDir: File,
        val ldLibraryPath: String,
        val sslCertFile: String,
        val pythonHome: String,
        val tmpDir: String
    )

    private fun resolveEnvPaths(context: Context): EnvPaths {
        cachedEnvPaths?.let {
            if (!it.cacheDir.exists()) it.cacheDir.mkdirs()
            return it
        }
        val appCtx = context.applicationContext ?: context
        val baseDir = File(appCtx.noBackupFilesDir, "youtubedl-android")
        val packagesDir = File(baseDir, "packages")
        val binDir = File(appCtx.applicationInfo.nativeLibraryDir)
        val pythonPath = File(binDir, "libpython.so")
        val ffmpegPath = File(binDir, "libffmpeg.so")
        val quickJsPath = File(binDir, "libqjs.so")
        val pythonDir = File(packagesDir, "python")
        val ffmpegDir = File(packagesDir, "ffmpeg")
        val aria2cDir = File(packagesDir, "aria2c")
        val ytdlpPath = File(File(baseDir, "yt-dlp"), "yt-dlp")
        val cacheDir = File(appCtx.cacheDir, "yt-dlp").apply { if (!exists()) mkdirs() }
        val ldLibraryPath = "${pythonDir.absolutePath}/usr/lib:${ffmpegDir.absolutePath}/usr/lib:${aria2cDir.absolutePath}/usr/lib"
        val sslCertFile = "${pythonDir.absolutePath}/usr/etc/tls/cert.pem"
        val pythonHome = "${pythonDir.absolutePath}/usr"
        val tmpDir = appCtx.cacheDir.absolutePath

        return EnvPaths(
            binDir = binDir,
            pythonPath = pythonPath,
            ffmpegPath = ffmpegPath,
            quickJsPath = quickJsPath,
            ytdlpPath = ytdlpPath,
            cacheDir = cacheDir,
            ldLibraryPath = ldLibraryPath,
            sslCertFile = sslCertFile,
            pythonHome = pythonHome,
            tmpDir = tmpDir
        ).also { cachedEnvPaths = it }
    }

    fun isAliveAndReady(): Boolean {
        val p = process ?: return false
        return ready && p.isAlive
    }

    fun ensureWarm(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (isAliveAndReady()) {
            YtDlpConcurrencyGuard.isWarmEngineReady = true
            return
        }
        if (!bootInProgress.compareAndSet(false, true)) return

        val bootStart = SystemClock.elapsedRealtime()
        try {
            // Asegurar inicialización local de YoutubeDL / FFmpeg y creación de caché antes de arrancar Python.
            val initStart = SystemClock.elapsedRealtime()
            YoutubeDL.getInstance().init(appCtx)
            try { FFmpeg.getInstance().init(appCtx) } catch (_: Exception) {}
            val paths = resolveEnvPaths(appCtx)
            val initMs = SystemClock.elapsedRealtime() - initStart

            if (!paths.pythonPath.exists() || !paths.ytdlpPath.exists()) {
                logRellyDl(
                    "ENGINE_BOOT_SKIPPED pythonExists=${paths.pythonPath.exists()} " +
                        "ytdlpExists=${paths.ytdlpPath.exists()} initMs=${initMs}ms"
                )
                return
            }

            synchronized(lifecycleLock) {
                destroyProcessLocked()
                ready = false
                readySignal = CompletableDeferred()
                YtDlpConcurrencyGuard.isWarmEngineReady = false

                logRellyDl(
                    "ENGINE_BOOT_START initMs=${initMs}ms cacheDir=${paths.cacheDir.absolutePath} " +
                        "ytdlpSize=${paths.ytdlpPath.length()}"
                )

                val pb = ProcessBuilder(
                    paths.pythonPath.absolutePath,
                    "-u",
                    "-c",
                    DAEMON_SCRIPT,
                    paths.ytdlpPath.absolutePath,
                    paths.cacheDir.absolutePath
                )
                pb.redirectErrorStream(false)
                val env = pb.environment()
                env["LD_LIBRARY_PATH"] = paths.ldLibraryPath
                env["SSL_CERT_FILE"] = paths.sslCertFile
                env["PATH"] = "${System.getenv("PATH").orEmpty()}:${paths.binDir.absolutePath}"
                env["PYTHONHOME"] = paths.pythonHome
                env["HOME"] = paths.pythonHome
                env["TMPDIR"] = paths.tmpDir

                val proc = pb.start()
                process = proc
                stdinWriter = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
                stdoutReader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8), 32 * 1024)

                // Drenar stderr para evitar bloqueo del pipe del proceso hijo.
                Thread({
                    try {
                        BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8)).use { br ->
                            while (true) {
                                val line = br.readLine() ?: break
                                if (line.isNotBlank()) {
                                    Log.w("RellyFiDL", "[${formatRellyDlTimestamp()}] ENGINE_STDERR $line")
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }, "RellyFi-YtDlpErr").apply { isDaemon = true; start() }

                val reader = stdoutReader!!
                val firstLine = try {
                    reader.readLine()
                } catch (_: Exception) {
                    null
                }

                val totalBootMs = SystemClock.elapsedRealtime() - bootStart
                if (firstLine != null && firstLine.startsWith("{")) {
                    val obj = JSONObject(firstLine)
                    if (obj.optString("event") == "ready") {
                        ready = true
                        lastBootElapsedMs = totalBootMs
                        YtDlpConcurrencyGuard.isWarmEngineReady = true
                        readySignal.complete(true)
                        logRellyDl(
                            "ENGINE_READY totalBootMs=${totalBootMs}ms pyBootMs=${obj.optInt("boot_ms")}ms " +
                                "python=${obj.optString("python")} ytDlp=${obj.optString("yt_dlp")} " +
                                "cacheDir=${obj.optString("cache_dir")}"
                        )
                        return
                    }
                }

                logRellyDl("ENGINE_BOOT_FAILED totalBootMs=${totalBootMs}ms firstLine=${firstLine ?: "<eof>"}")
                destroyProcessLocked()
                readySignal.complete(false)
            }
        } catch (e: Exception) {
            val elapsed = SystemClock.elapsedRealtime() - bootStart
            logRellyDl("ENGINE_BOOT_ERROR +${elapsed}ms error=${e.message}")
            synchronized(lifecycleLock) {
                destroyProcessLocked()
                readySignal.complete(false)
            }
        } finally {
            bootInProgress.set(false)
        }
    }

    suspend fun ping(context: Context, logPeriodic: Boolean = false): Boolean {
        if (!isAliveAndReady()) {
            ensureWarm(context)
            return isAliveAndReady()
        }
        if (!commandMutex.tryLock()) {
            // Si está ejecutando una descarga/resolución activa, el motor ya está vivo y trabajando.
            return isAliveAndReady()
        }
        return try {
            val writer = stdinWriter ?: return false
            val reader = stdoutReader ?: return false
            val id = "ping_${commandSeq.getAndIncrement()}"
            val reqJson = JSONObject().put("cmd", "ping").put("id", id).toString()
            writer.write(reqJson)
            writer.newLine()
            writer.flush()
            val line = reader.readLine() ?: return markDead("EOF on ping")
            val ok = try {
                val obj = JSONObject(line)
                obj.optString("event") == "pong" && obj.optBoolean("ok", false)
            } catch (_: Exception) {
                false
            }
            if (!ok) {
                markDead("Unexpected ping response: $line")
            } else if (logPeriodic) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastKeepAliveLogMs >= 60_000L) {
                    lastKeepAliveLogMs = now
                    logRellyDl("ENGINE_ALIVE warm=true lastBootMs=${lastBootElapsedMs}ms")
                }
            }
            ok
        } catch (e: Exception) {
            markDead("Ping exception: ${e.message}")
        } finally {
            commandMutex.unlock()
        }
    }

    private fun markDead(reason: String): Boolean {
        logRellyDl("ENGINE_DEAD reason=$reason")
        synchronized(lifecycleLock) {
            destroyProcessLocked()
        }
        return false
    }

    private fun destroyProcessLocked() {
        ready = false
        YtDlpConcurrencyGuard.isWarmEngineReady = false
        try { stdinWriter?.close() } catch (_: Exception) {}
        try { stdoutReader?.close() } catch (_: Exception) {}
        try { process?.destroy() } catch (_: Exception) {}
        stdinWriter = null
        stdoutReader = null
        process = null
    }

    fun shutdown() {
        synchronized(lifecycleLock) {
            try {
                stdinWriter?.apply {
                    write("{\"cmd\":\"shutdown\"}")
                    newLine()
                    flush()
                }
            } catch (_: Exception) {}
            destroyProcessLocked()
            logRellyDl("ENGINE_STOPPED")
        }
    }

    suspend fun execute(
        context: Context?,
        request: YoutubeDLRequest,
        tag: String,
        processId: String? = null,
        onEvent: ((progressPct: Float, etaSeconds: Long, line: String) -> Unit)? = null
    ): Pair<YoutubeDLResponse, String> {
        val ctx = (context?.applicationContext ?: context) ?: resolveCachedAppContext()
        if (ctx != null && processId == null) {
            // Preparar el entorno de rutas igual que YoutubeDL.executeImpl para que `yt_dlp.parse_options` sea 100% equivalente.
            val paths = resolveEnvPaths(ctx)
            if (!request.hasOption("--cache-dir") || request.getOption("--cache-dir") == null) {
                request.addOption("--cache-dir", paths.cacheDir.absolutePath)
            }
            if (!request.hasOption("--js-runtimes") && !request.hasOption("--no-js-runtimes") && paths.quickJsPath.exists()) {
                request.addOption("--js-runtimes", "quickjs:${paths.quickJsPath.absolutePath}")
            }
            if (!request.hasOption("--ffmpeg-location") && paths.ffmpegPath.exists()) {
                request.addOption("--ffmpeg-location", paths.ffmpegPath.absolutePath)
            }

            // Si el motor está arrancando ahora mismo, esperar brevemente para no duplicar procesos Python.
            if (!isAliveAndReady()) {
                if (bootInProgress.get()) {
                    withTimeoutOrNull(BOOT_WAIT_TIMEOUT_MS) { readySignal.await() }
                } else {
                    ensureWarm(ctx)
                }
            }

            if (isAliveAndReady()) {
                val warmResult = tryExecuteWarm(request, tag, onEvent)
                if (warmResult != null) {
                    return warmResult to "WARM"
                }
                // Si el demonio murió durante el comando, intentar reiniciarlo para la próxima ejecución.
                if (!isAliveAndReady()) {
                    YtDlpWarmEngineService.requestRestart(ctx)
                }
            }
        }

        val response = YoutubeDL.getInstance().execute(request, processId) { pct, eta, line ->
            onEvent?.invoke(pct, eta, line.orEmpty())
        }
        return response to "FALLBACK"
    }

    private suspend fun tryExecuteWarm(
        request: YoutubeDLRequest,
        tag: String,
        onEvent: ((progressPct: Float, etaSeconds: Long, line: String) -> Unit)?
    ): YoutubeDLResponse? {
        return commandMutex.withLock {
            if (!isAliveAndReady()) return@withLock null
            val writer = stdinWriter ?: return@withLock null
            val reader = stdoutReader ?: return@withLock null

            val jobId = "${tag}_${commandSeq.getAndIncrement()}"
            val cmdList = request.buildCommand()
            val payload = JSONObject()
                .put("cmd", "run")
                .put("id", jobId)
                .put("args", JSONArray(cmdList))
                .toString()

            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()
            val startMs = SystemClock.elapsedRealtime()

            try {
                writer.write(payload)
                writer.newLine()
                writer.flush()

                var exitCode = 0
                var errorMsg = ""
                var receivedDone = false

                while (true) {
                    val line = reader.readLine() ?: run {
                        markDead("EOF while running $jobId")
                        return@withLock null
                    }
                    if (!line.startsWith("{")) continue
                    val obj = try {
                        JSONObject(line)
                    } catch (_: Exception) {
                        continue
                    }
                    if (obj.optString("id") != jobId) continue

                    when (obj.optString("event")) {
                        "progress" -> {
                            val pct = obj.optDouble("pct", -1.0).toFloat()
                            val eta = obj.optLong("eta", -1L)
                            val status = obj.optString("status")
                            val syntheticLine = if (status == "finished") "[download] 100.0%" else ""
                            onEvent?.invoke(pct, eta, syntheticLine)
                        }
                        "stdout" -> {
                            val text = obj.optString("text")
                            if (stdoutBuf.isNotEmpty()) stdoutBuf.append('\n')
                            stdoutBuf.append(text)
                            onEvent?.invoke(-1f, -1L, text)
                        }
                        "stderr" -> {
                            val text = obj.optString("text")
                            if (stderrBuf.isNotEmpty()) stderrBuf.append('\n')
                            stderrBuf.append(text)
                            onEvent?.invoke(-1f, -1L, text)
                        }
                        "timing" -> {
                            logRellyDl(
                                "TIMING [$tag] engine=WARM parseMs=${obj.optInt("parse_ms")}ms " +
                                    "ydlInitMs=${obj.optInt("ydl_init_ms")}ms runMs=${obj.optInt("run_ms")}ms " +
                                    "totalMs=${obj.optInt("total_ms")}ms"
                            )
                        }
                        "done" -> {
                            exitCode = obj.optInt("exit_code", 0)
                            errorMsg = obj.optString("error")
                            receivedDone = true
                            break
                        }
                    }
                }

                if (!receivedDone) {
                    return@withLock null
                }

                val elapsed = SystemClock.elapsedRealtime() - startMs
                if (exitCode != 0) {
                    val errText = errorMsg.ifBlank { stderrBuf.toString() }.ifBlank { "Exit code $exitCode" }
                    throw YoutubeDLException(errText)
                }
                YoutubeDLResponse(cmdList, exitCode, elapsed, stdoutBuf.toString(), stderrBuf.toString())
            } catch (e: YoutubeDLException) {
                throw e
            } catch (e: Exception) {
                markDead("IO error during $jobId: ${e.message}")
                null
            }
        }
    }
}

/**
 * Foreground Service liviano y silencioso que mantiene inicializado y caliente el entorno
 * de YoutubeDL / Python (`YtDlpWarmEngine`) en segundo plano.
 */
class YtDlpWarmEngineService : Service() {
    companion object {
        const val CHANNEL_ID = "RELLYFI_WARM_ENGINE_CHANNEL"
        const val NOTIFICATION_ID = 9993
        private const val ACTION_KEEP_WARM = "com.sdm.music.ACTION_KEEP_WARM"
        private const val ACTION_RESTART_ENGINE = "com.sdm.music.ACTION_RESTART_ENGINE"
        private const val KEEPALIVE_INTERVAL_MS = 45_000L

        @Volatile private var serviceRunning = false

        fun ensureStarted(context: Context) {
            val appCtx = context.applicationContext ?: context
            if (serviceRunning && YtDlpWarmEngine.isAliveAndReady()) return
            val intent = Intent(appCtx, YtDlpWarmEngineService::class.java).apply {
                action = ACTION_KEEP_WARM
            }
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (e: Exception) {
                // En Android 12+ si el proceso despierta en background sin permiso FGS, se reintenta al abrir MainActivity.
                logRellyDl("ENGINE_SERVICE_DEFERRED reason=${e.javaClass.simpleName}: ${e.message}")
            }
        }

        fun requestRestart(context: Context) {
            val appCtx = context.applicationContext ?: context
            val intent = Intent(appCtx, YtDlpWarmEngineService::class.java).apply {
                action = ACTION_RESTART_ENGINE
            }
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (_: Exception) {}
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var keepAliveJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        serviceRunning = true
        createSilentChannel()
        promoteToForeground()
        logRellyDl("ENGINE_SERVICE_CREATED")
        startWarmLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        serviceRunning = true
        promoteToForeground()
        when (intent?.action) {
            ACTION_RESTART_ENGINE -> {
                serviceScope.launch {
                    logRellyDl("ENGINE_SERVICE_RESTART_REQUESTED")
                    YtDlpWarmEngine.ensureWarm(this@YtDlpWarmEngineService)
                }
            }
            else -> {
                if (!YtDlpWarmEngine.isAliveAndReady()) {
                    serviceScope.launch {
                        YtDlpWarmEngine.ensureWarm(this@YtDlpWarmEngineService)
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun startWarmLoop() {
        keepAliveJob?.cancel()
        keepAliveJob = serviceScope.launch {
            YtDlpWarmEngine.ensureWarm(this@YtDlpWarmEngineService)
            while (isActive) {
                delay(KEEPALIVE_INTERVAL_MS)
                val ok = YtDlpWarmEngine.ping(this@YtDlpWarmEngineService, logPeriodic = true)
                if (!ok) {
                    logRellyDl("ENGINE_REWARMING")
                    YtDlpWarmEngine.ensureWarm(this@YtDlpWarmEngineService)
                }
            }
        }
    }

    private fun promoteToForeground() {
        val notification = buildMinimalNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e("RellyFiDL", "No se pudo iniciar foreground para YtDlpWarmEngineService: ${e.message}")
        }
    }

    private fun buildMinimalNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("RellyFi · Motor de descargas activo")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .build()
    }

    private fun createSilentChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Motor de descargas",
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description = "Mantiene listo y caliente el motor de yt-dlp en segundo plano"
                    setShowBadge(false)
                    enableLights(false)
                    enableVibration(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceRunning = false
        keepAliveJob?.cancel()
        serviceScope.cancel()
        YtDlpWarmEngine.shutdown()
        logRellyDl("ENGINE_SERVICE_DESTROYED")
        super.onDestroy()
    }
}
