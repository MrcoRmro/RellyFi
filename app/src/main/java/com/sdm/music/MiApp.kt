package com.sdm.music

import android.app.Application
import android.content.Context
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MiApp : Application() {
    companion object {
        val updateReady = CompletableDeferred<Unit>()
        private const val PREFS_NAME = "rellyfi_engine"
        private const val KEY_LAST_YTDLP_UPDATE = "last_ytdlp_update_ms"
        private const val UPDATE_INTERVAL_MS = 24L * 60L * 60L * 1000L

        suspend fun awaitReady(timeoutMs: Long = 8_000L) {
            withTimeoutOrNull(timeoutMs) { updateReady.await() }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        YtDlpConcurrencyGuard.configure(1)
        try {
            YoutubeDL.getInstance().init(this)
            FFmpeg.getInstance().init(this)
            updateReady.complete(Unit)
            Log.d("MiApp", "Motores inicializados localmente")

            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastUpdate = prefs.getLong(KEY_LAST_YTDLP_UPDATE, 0L)
            val now = System.currentTimeMillis()
            if (now - lastUpdate >= UPDATE_INTERVAL_MS) {
                GlobalScope.launch(Dispatchers.IO) {
                    delay(8_000L)
                    YtDlpConcurrencyGuard.background {
                        try {
                            YoutubeDL.getInstance().updateYoutubeDL(this@MiApp)
                            prefs.edit().putLong(KEY_LAST_YTDLP_UPDATE, System.currentTimeMillis()).apply()
                            Log.d("MiApp", "Binario de yt-dlp actualizado en segundo plano")
                        } catch (e: Exception) {
                            Log.e("MiApp", "No se pudo actualizar yt-dlp", e)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            updateReady.complete(Unit)
            Log.e("MiApp", "Error critico inicializando yt-dlp", e)
        }
    }
}
