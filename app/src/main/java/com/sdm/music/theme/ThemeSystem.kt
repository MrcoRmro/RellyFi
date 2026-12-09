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
    if (isDark) {
        setTextColor(Color.WHITE)
        setShadowLayer(4f, 0f, 0f, Color.BLACK)
    } else {
        setTextColor(Color.BLACK)
        setShadowLayer(4f, 0f, 0f, Color.WHITE)
    }
}

fun EditText.applyContrastingInput(isDark: Boolean) {
    if (isDark) {
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#99FFFFFF"))
        setShadowLayer(4f, 0f, 0f, Color.BLACK)
    } else {
        setTextColor(Color.BLACK)
        setHintTextColor(Color.parseColor("#99000000"))
        setShadowLayer(4f, 0f, 0f, Color.WHITE)
    }
}

fun View.applyMonoTextTree(isDark: Boolean) {
    val fg = if (isDark) Color.WHITE else Color.BLACK
    when (this) {
        is EditText -> {
            setTextColor(fg)
            setHintTextColor(fg)
        }
        is TextView -> {
            setTextColor(fg)
        }
        is ViewGroup -> {
            for (i in 0 until childCount) {
                getChildAt(i)?.applyMonoTextTree(isDark)
            }
        }
    }
}

data class ThemeColors(val bgBase: Int, val w1c1: Int, val w1c2: Int, val w2c1: Int, val w2c2: Int, val w3c: Int, val textPrimary: Int, val textSecondary: Int, val accent: Int, val accentDark: Int, val accentLight: Int, val cardBg: Int, val navBg: Int, val isDark: Boolean)

val THEMES = mapOf(
    "Blanco con rojo" to ThemeColors(Color.parseColor("#FFF5F5"), Color.parseColor("#FF8A80"), Color.parseColor("#FF80AB"), Color.parseColor("#D50000"), Color.parseColor("#880E4F"), Color.parseColor("#FFCDD2"), Color.BLACK, Color.BLACK, Color.parseColor("#D50000"), Color.parseColor("#B71C1C"), Color.parseColor("#FFCDD2"), Color.parseColor("#FFFFFF"), Color.parseColor("#E6FFFFFF"), false),
    "Negro con rojo" to ThemeColors(Color.parseColor("#121212"), Color.parseColor("#880E4F"), Color.parseColor("#4A0000"), Color.parseColor("#D50000"), Color.parseColor("#220000"), Color.parseColor("#3E0000"), Color.WHITE, Color.WHITE, Color.parseColor("#D50000"), Color.parseColor("#B71C1C"), Color.parseColor("#880E4F"), Color.parseColor("#2A2A2A"), Color.parseColor("#CC121212"), true),
    "Blanco con negro" to ThemeColors(Color.parseColor("#FBFDFB"), Color.parseColor("#E0E0E0"), Color.parseColor("#BDBDBD"), Color.parseColor("#757575"), Color.parseColor("#424242"), Color.parseColor("#EEEEEE"), Color.BLACK, Color.BLACK, Color.parseColor("#424242"), Color.parseColor("#212121"), Color.parseColor("#E0E0E0"), Color.parseColor("#FFFFFF"), Color.parseColor("#E6FFFFFF"), false),
    "Negro con morado" to ThemeColors(Color.parseColor("#121212"), Color.parseColor("#4A148C"), Color.parseColor("#311B92"), Color.parseColor("#7B1FA2"), Color.parseColor("#12005E"), Color.parseColor("#2A0054"), Color.WHITE, Color.WHITE, Color.parseColor("#AB47BC"), Color.parseColor("#8E24AA"), Color.parseColor("#4A148C"), Color.parseColor("#2A2A2A"), Color.parseColor("#CC121212"), true),
    "Blanco con morado" to ThemeColors(Color.parseColor("#F4F0FF"), Color.parseColor("#B39DDB"), Color.parseColor("#CE93D8"), Color.parseColor("#6A1B9A"), Color.parseColor("#4A148C"), Color.parseColor("#E1BEE7"), Color.BLACK, Color.BLACK, Color.parseColor("#8E24AA"), Color.parseColor("#4A148C"), Color.parseColor("#E1BEE7"), Color.parseColor("#FFFFFF"), Color.parseColor("#E6FFFFFF"), false),
    "Negro con verde" to ThemeColors(Color.parseColor("#121212"), Color.parseColor("#1B5E20"), Color.parseColor("#003300"), Color.parseColor("#2E7D32"), Color.parseColor("#001100"), Color.parseColor("#002200"), Color.WHITE, Color.WHITE, Color.parseColor("#4CAF50"), Color.parseColor("#388E3C"), Color.parseColor("#1B5E20"), Color.parseColor("#2A2A2A"), Color.parseColor("#CC121212"), true),
    "Blanco con verde" to ThemeColors(Color.parseColor("#F0FDF4"), Color.parseColor("#A5D6A7"), Color.parseColor("#81C784"), Color.parseColor("#2E7D32"), Color.parseColor("#1B5E20"), Color.parseColor("#C8E6C9"), Color.BLACK, Color.BLACK, Color.parseColor("#388E3C"), Color.parseColor("#1B5E20"), Color.parseColor("#C8E6C9"), Color.parseColor("#FFFFFF"), Color.parseColor("#E6FFFFFF"), false)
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

class WaveFillView(context: Context) : View(context) {
    var progress: Float = 0f; set(value) { field = value; invalidate() }
    var themeColor: Int = Color.BLUE; set(value) { field = value; paint.color = value; paint.alpha = 90; invalidate() }
    private var phase = 0f; private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = 90 }; private val path = Path()
    private val handlerAnim = Handler(Looper.getMainLooper()); private val runnable = object : Runnable { override fun run() { if (progress > 0f) { phase += 0.15f; invalidate() }; handlerAnim.postDelayed(this, 30) } }
    init { handlerAnim.post(runnable) }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas); if (progress <= 0f) return; val w = width.toFloat(); val h = height.toFloat(); if (w == 0f || h == 0f) return
        val fillW = w * progress; path.reset(); path.moveTo(0f, h); var y = h; while (y >= 0f) { path.lineTo(min(fillW + sin((y * 0.08f) + phase) * 15f, w), y); y -= 4f }; path.lineTo(0f, 0f); path.close(); canvas.drawPath(path, paint)
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); handlerAnim.removeCallbacks(runnable) }
}

class RadialLikeButton(context: Context) : View(context) {
    var isLiked: Boolean = false
        private set

    var themeColors: ThemeColors? = null
        set(value) {
            field = value
            invalidate()
        }

    var onToggleLike: ((Boolean) -> Unit)? = null
    var onClickAction: (() -> Unit)? = null

    private var touchX: Float = 0f
    private var touchY: Float = 0f
    private var hasTouchPoint: Boolean = false
    private var rippleRadius: Float = 0f
    private var currentMaxRadius: Float = 0f
    private var activeAnimator: ValueAnimator? = null

    private val clipPath = Path()
    private val waveCirclePath = Path()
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
            duration = 440L
            interpolator = android.view.animation.DecelerateInterpolator(1.5f)
            addUpdateListener {
                rippleRadius = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                touchX = event.x.coerceIn(0f, width.toFloat())
                touchY = event.y.coerceIn(0f, height.toFloat())
                hasTouchPoint = true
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
                if (!inside) return true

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
                    duration = 440L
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

        val inset = strokePaint.strokeWidth / 2f
        pillRect.set(inset, inset, w - inset, h - inset)

        val accentColor = themeColors?.accent ?: Color.RED
        val isDark = themeColors?.isDark ?: true
        strokePaint.color = accentColor
        fillPaint.color = accentColor
        canvas.drawRoundRect(pillRect, 40f, 40f, strokePaint)

        val cx = if (hasTouchPoint) touchX else w / 2f
        val cy = if (hasTouchPoint) touchY else h / 2f
        val maxR = if (currentMaxRadius > 0f) currentMaxRadius else computeMaxRadiusFrom(cx, cy)
        val drawRadius = if (rippleRadius >= 9999f) maxR else rippleRadius

        clipPath.reset()
        clipPath.addRoundRect(pillRect, 40f, 40f, Path.Direction.CW)

        val textY = (h / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        val baseTextColor = if (isDark) Color.WHITE else Color.BLACK
        val filledTextColor = if (ColorUtils.calculateLuminance(accentColor) > 0.65) Color.BLACK else Color.WHITE

        // Texto base (visible fuera de la onda)
        textPaint.color = baseTextColor
        textPaint.setShadowLayer(4f, 0f, 0f, if (isDark) Color.BLACK else Color.WHITE)
        canvas.drawText("LIKE", w / 2f, textY, textPaint)

        if (drawRadius > 0f) {
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawCircle(cx, cy, drawRadius, fillPaint)

            // Halo suave en el borde de la onda mientras se expande/contrae
            if (drawRadius < maxR - 1f) {
                val progress = (drawRadius / maxR).coerceIn(0f, 1f)
                val ringAlpha = ((1f - progress) * 140f).toInt().coerceIn(0, 140)
                waveRingPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, ringAlpha)
                canvas.drawCircle(cx, cy, drawRadius, waveRingPaint)
            }

            // Texto contrastado recortado exactamente dentro del círculo de la onda
            waveCirclePath.reset()
            waveCirclePath.addCircle(cx, cy, drawRadius, Path.Direction.CW)
            canvas.clipPath(waveCirclePath)
            textPaint.color = filledTextColor
            textPaint.setShadowLayer(4f, 0f, 0f, if (filledTextColor == Color.WHITE) Color.BLACK else Color.WHITE)
            canvas.drawText("LIKE", w / 2f, textY, textPaint)
            canvas.restore()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        activeAnimator?.cancel()
    }
}

fun getGlassDrawable(isDark: Boolean): GradientDrawable {
    val glassColor = if (isDark) Color.parseColor("#4D000000") else Color.parseColor("#66FFFFFF")
    val strokeColor = if (isDark) Color.parseColor("#33FFFFFF") else Color.parseColor("#33000000")
    return GradientDrawable().apply {
        setColor(glassColor)
        cornerRadius = 30f
        setStroke(2, strokeColor)
    }
}

enum class DynamicThemeMode(val prefKey: String, val displayName: String) {
    OFF("OFF", "Fijo"),
    DARK("DYNAMIC_DARK", "Tema dinámico");

    val isDynamic: Boolean get() = this != OFF
    val forcedDark: Boolean get() = true

    companion object {
        fun fromPref(value: String?): DynamicThemeMode = when (value) {
            DARK.prefKey, DARK.displayName, "DYNAMIC_LIGHT", "Tema dinámico (Claro)", "Tema dinámico (Oscuro)" -> DARK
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
    hsl[1] = hsl[1].coerceIn(minSaturation, maxSaturation)
    hsl[2] = hsl[2].coerceIn(minLightness, maxLightness)
    return ColorUtils.HSLToColor(hsl)
}

/**
 * Construye una paleta completa manteniendo los matices extraídos de carátula o video,
 * pero fijando tonos claros u oscuros para evitar saltos bruscos entre blanco y negro.
 */
fun buildDynamicThemeColors(
    primaryColor: Int,
    secondaryColor: Int,
    forceDark: Boolean
): ThemeColors {
    val tunedPrimary = if (forceDark) {
        calibrateHueColor(primaryColor, minSaturation = 0.38f, maxSaturation = 0.92f, minLightness = 0.44f, maxLightness = 0.68f)
    } else {
        calibrateHueColor(primaryColor, minSaturation = 0.38f, maxSaturation = 0.90f, minLightness = 0.34f, maxLightness = 0.54f)
    }
    val tunedSecondary = if (forceDark) {
        calibrateHueColor(secondaryColor, minSaturation = 0.28f, maxSaturation = 0.85f, minLightness = 0.24f, maxLightness = 0.46f)
    } else {
        calibrateHueColor(secondaryColor, minSaturation = 0.28f, maxSaturation = 0.82f, minLightness = 0.56f, maxLightness = 0.78f)
    }

    val bgBase = if (forceDark) {
        ColorUtils.blendARGB(tunedSecondary, Color.parseColor("#101014"), 0.78f)
    } else {
        ColorUtils.blendARGB(tunedSecondary, Color.parseColor("#FAFAFC"), 0.82f)
    }

    val cardBg = if (forceDark) {
        ColorUtils.blendARGB(tunedSecondary, Color.parseColor("#1A1A20"), 0.68f)
    } else {
        ColorUtils.blendARGB(Color.WHITE, tunedPrimary, 0.08f)
    }

    val navBg = ColorUtils.setAlphaComponent(bgBase, if (forceDark) 212 else 224)

    val accentLight = if (forceDark) {
        ColorUtils.blendARGB(tunedPrimary, Color.parseColor("#222228"), 0.58f)
    } else {
        ColorUtils.blendARGB(tunedPrimary, Color.WHITE, 0.64f)
    }

    val accentDark = if (forceDark) {
        ColorUtils.blendARGB(tunedPrimary, Color.BLACK, 0.35f)
    } else {
        ColorUtils.blendARGB(tunedPrimary, Color.BLACK, 0.28f)
    }

    val w1c1 = ColorUtils.blendARGB(tunedPrimary, tunedSecondary, 0.30f)
    val w1c2 = ColorUtils.blendARGB(tunedPrimary, bgBase, 0.38f)
    val w2c1 = tunedSecondary
    val w2c2 = ColorUtils.blendARGB(tunedSecondary, bgBase, 0.48f)
    val w3c = ColorUtils.blendARGB(tunedSecondary, bgBase, 0.74f)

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
