package com.sdm.music

import android.app.Application
import android.os.SystemClock
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

class MiApp : Application() {
    companion object {
        val updateReady = CompletableDeferred<Unit>()

        suspend fun awaitReady(timeoutMs: Long = 8_000L) {
            withTimeoutOrNull(timeoutMs) { updateReady.await() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val initStart = SystemClock.elapsedRealtime()
        YtDlpConcurrencyGuard.configure(1)
        try {
            // Pre-crear y calentar la ruta de caché persistente de yt-dlp desde el arranque.
            val cacheDir = resolveYtDlpCacheDir(this)
            YoutubeDL.getInstance().init(this)
            FFmpeg.getInstance().init(this)
            updateReady.complete(Unit)
            val initMs = SystemClock.elapsedRealtime() - initStart
            logRellyDl(
                "APP_ENGINE_INIT +${initMs}ms autoUpdate=DISABLED cacheDir=${cacheDir?.absolutePath}"
            )
            // Arrancar el Foreground Service silencioso que mantiene Python/yt-dlp caliente en RAM.
            YtDlpWarmEngineService.ensureStarted(this)
        } catch (e: Exception) {
            updateReady.complete(Unit)
            Log.e("MiApp", "Error critico inicializando yt-dlp", e)
        }
    }
}
