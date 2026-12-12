package com.sdm.music

import android.app.Application
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MiApp : Application() {
    companion object {
        val updateReady = CompletableDeferred<Unit>()
        suspend fun awaitReady(timeoutMs: Long = 15_000L) {
            withTimeoutOrNull(timeoutMs) { updateReady.await() }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        try {
            YoutubeDL.getInstance().init(this)
            FFmpeg.getInstance().init(this)
            Log.d("MiApp", "Motores inicializados localmente")

            GlobalScope.launch(Dispatchers.IO) {
                try {
                    YoutubeDL.getInstance().updateYoutubeDL(this@MiApp)
                    Log.d("MiApp", "Binario de yt-dlp descargado y actualizado con éxito a la última versión")
                } catch (e: Exception) {
                    Log.e("MiApp", "No se pudo actualizar yt-dlp", e)
                } finally {
                    updateReady.complete(Unit)
                }
            }
        } catch (e: Exception) {
            updateReady.complete(Unit)
            Log.e("MiApp", "Error crítico inicializando yt-dlp", e)
        }
    }
}
