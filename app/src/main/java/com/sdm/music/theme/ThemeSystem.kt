package com.sdm.music

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

fun TextView.applyContrastingText(isDark: Boolean) {
    setTextColor(if (isDark) Color.WHITE else Color.BLACK)
    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
}

fun EditText.applyContrastingInput(isDark: Boolean) {
    if (isDark) {
        setTextColor(Color.WHITE)
        setHintTextColor(Color.argb(182, 255, 255, 255))
    } else {
        setTextColor(Color.BLACK)
        setHintTextColor(Color.argb(182, 0, 0, 0))
    }
    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
}

fun View.markSkipMonoTree() {
    setTag(R.id.m3e_skip_mono_tree, true)
}

fun View.applyMonoTextTree(isDark: Boolean) {
    if (this is NowPlayingSheetLayout || tag == "SKIP_MONO_TREE" || getTag(R.id.m3e_skip_mono_tree) == true) return
    val fg = if (isDark) Color.WHITE else Color.BLACK
    when (this) {
        is EditText -> {
            setTextColor(fg)
            setHintTextColor(ColorUtils.setAlphaComponent(fg, 182))
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        is TextView -> {
            setTextColor(fg)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        is ViewGroup -> {
            for (i in 0 until childCount) {
                getChildAt(i)?.applyMonoTextTree(isDark)
            }
        }
    }
}

fun neutralPrimaryInk(t: ThemeColors): Int = if (t.isDark) Color.WHITE else Color.BLACK

fun neutralSecondaryInk(t: ThemeColors, fraction: Float = 0.74f): Int =
    ColorUtils.setAlphaComponent(neutralPrimaryInk(t), (255f * fraction).toInt().coerceIn(0, 255))

fun neutralInvertedBg(t: ThemeColors): Int = if (t.isDark) Color.WHITE else Color.BLACK

fun neutralInvertedInk(t: ThemeColors): Int = if (t.isDark) Color.BLACK else Color.WHITE

fun bestOnColor(bgColor: Int): Int {
    val opaqueBg = ColorUtils.setAlphaComponent(bgColor, 255)
    return if (ColorUtils.calculateContrast(Color.WHITE, opaqueBg) >=
        ColorUtils.calculateContrast(Color.BLACK, opaqueBg)
    ) Color.WHITE else Color.BLACK
}

/**
 * Superficie plana uniforme sin gradientes ni brillos en los bordes.
 * Extiende GradientDrawable para compatibilidad directa con outlineProvider y esquinas segmentadas.
 */
class FrostedGlassDrawable : GradientDrawable()

fun applyFrostedGlassSurface(
    view: View,
    t: ThemeColors,
    dp: (Int) -> Int,
    cornerDp: Float = 24f,
    cornerRadiiPx: FloatArray? = null,
    fillColor: Int = m3SurfaceContainer(t),
    strokeColor: Int = Color.TRANSPARENT,
    strokeDp: Int = 0
): FrostedGlassDrawable {
    val fg = (view.background as? FrostedGlassDrawable) ?: FrostedGlassDrawable().also { view.background = it }
    if (cornerRadiiPx != null) {
        fg.cornerRadii = cornerRadiiPx
    } else {
        fg.cornerRadius = dp(cornerDp.toInt()).toFloat()
    }
    fg.setColor(fillColor)
    if (strokeDp > 0 && Color.alpha(strokeColor) > 0) {
        fg.setStroke(dp(strokeDp).coerceAtLeast(1), strokeColor)
    } else {
        fg.setStroke(0, Color.TRANSPARENT)
    }
    return fg
}

fun expressiveWingBg(t: ThemeColors): Int {
    return if (t.isDark) Color.argb(34, 255, 255, 255) else Color.argb(24, 0, 0, 0)
}

fun expressiveWingIconTint(bgColor: Int, t: ThemeColors): Int {
    return if (Color.alpha(bgColor) >= 210) bestOnColor(bgColor) else neutralPrimaryInk(t)
}

fun expressiveToolbarBg(t: ThemeColors): Int {
    return if (t.isDark) Color.argb(24, 255, 255, 255) else Color.argb(18, 0, 0, 0)
}

fun expressiveToolbarStroke(t: ThemeColors): Int = Color.TRANSPARENT

fun expressivePillBg(t: ThemeColors): Int {
    return if (t.isDark) Color.argb(24, 255, 255, 255) else Color.argb(18, 0, 0, 0)
}

fun expressiveArtistTextColor(t: ThemeColors): Int {
    return neutralSecondaryInk(t, 0.74f)
}

fun expressiveTimeTextColor(t: ThemeColors): Int {
    return neutralSecondaryInk(t, 0.74f)
}

fun expressiveMiniSurfaceFill(t: ThemeColors): Int {
    return if (t.isDark) Color.argb(72, 0, 0, 0) else Color.argb(88, 255, 255, 255)
}

fun expressiveMiniSurfaceStroke(t: ThemeColors): Int = Color.TRANSPARENT

fun m3SurfaceContainer(t: ThemeColors, alpha: Int = if (t.isDark) 64 else 82): Int {
    return if (t.isDark) Color.argb(alpha, 0, 0, 0) else Color.argb(alpha, 255, 255, 255)
}

fun m3SurfaceElevated(t: ThemeColors): Int {
    return if (t.isDark) Color.argb(246, 20, 20, 24) else Color.argb(248, 247, 247, 250)
}

/**
 * Superficie vertical sutilmente teñida con el tema activo para el reproductor flotante expandido:
 * - Oscuro: obsidiana profunda con matiz del tema (~96% opaco), sin colores neón ni saturación agresiva.
 * - Claro: tinte pastel armónico muy suave sobre base clara (~97% opaco), conservando lectura nítida.
 */
fun expressiveExpandedPlayerSurfaceColors(t: ThemeColors): Pair<Int, Int> {
    return if (t.isDark) {
        val rawTint = ColorUtils.blendARGB(t.w1c1, t.accentDark, 0.42f)
        val restrainedTint = calibrateHueColor(
            rawTint,
            minSaturation = 0.24f,
            maxSaturation = 0.46f,
            minLightness = 0.16f,
            maxLightness = 0.30f
        )
        val deepObsidian = ColorUtils.blendARGB(t.bgBase, Color.parseColor("#0B0B10"), 0.56f)
        val topRgb = calibrateWaveLuminance(
            ColorUtils.blendARGB(deepObsidian, restrainedTint, 0.42f),
            minLum = 0.016,
            maxLum = 0.052
        )
        val secondaryTint = ColorUtils.blendARGB(t.w2c2, deepObsidian, 0.62f)
        val bottomRgb = calibrateWaveLuminance(
            ColorUtils.blendARGB(deepObsidian, secondaryTint, 0.28f),
            minLum = 0.008,
            maxLum = 0.026
        )
        ColorUtils.setAlphaComponent(topRgb, 245) to ColorUtils.setAlphaComponent(bottomRgb, 247)
    } else {
        val rawPastel = ColorUtils.blendARGB(t.accentLight, t.w1c1, 0.50f)
        val softPastel = calibrateHueColor(
            rawPastel,
            minSaturation = 0.20f,
            maxSaturation = 0.36f,
            minLightness = 0.84f,
            maxLightness = 0.94f
        )
        val cleanLight = ColorUtils.blendARGB(t.bgBase, Color.parseColor("#FAFAFC"), 0.32f)
        val topRgb = calibrateWaveLuminance(
            ColorUtils.blendARGB(cleanLight, softPastel, 0.62f),
            minLum = 0.78,
            maxLum = 0.91
        )
        val bottomRgb = calibrateWaveLuminance(
            ColorUtils.blendARGB(cleanLight, softPastel, 0.28f),
            minLum = 0.86,
            maxLum = 0.96
        )
        ColorUtils.setAlphaComponent(topRgb, 246) to ColorUtils.setAlphaComponent(bottomRgb, 248)
    }
}

fun m3ElevatedInnerFill(t: ThemeColors, active: Boolean = false): Int {
    return if (t.isDark) {
        Color.argb(if (active) 44 else 22, 255, 255, 255)
    } else {
        Color.argb(if (active) 34 else 18, 0, 0, 0)
    }
}

fun m3SurfaceStroke(t: ThemeColors, focused: Boolean = false): Int = Color.TRANSPARENT

fun m3ActiveRowFill(t: ThemeColors): Int {
    return if (t.isDark) Color.argb(44, 255, 255, 255) else Color.argb(34, 0, 0, 0)
}

fun m3InputBg(t: ThemeColors): Int {
    return if (t.isDark) Color.argb(64, 0, 0, 0) else Color.argb(82, 255, 255, 255)
}

fun m3ChipBg(t: ThemeColors, active: Boolean): Int {
    return if (active) {
        neutralInvertedBg(t)
    } else {
        if (t.isDark) Color.argb(28, 255, 255, 255) else Color.argb(22, 0, 0, 0)
    }
}

fun m3SegmentedCornerRadii(index: Int, count: Int, outerPx: Float, innerPx: Float): FloatArray {
    if (count <= 1) {
        return FloatArray(8) { outerPx }
    }
    return when (index) {
        0 -> floatArrayOf(outerPx, outerPx, outerPx, outerPx, innerPx, innerPx, innerPx, innerPx)
        count - 1 -> floatArrayOf(innerPx, innerPx, innerPx, innerPx, outerPx, outerPx, outerPx, outerPx)
        else -> FloatArray(8) { innerPx }
    }
}

fun applyM3SegmentedBackground(
    view: View,
    index: Int,
    count: Int,
    t: ThemeColors,
    dp: (Int) -> Int,
    isActive: Boolean = false,
    outerDp: Int = 22,
    innerDp: Int = 8,
    onElevatedSurface: Boolean = false
): FrostedGlassDrawable {
    val radii = m3SegmentedCornerRadii(index, count, dp(outerDp).toFloat(), dp(innerDp).toFloat())
    val fill = if (onElevatedSurface) {
        m3ElevatedInnerFill(t, active = isActive)
    } else {
        if (isActive) m3ActiveRowFill(t) else m3SurfaceContainer(t)
    }
    return applyFrostedGlassSurface(
        view = view,
        t = t,
        dp = dp,
        cornerRadiiPx = radii,
        fillColor = fill,
        strokeColor = Color.TRANSPARENT,
        strokeDp = 0
    )
}

fun styleM3Switch(sw: android.widget.Switch, t: ThemeColors) {
    val thumbChecked = neutralInvertedInk(t)
    val thumbUnchecked = if (t.isDark) Color.argb(220, 255, 255, 255) else Color.argb(190, 0, 0, 0)
    val trackChecked = neutralInvertedBg(t)
    val trackUnchecked = if (t.isDark) Color.argb(66, 255, 255, 255) else Color.argb(56, 0, 0, 0)
    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
    sw.thumbTintList = android.content.res.ColorStateList(states, intArrayOf(thumbChecked, thumbUnchecked))
    sw.trackTintList = android.content.res.ColorStateList(states, intArrayOf(trackChecked, trackUnchecked))
}

data class ThemeColors(val bgBase: Int, val w1c1: Int, val w1c2: Int, val w2c1: Int, val w2c2: Int, val w3c: Int, val textPrimary: Int, val textSecondary: Int, val accent: Int, val accentDark: Int, val accentLight: Int, val cardBg: Int, val navBg: Int, val isDark: Boolean)

val THEMES = mapOf(
    "Blanco con rojo" to ThemeColors(Color.parseColor("#FFF7F8"), Color.parseColor("#FFCDD2"), Color.parseColor("#FFE0E4"), Color.parseColor("#FFB3BA"), Color.parseColor("#FFD6DC"), Color.parseColor("#FFEBEE"), Color.BLACK, Color.BLACK, Color.parseColor("#D50000"), Color.parseColor("#B71C1C"), Color.parseColor("#FFCDD2"), Color.parseColor("#FFFFFF"), Color.parseColor("#38FFFFFF"), false),
    "Negro con rojo" to ThemeColors(Color.parseColor("#101014"), Color.parseColor("#880E4F"), Color.parseColor("#4A0000"), Color.parseColor("#B71C1C"), Color.parseColor("#220000"), Color.parseColor("#3E0000"), Color.WHITE, Color.WHITE, Color.parseColor("#FF3D3D"), Color.parseColor("#B71C1C"), Color.parseColor("#6E1028"), Color.parseColor("#2A2A2A"), Color.parseColor("#36000000"), true),
    "Blanco con negro" to ThemeColors(Color.parseColor("#FBFDFB"), Color.parseColor("#E0E0E0"), Color.parseColor("#EEEEEE"), Color.parseColor("#BDBDBD"), Color.parseColor("#D8D8D8"), Color.parseColor("#F2F2F2"), Color.BLACK, Color.BLACK, Color.parseColor("#424242"), Color.parseColor("#212121"), Color.parseColor("#E0E0E0"), Color.parseColor("#FFFFFF"), Color.parseColor("#38FFFFFF"), false),
    "Negro con morado" to ThemeColors(Color.parseColor("#101014"), Color.parseColor("#4A148C"), Color.parseColor("#311B92"), Color.parseColor("#7B1FA2"), Color.parseColor("#12005E"), Color.parseColor("#2A0054"), Color.WHITE, Color.WHITE, Color.parseColor("#AB47BC"), Color.parseColor("#8E24AA"), Color.parseColor("#4A148C"), Color.parseColor("#2A2A2A"), Color.parseColor("#36000000"), true),
    "Blanco con morado" to ThemeColors(Color.parseColor("#F7F3FF"), Color.parseColor("#D1C4E9"), Color.parseColor("#E1BEE7"), Color.parseColor("#CE93D8"), Color.parseColor("#E4D7F5"), Color.parseColor("#EFE5FD"), Color.BLACK, Color.BLACK, Color.parseColor("#8E24AA"), Color.parseColor("#4A148C"), Color.parseColor("#E1BEE7"), Color.parseColor("#FFFFFF"), Color.parseColor("#38FFFFFF"), false),
    "Negro con verde" to ThemeColors(Color.parseColor("#101014"), Color.parseColor("#1B5E20"), Color.parseColor("#003300"), Color.parseColor("#2E7D32"), Color.parseColor("#001100"), Color.parseColor("#002200"), Color.WHITE, Color.WHITE, Color.parseColor("#4CAF50"), Color.parseColor("#388E3C"), Color.parseColor("#1B5E20"), Color.parseColor("#2A2A2A"), Color.parseColor("#36000000"), true),
    "Blanco con verde" to ThemeColors(Color.parseColor("#F2FDF5"), Color.parseColor("#C8E6C9"), Color.parseColor("#DCEDC8"), Color.parseColor("#A5D6A7"), Color.parseColor("#C9F2CE"), Color.parseColor("#E8F5E9"), Color.BLACK, Color.BLACK, Color.parseColor("#388E3C"), Color.parseColor("#1B5E20"), Color.parseColor("#C8E6C9"), Color.parseColor("#FFFFFF"), Color.parseColor("#38FFFFFF"), false)
)

class WaveMeshGradientView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var time = 0f
    var theme: ThemeColors = THEMES["Blanco con rojo"]!!
    var bassEnergy: Float = 0f
    var midEnergy: Float = 0f

    private val handlerAnim = Handler(Looper.getMainLooper())
    private val runnable = object : Runnable {
        override fun run() {
            time += 0.02f + (bassEnergy * 0.032f)
            bassEnergy = (bassEnergy * 0.88f).let { if (it < 0.005f) 0f else it }
            midEnergy = (midEnergy * 0.90f).let { if (it < 0.005f) 0f else it }
            invalidate()
            handlerAnim.postDelayed(this, 30)
        }
    }
    init { handlerAnim.post(runnable) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return
        canvas.drawColor(theme.bgBase)

        val r1 = w * (0.65f + bassEnergy * 0.18f)
        val cx1 = w * 0.3f + sin(time) * (120f + bassEnergy * 45f)
        val cy1 = h * 0.5f + sin(time * 0.8f) * 180f
        paint.shader = RadialGradient(cx1, cy1, r1, intArrayOf(theme.w1c1, theme.w1c2, Color.TRANSPARENT), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx1, cy1, r1, paint)

        val r2 = w * (0.60f + midEnergy * 0.16f)
        val cx2 = w * 0.8f + sin(time * 1.2f) * 100f
        val cy2 = h * 0.25f + sin(time * 0.5f) * (150f + midEnergy * 35f)
        paint.shader = RadialGradient(cx2, cy2, r2, intArrayOf(theme.w2c1, theme.w2c2, Color.TRANSPARENT), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx2, cy2, r2, paint)

        val r3 = w * (0.55f + bassEnergy * 0.12f)
        val cx3 = w * 0.7f + sin(time * 0.7f) * 140f
        val cy3 = h * 0.8f + sin(time * 1.1f) * 120f
        paint.shader = RadialGradient(cx3, cy3, r3, intArrayOf(theme.w3c, Color.TRANSPARENT), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx3, cy3, r3, paint)
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); handlerAnim.removeCallbacks(runnable) }
}

class WavyDownloadProgressView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val waveGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 9f * density
        strokeCap = Paint.Cap.ROUND
        alpha = 70
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val wavePath = Path()

    private var trackColor: Int = Color.parseColor("#FFCDD2")
    private var waveColor: Int = Color.parseColor("#D50000")
    private var thumbColor: Int = Color.parseColor("#B71C1C")

    private var isIndeterminateMode: Boolean = true
    private var targetProgress: Float = 0f
    private var displayProgress: Float = 0f
    private var phase: Float = 0f
    private var slideOffset: Float = 0f
    private var animRunning: Boolean = false

    private val handlerAnim = Handler(Looper.getMainLooper())
    private val animRunnable = object : Runnable {
        override fun run() {
            if (!animRunning) return
            phase += 0.22f
            if (isIndeterminateMode) {
                slideOffset = (slideOffset + 0.022f) % 1.4f
            } else {
                displayProgress += (targetProgress - displayProgress) * 0.25f
                if (kotlin.math.abs(targetProgress - displayProgress) < 0.002f) {
                    displayProgress = targetProgress
                }
            }
            invalidate()
            handlerAnim.postDelayed(this, 24L)
        }
    }

    init {
        applyPalette()
    }

    fun setColors(track: Int, wave: Int, thumb: Int) {
        trackColor = track
        waveColor = wave
        thumbColor = thumb
        applyPalette()
        invalidate()
    }

    private fun applyPalette() {
        trackPaint.color = ColorUtils.setAlphaComponent(trackColor, 150)
        wavePaint.color = waveColor
        waveGlowPaint.color = ColorUtils.setAlphaComponent(waveColor, 72)
        thumbPaint.color = thumbColor
    }

    fun setIndeterminate() {
        isIndeterminateMode = true
        targetProgress = 0f
        displayProgress = 0f
        ensureAnimationState()
        invalidate()
    }

    fun setProgressPercent(percent: Int) {
        val normalized = (percent.coerceIn(0, 100) / 100f)
        if (isIndeterminateMode) {
            isIndeterminateMode = false
            displayProgress = normalized
        }
        targetProgress = maxOf(targetProgress, normalized)
        ensureAnimationState()
        invalidate()
    }

    fun reset() {
        isIndeterminateMode = false
        targetProgress = 0f
        displayProgress = 0f
        slideOffset = 0f
        stopAnimation()
        invalidate()
    }

    private fun ensureAnimationState() {
        val shouldRun = isAttachedToWindow && visibility == VISIBLE
        if (shouldRun && !animRunning) {
            animRunning = true
            handlerAnim.removeCallbacks(animRunnable)
            handlerAnim.post(animRunnable)
        } else if (!shouldRun && animRunning) {
            stopAnimation()
        }
    }

    private fun stopAnimation() {
        animRunning = false
        handlerAnim.removeCallbacks(animRunnable)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureAnimationState()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        ensureAnimationState()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padX = 8f * density
        val usableW = (w - padX * 2f).coerceAtLeast(1f)
        val centerY = h / 2f
        val maxAmp = min(4.2f * density, h * 0.28f)
        val freq = 0.065f / density.coerceAtLeast(1f)

        // Pista completa en accentLight
        canvas.drawLine(padX, centerY, w - padX, centerY, trackPaint)

        if (isIndeterminateMode) {
            val segW = usableW * 0.34f
            val rawStart = padX + (slideOffset - 0.34f) * usableW
            val segStart = rawStart.coerceIn(padX, w - padX)
            val segEnd = (rawStart + segW).coerceIn(padX, w - padX)
            if (segEnd > segStart + 2f) {
                wavePath.reset()
                var x = segStart
                val firstY = centerY + sin((x * freq) + phase) * maxAmp
                wavePath.moveTo(x, firstY)
                x += 4f
                while (x <= segEnd) {
                    wavePath.lineTo(x, centerY + sin((x * freq) + phase) * maxAmp)
                    x += 4f
                }
                val endY = centerY + sin((segEnd * freq) + phase) * maxAmp
                wavePath.lineTo(segEnd, endY)
                canvas.drawPath(wavePath, waveGlowPaint)
                canvas.drawPath(wavePath, wavePaint)
                canvas.drawCircle(segEnd, endY, 4.5f * density, thumbPaint)
            }
            return
        }

        val frac = displayProgress.coerceIn(0f, 1f)
        val endX = padX + usableW * frac
        if (endX > padX + 1f) {
            wavePath.reset()
            var x = padX
            wavePath.moveTo(x, centerY + sin((x * freq) + phase) * maxAmp)
            x += 4f
            while (x <= endX) {
                wavePath.lineTo(x, centerY + sin((x * freq) + phase) * maxAmp)
                x += 4f
            }
            val endY = centerY + sin((endX * freq) + phase) * maxAmp
            wavePath.lineTo(endX, endY)
            canvas.drawPath(wavePath, waveGlowPaint)
            canvas.drawPath(wavePath, wavePaint)
            canvas.drawCircle(endX, endY, 5.2f * density, thumbPaint)
        } else {
            canvas.drawCircle(padX, centerY, 4.5f * density, thumbPaint)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopAnimation()
    }
}

class RadialLikeButton(context: Context) : View(context) {
    var isLiked: Boolean = false
        private set

    /** Activa el modo compacto de barra flotante (cápsula + icono de corazón con onda radial). */
    var isToolbarPillMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var themeColors: ThemeColors? = null
        set(value) {
            field = value
            invalidate()
        }

    var onToggleLike: ((Boolean) -> Unit)? = null
    var onClickAction: (() -> Unit)? = null
    var lockLikedOnTap: Boolean = false

    private val density = context.resources.displayMetrics.density
    private var touchX: Float = 0f
    private var touchY: Float = 0f
    private var hasTouchPoint: Boolean = false
    private var rippleRadius: Float = 0f
    private var currentMaxRadius: Float = 0f
    private var activeAnimator: ValueAnimator? = null

    private val clipPath = Path()
    private val waveCirclePath = Path()
    private val heartPath = Path()
    private val pillRect = RectF()

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val waveRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 10f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 33f
        typeface = Typeface.DEFAULT_BOLD
    }
    private val heartOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val heartFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    init {
        isClickable = true
        isFocusable = true
    }

    private fun computeMaxRadiusFrom(cx: Float, cy: Float): Float {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        return maxOf(
            hypot(cx, cy),
            hypot(w - cx, cy),
            hypot(cx, h - cy),
            hypot(w - cx, h - cy)
        )
    }

    fun setLikedState(liked: Boolean, animate: Boolean = false) {
        activeAnimator?.cancel()
        isLiked = liked
        val cx = if (hasTouchPoint) touchX else width / 2f
        val cy = if (hasTouchPoint) touchY else height / 2f
        val maxRadius = computeMaxRadiusFrom(cx, cy)
        currentMaxRadius = maxRadius
        if (!animate || width <= 0 || height <= 0) {
            hasTouchPoint = false
            rippleRadius = if (liked) 9999f else 0f
            invalidate()
            return
        }
        val startR = if (liked) 0f else maxRadius
        val endR = if (liked) maxRadius else 0f
        activeAnimator = ValueAnimator.ofFloat(startR, endR).apply {
            duration = 420L
            interpolator = android.view.animation.DecelerateInterpolator(1.5f)
            addUpdateListener {
                rippleRadius = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun updateHeartPath(cx: Float, cy: Float, size: Float) {
        heartPath.reset()
        val s = size * 0.5f
        val topY = cy - s * 0.42f
        heartPath.moveTo(cx, cy + s * 0.88f)
        heartPath.cubicTo(
            cx - s * 1.18f, cy + s * 0.14f,
            cx - s * 1.08f, topY - s * 0.72f,
            cx, topY - s * 0.16f
        )
        heartPath.cubicTo(
            cx + s * 1.08f, topY - s * 0.72f,
            cx + s * 1.18f, cy + s * 0.14f,
            cx, cy + s * 0.88f
        )
        heartPath.close()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                touchX = event.x.coerceIn(0f, width.toFloat())
                touchY = event.y.coerceIn(0f, height.toFloat())
                hasTouchPoint = true
                if (isToolbarPillMode) {
                    animate().cancel()
                    animate().scaleX(0.90f).scaleY(0.90f).setDuration(90L)
                        .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.x < -30f || event.x > width + 30f || event.y < -30f || event.y > height + 30f) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val inside = event.x in -30f..(width + 30f) && event.y in -30f..(height + 30f)
                if (isToolbarPillMode) {
                    animate().cancel()
                    animate().scaleX(1f).scaleY(1f).setDuration(260L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start()
                }
                if (!inside) return true

                if (lockLikedOnTap && isLiked) {
                    rippleRadius = 9999f
                    invalidate()
                    onClickAction?.invoke()
                    return true
                }

                isLiked = !isLiked
                val cx = if (hasTouchPoint) touchX else width / 2f
                val cy = if (hasTouchPoint) touchY else height / 2f
                val maxRadius = computeMaxRadiusFrom(cx, cy)
                currentMaxRadius = maxRadius

                activeAnimator?.cancel()
                activeAnimator = ValueAnimator.ofFloat(
                    if (isLiked) 0f else maxRadius,
                    if (isLiked) maxRadius else 0f
                ).apply {
                    duration = 420L
                    interpolator = android.view.animation.DecelerateInterpolator(1.5f)
                    addUpdateListener {
                        rippleRadius = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
                onToggleLike?.invoke(isLiked)
                onClickAction?.invoke()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (isToolbarPillMode) {
                    animate().cancel()
                    animate().scaleX(1f).scaleY(1f).setDuration(220L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.8f)).start()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val isDark = themeColors?.isDark ?: true
        val primaryInk = if (isDark) Color.WHITE else Color.BLACK
        val invertedInk = if (isDark) Color.BLACK else Color.WHITE

        if (isToolbarPillMode) {
            val inset = 1f * density
            val corner = min(w, h) * 0.5f
            pillRect.set(inset, inset, w - inset, h - inset)

            fillPaint.color = primaryInk
            val cx = if (hasTouchPoint) touchX else w / 2f
            val cy = if (hasTouchPoint) touchY else h / 2f
            val maxR = if (currentMaxRadius > 0f) currentMaxRadius else computeMaxRadiusFrom(cx, cy)
            val drawRadius = if (rippleRadius >= 9999f) maxR else rippleRadius

            clipPath.reset()
            clipPath.addRoundRect(pillRect, corner, corner, Path.Direction.CW)

            val iconSize = min(w, h) * 0.48f
            updateHeartPath(w / 2f, h / 2f, iconSize)

            heartOutlinePaint.color = ColorUtils.setAlphaComponent(primaryInk, 224)
            canvas.drawPath(heartPath, heartOutlinePaint)

            if (drawRadius > 0f) {
                canvas.save()
                canvas.clipPath(clipPath)
                canvas.drawCircle(cx, cy, drawRadius, fillPaint)

                if (drawRadius < maxR - 1f) {
                    val progress = (drawRadius / maxR).coerceIn(0f, 1f)
                    val ringAlpha = ((1f - progress) * 140f).toInt().coerceIn(0, 140)
                    waveRingPaint.color = ColorUtils.setAlphaComponent(primaryInk, ringAlpha)
                    canvas.drawCircle(cx, cy, drawRadius, waveRingPaint)
                }

                waveCirclePath.reset()
                waveCirclePath.addCircle(cx, cy, drawRadius, Path.Direction.CW)
                canvas.clipPath(waveCirclePath)
                heartFillPaint.color = invertedInk
                canvas.drawPath(heartPath, heartFillPaint)
                canvas.restore()
            }
            return
        }

        val inset = strokePaint.strokeWidth / 2f
        pillRect.set(inset, inset, w - inset, h - inset)

        strokePaint.color = primaryInk
        fillPaint.color = primaryInk
        canvas.drawRoundRect(pillRect, 40f, 40f, strokePaint)

        val cx = if (hasTouchPoint) touchX else w / 2f
        val cy = if (hasTouchPoint) touchY else h / 2f
        val maxR = if (currentMaxRadius > 0f) currentMaxRadius else computeMaxRadiusFrom(cx, cy)
        val drawRadius = if (rippleRadius >= 9999f) maxR else rippleRadius

        clipPath.reset()
        clipPath.addRoundRect(pillRect, 40f, 40f, Path.Direction.CW)

        val textY = (h / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)

        textPaint.color = primaryInk
        textPaint.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        canvas.drawText("LIKE", w / 2f, textY, textPaint)

        if (drawRadius > 0f) {
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawCircle(cx, cy, drawRadius, fillPaint)

            if (drawRadius < maxR - 1f) {
                val progress = (drawRadius / maxR).coerceIn(0f, 1f)
                val ringAlpha = ((1f - progress) * 140f).toInt().coerceIn(0, 140)
                waveRingPaint.color = ColorUtils.setAlphaComponent(primaryInk, ringAlpha)
                canvas.drawCircle(cx, cy, drawRadius, waveRingPaint)
            }

            waveCirclePath.reset()
            waveCirclePath.addCircle(cx, cy, drawRadius, Path.Direction.CW)
            canvas.clipPath(waveCirclePath)
            textPaint.color = invertedInk
            textPaint.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            canvas.drawText("LIKE", w / 2f, textY, textPaint)
            canvas.restore()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        activeAnimator?.cancel()
    }
}

fun getGlassDrawable(isDark: Boolean): FrostedGlassDrawable {
    val glassColor = if (isDark) Color.argb(64, 0, 0, 0) else Color.argb(82, 255, 255, 255)
    return FrostedGlassDrawable().apply {
        setColor(glassColor)
        cornerRadius = 30f
        setStroke(0, Color.TRANSPARENT)
    }
}

enum class DynamicThemeMode(val prefKey: String, val displayName: String) {
    OFF("OFF", "Fijo"),
    DARK("DYNAMIC_DARK", "Tema dinámico (Oscuro)"),
    LIGHT("DYNAMIC_LIGHT", "Tema dinámico (Claro)");

    val isDynamic: Boolean get() = this != OFF
    val forcedDark: Boolean get() = this != LIGHT

    companion object {
        fun fromPref(value: String?): DynamicThemeMode = when (value) {
            LIGHT.prefKey, LIGHT.displayName -> LIGHT
            DARK.prefKey, DARK.displayName, "Tema dinámico" -> DARK
            else -> OFF
        }
    }
}

private fun calibrateHueColor(
    rawColor: Int,
    minSaturation: Float,
    maxSaturation: Float,
    minLightness: Float,
    maxLightness: Float
): Int {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(rawColor, hsl)
    hsl[1] = if (hsl[1] < 0.08f) hsl[1].coerceAtMost(0.10f) else hsl[1].coerceIn(minSaturation, maxSaturation)
    hsl[2] = hsl[2].coerceIn(minLightness, maxLightness)
    return ColorUtils.HSLToColor(hsl)
}

private fun calibrateWaveLuminance(rawColor: Int, minLum: Double, maxLum: Double): Int {
    val currentLum = ColorUtils.calculateLuminance(rawColor)
    if (currentLum in minLum..maxLum) return rawColor
    val targetLum = currentLum.coerceIn(minLum, maxLum)
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(rawColor, hsl)
    var lo = 0f
    var hi = 1f
    for (i in 0 until 14) {
        val mid = (lo + hi) * 0.5f
        hsl[2] = mid
        val cand = ColorUtils.HSLToColor(hsl)
        if (ColorUtils.calculateLuminance(cand) < targetLum) lo = mid else hi = mid
    }
    hsl[2] = (lo + hi) * 0.5f
    return ColorUtils.HSLToColor(hsl)
}

/**
 * Construye una paleta completa manteniendo los matices extraídos de carátula o video,
 * calibrando luminancia de ondas para contraste impecable en modos Oscuro y Claro.
 */
fun buildDynamicThemeColors(
    primaryColor: Int,
    secondaryColor: Int,
    forceDark: Boolean
): ThemeColors {
    val tunedPrimary = if (forceDark) {
        val hueTuned = calibrateHueColor(primaryColor, minSaturation = 0.42f, maxSaturation = 0.92f, minLightness = 0.46f, maxLightness = 0.68f)
        calibrateWaveLuminance(hueTuned, minLum = 0.16, maxLum = 0.52)
    } else {
        val hueTuned = calibrateHueColor(primaryColor, minSaturation = 0.42f, maxSaturation = 0.90f, minLightness = 0.34f, maxLightness = 0.52f)
        calibrateWaveLuminance(hueTuned, minLum = 0.10, maxLum = 0.36)
    }
    val tunedSecondary = if (forceDark) {
        calibrateHueColor(secondaryColor, minSaturation = 0.32f, maxSaturation = 0.85f, minLightness = 0.24f, maxLightness = 0.46f)
    } else {
        calibrateHueColor(secondaryColor, minSaturation = 0.30f, maxSaturation = 0.82f, minLightness = 0.60f, maxLightness = 0.82f)
    }

    val bgBase = if (forceDark) {
        calibrateWaveLuminance(
            ColorUtils.blendARGB(tunedSecondary, Color.parseColor("#0E0E12"), 0.82f),
            minLum = 0.004,
            maxLum = 0.022
        )
    } else {
        calibrateWaveLuminance(
            ColorUtils.blendARGB(tunedSecondary, Color.parseColor("#FAFAFC"), 0.84f),
            minLum = 0.86,
            maxLum = 0.96
        )
    }

    val cardBg = if (forceDark) Color.argb(64, 0, 0, 0) else Color.argb(82, 255, 255, 255)
    val navBg = if (forceDark) Color.argb(72, 0, 0, 0) else Color.argb(88, 255, 255, 255)

    val accentLight = if (forceDark) {
        ColorUtils.blendARGB(tunedPrimary, Color.parseColor("#24242A"), 0.54f)
    } else {
        ColorUtils.blendARGB(tunedPrimary, Color.WHITE, 0.58f)
    }

    val accentDark = if (forceDark) {
        ColorUtils.blendARGB(tunedPrimary, Color.BLACK, 0.32f)
    } else {
        ColorUtils.blendARGB(tunedPrimary, Color.BLACK, 0.26f)
    }

    val w1c1Raw = ColorUtils.blendARGB(tunedPrimary, tunedSecondary, 0.32f)
    val w1c2Raw = ColorUtils.blendARGB(tunedPrimary, bgBase, 0.38f)
    val w2c1Raw = ColorUtils.blendARGB(tunedSecondary, tunedPrimary, 0.38f)
    val w2c2Raw = ColorUtils.blendARGB(tunedSecondary, bgBase, 0.45f)
    val w3cRaw = ColorUtils.blendARGB(tunedSecondary, bgBase, 0.64f)

    val (w1c1, w1c2, w2c1, w2c2, w3c) = if (forceDark) {
        listOf(
            calibrateWaveLuminance(w1c1Raw, 0.04, 0.13),
            calibrateWaveLuminance(w1c2Raw, 0.025, 0.09),
            calibrateWaveLuminance(w2c1Raw, 0.035, 0.12),
            calibrateWaveLuminance(w2c2Raw, 0.02, 0.08),
            calibrateWaveLuminance(w3cRaw, 0.015, 0.065)
        )
    } else {
        listOf(
            calibrateWaveLuminance(w1c1Raw, 0.52, 0.72),
            calibrateWaveLuminance(w1c2Raw, 0.62, 0.80),
            calibrateWaveLuminance(w2c1Raw, 0.50, 0.70),
            calibrateWaveLuminance(w2c2Raw, 0.60, 0.78),
            calibrateWaveLuminance(w3cRaw, 0.68, 0.86)
        )
    }

    val textPrimary = if (forceDark) Color.WHITE else Color.BLACK
    val textSecondary = if (forceDark) Color.WHITE else Color.BLACK

    return ThemeColors(
        bgBase = bgBase,
        w1c1 = w1c1,
        w1c2 = w1c2,
        w2c1 = w2c1,
        w2c2 = w2c2,
        w3c = w3c,
        textPrimary = textPrimary,
        textSecondary = textSecondary,
        accent = tunedPrimary,
        accentDark = accentDark,
        accentLight = accentLight,
        cardBg = cardBg,
        navBg = navBg,
        isDark = forceDark
    )
}

/**
 * Extrae un tema dinámico de la carátula respetando la variante elegida (Claro u Oscuro).
 */
fun Context.extraerTemaDinamicoDeCaratula(
    bitmap: Bitmap,
    scope: CoroutineScope,
    dynamicThemeMode: DynamicThemeMode,
    onThemeReady: (ThemeColors) -> Unit
) {
    if (!dynamicThemeMode.isDynamic) return
    scope.launch(Dispatchers.IO) {
        try {
            val scaledBmp = Bitmap.createScaledBitmap(bitmap, 150, 150, true)
            val palette = Palette.from(scaledBmp).generate()

            val primarySwatch = palette.vibrantSwatch ?: palette.dominantSwatch ?: return@launch
            val secondarySwatch = palette.mutedSwatch ?: palette.darkVibrantSwatch

            val primaryColor = primarySwatch.rgb
            val secondaryColor = secondarySwatch?.rgb ?: primaryColor
            val dynamicTheme = buildDynamicThemeColors(primaryColor, secondaryColor, dynamicThemeMode.forcedDark)

            withContext(Dispatchers.Main) {
                onThemeReady(dynamicTheme)
            }
        } catch (_: Exception) {
        }
    }
}
