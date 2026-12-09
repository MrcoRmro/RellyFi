package com.sdm.music

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.graphics.Color
import android.view.TextureView
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class LiveVideoThemeController(
    private val scope: CoroutineScope,
    private val onThemeUpdated: (primary: Int, secondary: Int, onPrimary: Int, onSecondary: Int) -> Unit
) {
    private var samplingJob: Job? = null
    private var curvePlaybackJob: Job? = null
    private var curveLoaderJob: Job? = null
    private var colorAnimator: ValueAnimator? = null

    private var positionProvider: (() -> Int)? = null
    private var lastAppliedPacked: Long = Long.MIN_VALUE

    private var currentPrimary: Int = Color.parseColor("#121212")
    private var currentSecondary: Int = Color.parseColor("#1E1E1E")

    fun setInitialColors(primary: Int, secondary: Int) {
        currentPrimary = primary
        currentSecondary = secondary
        lastAppliedPacked = Long.MIN_VALUE
        emitContrastAdjusted(primary, secondary)
    }

    /**
     * Lee la curva .vcolors precalculada al descargar el videoclip y transiciona suavemente
     * entre colores con un ritmo pausado, sin ejecutar Palette en tiempo real.
     */
    fun startForVideo(
        videoFile: File?,
        fallbackTexture: TextureView?,
        positionMsProvider: () -> Int
    ) {
        stopActiveLoops()
        positionProvider = positionMsProvider
        lastAppliedPacked = Long.MIN_VALUE

        if (videoFile != null && videoFile.exists() && videoFile.length() > 0L) {
            val cached = VideoColorExtractor.loadCurve(videoFile)
            if (cached != null && !cached.isEmpty) {
                startSmoothCurvePlayback(cached)
                return
            }

            if (fallbackTexture != null) {
                startFallbackSampling(fallbackTexture)
            }

            curveLoaderJob = scope.launch(Dispatchers.IO) {
                val extracted = VideoColorExtractor.extractAndSave(videoFile)
                if (extracted != null && !extracted.isEmpty && isActive) {
                    withContext(Dispatchers.Main) {
                        if (positionProvider != null) {
                            samplingJob?.cancel()
                            samplingJob = null
                            startSmoothCurvePlayback(extracted)
                        }
                    }
                }
            }
            return
        }

        if (fallbackTexture != null) {
            startFallbackSampling(fallbackTexture)
        }
    }

    private fun startSmoothCurvePlayback(curve: VideoColorCurve, stepIntervalMs: Long = 750L) {
        curvePlaybackJob?.cancel()
        lastAppliedPacked = Long.MIN_VALUE
        curvePlaybackJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                val posMs = positionProvider?.invoke() ?: 0
                val packed = curve.samplePackedAt(posMs)
                if (packed != lastAppliedPacked) {
                    lastAppliedPacked = packed
                    val targetP = VideoColorCurve.unpackPrimary(packed)
                    val targetS = VideoColorCurve.unpackSecondary(packed)
                    animateToColors(targetP, targetS, durationMs = 700L)
                }
                delay(stepIntervalMs)
            }
        }
    }

    fun startSampling(textureView: TextureView, intervalMs: Long = 1000L) {
        stopActiveLoops()
        startFallbackSampling(textureView, intervalMs)
    }

    private fun startFallbackSampling(textureView: TextureView, intervalMs: Long = 1000L) {
        samplingJob?.cancel()
        samplingJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                if (textureView.isAvailable && textureView.width > 0 && textureView.height > 0) {
                    val sample = textureView.getBitmap(64, 64)
                    if (sample != null) {
                        val (nextPrimary, nextSecondary) = withContext(Dispatchers.Default) {
                            val palette = Palette.from(sample)
                                .maximumColorCount(8)
                                .generate()
                            sample.recycle()

                            val p = palette.vibrantSwatch?.rgb
                                ?: palette.dominantSwatch?.rgb
                                ?: currentPrimary
                            val s = palette.darkVibrantSwatch?.rgb
                                ?: palette.mutedSwatch?.rgb
                                ?: palette.darkMutedSwatch?.rgb
                                ?: p
                            Pair(p, s)
                        }
                        animateToColors(nextPrimary, nextSecondary, durationMs = 700L)
                    }
                }
                delay(intervalMs)
            }
        }
    }

    private fun stopActiveLoops() {
        curvePlaybackJob?.cancel()
        curvePlaybackJob = null
        samplingJob?.cancel()
        samplingJob = null
        curveLoaderJob?.cancel()
        curveLoaderJob = null
    }

    fun stopAndRestore(staticPrimary: Int, staticSecondary: Int) {
        stopActiveLoops()
        positionProvider = null
        lastAppliedPacked = Long.MIN_VALUE
        animateToColors(staticPrimary, staticSecondary, durationMs = 600L)
    }

    private fun animateToColors(targetPrimary: Int, targetSecondary: Int, durationMs: Long = 700L) {
        if (targetPrimary == currentPrimary && targetSecondary == currentSecondary) return

        val startPrimary = currentPrimary
        val startSecondary = currentSecondary
        val evaluator = ArgbEvaluator()

        colorAnimator?.cancel()
        colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            addUpdateListener { anim ->
                val fraction = anim.animatedValue as Float
                val interpPrimary = evaluator.evaluate(fraction, startPrimary, targetPrimary) as Int
                val interpSecondary = evaluator.evaluate(fraction, startSecondary, targetSecondary) as Int
                currentPrimary = interpPrimary
                currentSecondary = interpSecondary
                emitContrastAdjusted(interpPrimary, interpSecondary)
            }
            start()
        }
    }

    private fun emitContrastAdjusted(primary: Int, secondary: Int) {
        val onPrimary = if (ColorUtils.calculateLuminance(primary) > 0.5) Color.BLACK else Color.WHITE
        val onSecondary = if (ColorUtils.calculateLuminance(secondary) > 0.5) Color.BLACK else Color.WHITE
        onThemeUpdated(primary, secondary, onPrimary, onSecondary)
    }
}
