package com.sdm.music

import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Limitador compartido de yt-dlp para tareas EN SEGUNDO PLANO (avatares, recomendaciones, prefetch volatil).
 *
 *  - background { }  : como maximo N procesos simultaneos (N = 2 por defecto, configurable con configure()).
 *                      Ademas espera mientras haya trabajo manual (foreground) en curso.
 *  - foreground { }  : marca una accion manual del usuario (buscar, reproducir). No usa permisos, pero pausa
 *                      el arranque de nuevas tareas de fondo hasta que termine.
 *  - awaitBackgroundReady(): difiere 1800 ms desde el inicio de la pantalla principal (markUiStarted()).
 */
object YtDlpConcurrencyGuard {
    const val STARTUP_DELAY_MS = 1800L
    private const val MAX_FOREGROUND_WAIT_MS = 30_000L
    private const val MAX_DOWNLOAD_WAIT_MS = 90_000L
    private const val POLL_MS = 150L

    @Volatile private var semaphore = Semaphore(2)
    @Volatile var isWarmEngineReady: Boolean = false
    private val foregroundActive = AtomicInteger(0)
    private val downloadsActive = AtomicInteger(0)
    private val uiStartedAt = AtomicLong(0L)

    fun isForegroundActive(): Boolean = foregroundActive.get() > 0

    fun isDownloadActive(): Boolean = downloadsActive.get() > 0

    /** Llamar al inicio (antes de lanzar tareas de fondo). Con A04s/equipos modestos podes usar 1. */
    fun configure(maxBackgroundProcesses: Int) {
        semaphore = Semaphore(maxBackgroundProcesses.coerceIn(1, 4))
    }

    /** Marca el momento en que la pantalla principal quedo visible. Solo la primera llamada cuenta. */
    fun markUiStarted() {
        uiStartedAt.compareAndSet(0L, SystemClock.elapsedRealtime())
    }

    suspend fun awaitBackgroundReady() {
        markUiStarted()
        val remaining = uiStartedAt.get() + STARTUP_DELAY_MS - SystemClock.elapsedRealtime()
        if (remaining > 0L) delay(remaining)
    }

    suspend fun <T> background(block: suspend () -> T): T {
        val gate = semaphore
        return gate.withPermit {
            awaitForegroundIdle()
            block()
        }
    }

    /**
     * Tareas secundarias (VolatileRecommendationCache, resolveYoutubeChannelArtist, resolveDirectVideoStreamUrl, autoVideo):
     * esperan a que no haya descargas ni acciones manuales activas para no competir por CPU/RAM/QuickJS.
     */
    suspend fun <T> secondaryBackground(block: suspend () -> T): T {
        awaitIdleForSecondary()
        val gate = semaphore
        return gate.withPermit {
            awaitIdleForSecondary()
            block()
        }
    }

    /** Descarga iniciada por el usuario (SingleTrack): prioridad máxima y bloquea precargas secundarias. */
    suspend fun <T> downloadForeground(block: suspend () -> T): T {
        foregroundActive.incrementAndGet()
        downloadsActive.incrementAndGet()
        try {
            return block()
        } finally {
            downloadsActive.decrementAndGet()
            foregroundActive.decrementAndGet()
        }
    }

    /** Descarga en cola de WorkManager (PlaylistDownloadWorker): bloquea precargas secundarias y cede paso al usuario. */
    suspend fun <T> downloadWorker(block: suspend () -> T): T {
        val gate = semaphore
        return gate.withPermit {
            awaitForegroundIdle()
            downloadsActive.incrementAndGet()
            try {
                block()
            } finally {
                downloadsActive.decrementAndGet()
            }
        }
    }

    suspend fun <T> foreground(block: suspend () -> T): T {
        foregroundActive.incrementAndGet()
        try {
            return block()
        } finally {
            foregroundActive.decrementAndGet()
        }
    }

    suspend fun awaitDownloadsIdle() {
        var waited = 0L
        while (downloadsActive.get() > 0 && waited < MAX_DOWNLOAD_WAIT_MS) {
            delay(POLL_MS)
            waited += POLL_MS
        }
    }

    private suspend fun awaitForegroundIdle() {
        var waited = 0L
        while (foregroundActive.get() > 0 && waited < MAX_FOREGROUND_WAIT_MS) {
            delay(POLL_MS)
            waited += POLL_MS
        }
    }

    private suspend fun awaitIdleForSecondary() {
        var waited = 0L
        while ((foregroundActive.get() > 0 || downloadsActive.get() > 0) && waited < MAX_DOWNLOAD_WAIT_MS) {
            delay(POLL_MS)
            waited += POLL_MS
        }
    }
}
