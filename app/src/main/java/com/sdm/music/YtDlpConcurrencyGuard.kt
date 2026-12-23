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
    private const val POLL_MS = 150L

    @Volatile private var semaphore = Semaphore(2)
    private val foregroundActive = AtomicInteger(0)
    private val uiStartedAt = AtomicLong(0L)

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

    suspend fun <T> foreground(block: suspend () -> T): T {
        foregroundActive.incrementAndGet()
        try {
            return block()
        } finally {
            foregroundActive.decrementAndGet()
        }
    }

    private suspend fun awaitForegroundIdle() {
        var waited = 0L
        while (foregroundActive.get() > 0 && waited < MAX_FOREGROUND_WAIT_MS) {
            delay(POLL_MS)
            waited += POLL_MS
        }
    }
}
