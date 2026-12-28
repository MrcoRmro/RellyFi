package com.sdm.music

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.ImageView

/**
 * Botón Play/Pausa Material 3 Expressive con shape morphing suave entre círculo/píldora (pausa)
 * y cuadrado redondeado expresivo (reproducción), más física elástica al presionar.
 */
class ExpressivePlayPauseButton(
    context: Context,
    private val pausedRadiusPx: Float,
    private val playingRadiusPx: Float,
    private val morphDurationMs: Long = 340L
) : ImageButton(context) {

    var isPlayingMorph: Boolean = false
        private set

    private var currentCornerRadius: Float = pausedRadiusPx
    private var radiusAnimator: ValueAnimator? = null

    val morphDrawable = GradientDrawable().apply {
        cornerRadius = pausedRadiusPx
    }

    init {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        background = morphDrawable
        setPlayingMorph(playing = false, animate = false)
        setImageResource(R.drawable.ic_m3_play)
        attachElasticPressFeedback(pressedScale = 0.90f)
    }

    fun applyThemeColors(fillColor: Int, iconTint: Int, strokeWidthPx: Int = 0, strokeColor: Int = 0) {
        morphDrawable.setColor(fillColor)
        if (strokeWidthPx > 0) {
            morphDrawable.setStroke(strokeWidthPx, strokeColor)
        } else {
            morphDrawable.setStroke(0, 0)
        }
        setColorFilter(iconTint)
        invalidate()
    }

    fun setPlayingMorph(playing: Boolean, animate: Boolean = isLaidOut && isAttachedToWindow) {
        val stateChanged = isPlayingMorph != playing
        isPlayingMorph = playing
        val targetRadius = if (playing) playingRadiusPx else pausedRadiusPx

        val targetIcon = if (playing) R.drawable.ic_m3_pause else R.drawable.ic_m3_play
        super.setImageResource(targetIcon)

        if (!animate || !stateChanged) {
            radiusAnimator?.cancel()
            currentCornerRadius = targetRadius
            morphDrawable.cornerRadius = targetRadius
            invalidate()
            return
        }

        radiusAnimator?.cancel()
        val startRadius = currentCornerRadius
        radiusAnimator = ValueAnimator.ofFloat(startRadius, targetRadius).apply {
            duration = morphDurationMs
            interpolator = OvershootInterpolator(1.85f)
            addUpdateListener { anim ->
                val r = (anim.animatedValue as Float).coerceAtLeast(0f)
                currentCornerRadius = r
                morphDrawable.cornerRadius = r
                invalidate()
            }
            start()
        }

        // Rebote sutil de escala coordinado con el cambio de forma
        animate().cancel()
        scaleX = 0.93f
        scaleY = 0.93f
        animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(morphDurationMs)
            .setInterpolator(OvershootInterpolator(2.1f))
            .start()
    }

    override fun setImageResource(resId: Int) {
        when (resId) {
            android.R.drawable.ic_media_play, R.drawable.ic_m3_play ->
                setPlayingMorph(playing = false, animate = isLaidOut && isAttachedToWindow)
            android.R.drawable.ic_media_pause, R.drawable.ic_m3_pause ->
                setPlayingMorph(playing = true, animate = isLaidOut && isAttachedToWindow)
            else -> super.setImageResource(resId)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        radiusAnimator?.cancel()
    }
}

/**
 * Física táctil elástica compartida (scaleX/scaleY al presionar + Overshoot al soltar).
 * No consume los eventos táctiles para convivir con OnClickListener y arrastres del sheet.
 */
@SuppressLint("ClickableViewAccessibility")
fun View.attachElasticPressFeedback(pressedScale: Float = 0.92f) {
    setOnTouchListener { v, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.animate().cancel()
                v.animate()
                    .scaleX(pressedScale)
                    .scaleY(pressedScale)
                    .setDuration(90L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.animate().cancel()
                v.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(260L)
                    .setInterpolator(OvershootInterpolator(2.2f))
                    .start()
            }
        }
        false
    }
}

/**
 * Construye las esquinas asimétricas de una cápsula lateral del Expressive Button Group.
 */
fun createAsymmetricWingRadii(outerRadius: Float, innerRadius: Float, isLeftWing: Boolean): FloatArray {
    return if (isLeftWing) {
        floatArrayOf(
            outerRadius, outerRadius,
            innerRadius, innerRadius,
            innerRadius, innerRadius,
            outerRadius, outerRadius
        )
    } else {
        floatArrayOf(
            innerRadius, innerRadius,
            outerRadius, outerRadius,
            outerRadius, outerRadius,
            innerRadius, innerRadius
        )
    }
}
