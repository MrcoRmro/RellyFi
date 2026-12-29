package com.sdm.music

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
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
    val alpha = RellyAppearanceConfig.miniSurfaceAlpha(t.isDark)
    return if (t.isDark) Color.argb(alpha, 0, 0, 0) else Color.argb(alpha, 255, 255, 255)
}

fun expressiveMiniSurfaceStroke(t: ThemeColors): Int = Color.TRANSPARENT

fun m3SurfaceContainer(
    t: ThemeColors,
    alpha: Int = RellyAppearanceConfig.containerAlpha(t.isDark)
): Int {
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
    val alpha = RellyAppearanceConfig.containerAlpha(t.isDark)
    return if (t.isDark) Color.argb(alpha, 0, 0, 0) else Color.argb(alpha, 255, 255, 255)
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

enum class BackgroundAnimationMode(val prefKey: String, val displayName: String) {
    WAVES("WAVES", "Ondas animadas"),
    CAVA("CAVA", "Ondas reactivas al sonido"),
    STATIC("STATIC", "Estático / Sin animación");

    companion object {
        fun fromPref(value: String?, legacyWavesEnabled: Boolean = true): BackgroundAnimationMode = when (value) {
            CAVA.prefKey -> CAVA
            STATIC.prefKey -> STATIC
            WAVES.prefKey -> WAVES
            else -> if (legacyWavesEnabled) WAVES else STATIC
        }
    }
}

object RellyAppearanceConfig {
    const val PREF_CONTAINER_OPACITY_PCT = "APPEARANCE_CONTAINER_OPACITY_PCT"
    const val PREF_BACKGROUND_ANIM_MODE = "APPEARANCE_BG_ANIM_MODE"
    const val PREF_ANIMATED_WAVES = "APPEARANCE_ANIMATED_WAVES"
    const val PREF_VINYL_SPIN_ENABLED = "APPEARANCE_VINYL_SPIN_ENABLED"
    const val PREF_CUSTOM_BG_COLOR = "CUSTOM_THEME_BG_COLOR"
    const val PREF_CUSTOM_ACCENT_COLOR = "CUSTOM_THEME_ACCENT_COLOR"
    const val CUSTOM_THEME_PREF_KEY = "CUSTOM"
    const val CUSTOM_THEME_DISPLAY_NAME = "Tema personalizado"

    const val MIN_CONTAINER_OPACITY_PCT = 8
    const val MAX_CONTAINER_OPACITY_PCT = 45
    const val DEFAULT_CONTAINER_OPACITY_PCT = 25

    val DEFAULT_CUSTOM_BG_COLOR: Int = Color.parseColor("#12131A")
    val DEFAULT_CUSTOM_ACCENT_COLOR: Int = Color.parseColor("#E53935")

    @Volatile var containerOpacityPercent: Int = DEFAULT_CONTAINER_OPACITY_PCT
    @Volatile var backgroundAnimationMode: BackgroundAnimationMode = BackgroundAnimationMode.WAVES
    @Volatile var vinylSpinEnabled: Boolean = true

    val animatedWavesEnabled: Boolean
        get() = backgroundAnimationMode == BackgroundAnimationMode.WAVES

    fun loadFromPrefs(prefs: android.content.SharedPreferences) {
        containerOpacityPercent = prefs.getInt(PREF_CONTAINER_OPACITY_PCT, DEFAULT_CONTAINER_OPACITY_PCT)
            .coerceIn(MIN_CONTAINER_OPACITY_PCT, MAX_CONTAINER_OPACITY_PCT)
        val legacyWaves = prefs.getBoolean(PREF_ANIMATED_WAVES, true)
        backgroundAnimationMode = BackgroundAnimationMode.fromPref(
            prefs.getString(PREF_BACKGROUND_ANIM_MODE, null),
            legacyWavesEnabled = legacyWaves
        )
        vinylSpinEnabled = prefs.getBoolean(PREF_VINYL_SPIN_ENABLED, true)
    }

    fun containerAlpha(isDark: Boolean): Int {
        val pct = containerOpacityPercent.coerceIn(MIN_CONTAINER_OPACITY_PCT, MAX_CONTAINER_OPACITY_PCT)
        return if (isDark) {
            ((pct / 100f) * 255f).toInt().coerceIn(20, 120)
        } else {
            (((pct + 6) / 100f) * 255f).toInt().coerceIn(26, 136)
        }
    }

    fun miniSurfaceAlpha(isDark: Boolean): Int {
        val pct = (containerOpacityPercent + 4).coerceIn(MIN_CONTAINER_OPACITY_PCT + 4, MAX_CONTAINER_OPACITY_PCT + 5)
        return if (isDark) {
            ((pct / 100f) * 255f).toInt().coerceIn(28, 132)
        } else {
            (((pct + 6) / 100f) * 255f).toInt().coerceIn(34, 148)
        }
    }
}

class WaveMeshGradientView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var time = 0.75f
    var theme: ThemeColors = THEMES["Blanco con rojo"]!!
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var bassEnergy: Float = 0f
    var midEnergy: Float = 0f
    var animationsEnabled: Boolean = RellyAppearanceConfig.animatedWavesEnabled
        set(value) {
            if (field != value) {
                field = value
                syncAnimationLoop()
                invalidate()
            }
        }

    private var isAnimRunning = false
    private val handlerAnim = Handler(Looper.getMainLooper())
    private val runnable = object : Runnable {
        override fun run() {
            if (!animationsEnabled || !isAttachedToWindow || visibility != VISIBLE) {
                isAnimRunning = false
                return
            }
            time += 0.02f + (bassEnergy * 0.032f)
            bassEnergy = (bassEnergy * 0.88f).let { if (it < 0.005f) 0f else it }
            midEnergy = (midEnergy * 0.90f).let { if (it < 0.005f) 0f else it }
            invalidate()
            handlerAnim.postDelayed(this, 30)
        }
    }

    private fun syncAnimationLoop() {
        val shouldRun = animationsEnabled && isAttachedToWindow && visibility == VISIBLE
        if (shouldRun && !isAnimRunning) {
            isAnimRunning = true
            handlerAnim.removeCallbacks(runnable)
            handlerAnim.post(runnable)
        } else if (!shouldRun) {
            isAnimRunning = false
            handlerAnim.removeCallbacks(runnable)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimationLoop()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncAnimationLoop()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return
        canvas.drawColor(theme.bgBase)

        val effBass = if (animationsEnabled) bassEnergy else 0f
        val effMid = if (animationsEnabled) midEnergy else 0f

        val r1 = w * (0.65f + effBass * 0.18f)
        val cx1 = w * 0.3f + sin(time) * (120f + effBass * 45f)
        val cy1 = h * 0.5f + sin(time * 0.8f) * 180f
        paint.shader = RadialGradient(cx1, cy1, r1, intArrayOf(theme.w1c1, theme.w1c2, Color.TRANSPARENT), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx1, cy1, r1, paint)

        val r2 = w * (0.60f + effMid * 0.16f)
        val cx2 = w * 0.8f + sin(time * 1.2f) * 100f
        val cy2 = h * 0.25f + sin(time * 0.5f) * (150f + effMid * 35f)
        paint.shader = RadialGradient(cx2, cy2, r2, intArrayOf(theme.w2c1, theme.w2c2, Color.TRANSPARENT), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx2, cy2, r2, paint)

        val r3 = w * (0.55f + effBass * 0.12f)
        val cx3 = w * 0.7f + sin(time * 0.7f) * 140f
        val cy3 = h * 0.8f + sin(time * 1.1f) * 120f
        paint.shader = RadialGradient(cx3, cy3, r3, intArrayOf(theme.w3c, Color.TRANSPARENT), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx3, cy3, r3, paint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        isAnimRunning = false
        handlerAnim.removeCallbacks(runnable)
    }
}

/**
 * Fondo reactivo al sonido con 3 capas superpuestas de olas fluidas y continuas:
 * fusiona las 24 bandas de `AudioSpectrumBus` mediante suavizado espacial en dos pasadas
 * `[0.2, 0.6, 0.2]` e interpolación Catmull-Rom (`cubicTo`) de borde a borde,
 * usando los gradientes armónicos del tema activo sin asignaciones en `onDraw`
 * y pausando el loop de refresco cuando las olas reposan tras detener la música.
 */
class AudioCavaBackgroundView(context: Context) : View(context), AudioSpectrumBus.StateListener {
    private val bandCount = AudioSpectrumBus.BAND_COUNT
    private val rawBands = FloatArray(bandCount)
    private val smoothBandsA = FloatArray(bandCount)
    private val smoothBandsB = FloatArray(bandCount)

    private val pointX = FloatArray(POINT_COUNT)
    private val backRest = FloatArray(POINT_COUNT)
    private val midRest = FloatArray(POINT_COUNT)
    private val frontRest = FloatArray(POINT_COUNT)

    private val backTargets = FloatArray(POINT_COUNT)
    private val midTargets = FloatArray(POINT_COUNT)
    private val frontTargets = FloatArray(POINT_COUNT)

    private val backLevels = FloatArray(POINT_COUNT)
    private val midLevels = FloatArray(POINT_COUNT)
    private val frontLevels = FloatArray(POINT_COUNT)

    private val backVel = FloatArray(POINT_COUNT)
    private val midVel = FloatArray(POINT_COUNT)
    private val frontVel = FloatArray(POINT_COUNT)

    private val backY = FloatArray(POINT_COUNT)
    private val midY = FloatArray(POINT_COUNT)
    private val frontY = FloatArray(POINT_COUNT)

    private val ambientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val frontPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val backPath = Path()
    private val midPath = Path()
    private val frontPath = Path()

    private var phaseBack1 = 0.4f
    private var phaseBack2 = 1.9f
    private var phaseMid1 = 1.1f
    private var phaseMid2 = 3.6f
    private var phaseFront1 = 2.4f
    private var motionBlend = 0f

    init {
        for (p in 0 until POINT_COUNT) {
            val u = p.toFloat() / (POINT_COUNT - 1).toFloat()
            val br = REST_BACK + 0.016f * sin(u * PI_F * 1.6f + 0.4f)
            val mr = REST_MID + 0.012f * sin(u * PI_F * 2.2f + 1.8f)
            val fr = REST_FRONT + 0.008f * sin(u * PI_F * 2.8f + 3.2f)
            backRest[p] = br
            midRest[p] = mr
            frontRest[p] = fr
            backLevels[p] = br
            midLevels[p] = mr
            frontLevels[p] = fr
        }
    }

    var theme: ThemeColors = THEMES["Blanco con rojo"]!!
        set(value) {
            if (field != value) {
                field = value
                rebuildShaders()
                invalidate()
            }
        }

    private var isAnimRunning = false
    private val handlerAnim = Handler(Looper.getMainLooper())
    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || visibility != VISIBLE) {
                isAnimRunning = false
                return
            }

            val playing = AudioSpectrumBus.isPlaybackActive
            val bassEnergy: Float
            val midEnergy: Float
            if (playing) {
                AudioSpectrumBus.readBandsInto(rawBands)
                bassEnergy = AudioSpectrumBus.latestBassEnergy
                midEnergy = AudioSpectrumBus.latestMidEnergy
                smoothBandsTwoPass()
                motionBlend = (motionBlend + (1f - motionBlend) * 0.16f).coerceIn(0f, 1f)
                phaseBack1 = (phaseBack1 + 0.015f + bassEnergy * 0.020f) % TWO_PI_F
                phaseBack2 = (phaseBack2 + 0.009f + bassEnergy * 0.012f) % TWO_PI_F
                phaseMid1 = (phaseMid1 + 0.023f + (bassEnergy + midEnergy) * 0.012f) % TWO_PI_F
                phaseMid2 = (phaseMid2 + 0.014f + midEnergy * 0.015f) % TWO_PI_F
                phaseFront1 = (phaseFront1 + 0.030f + midEnergy * 0.022f) % TWO_PI_F
            } else {
                rawBands.fill(0f)
                smoothBandsA.fill(0f)
                smoothBandsB.fill(0f)
                bassEnergy = 0f
                midEnergy = 0f
                motionBlend = (motionBlend * 0.90f).let { if (it < 0.002f) 0f else it }
            }

            computeLayerTargets(playing, bassEnergy, midEnergy)

            var anyMoving = playing || motionBlend > 0f
            if (stepLayer(backLevels, backTargets, backVel, attackLerp = 0.18f, fallAccel = 0.0018f, maxFall = 0.022f, fallLerp = 0.06f)) {
                anyMoving = true
            }
            if (stepLayer(midLevels, midTargets, midVel, attackLerp = 0.30f, fallAccel = 0.0026f, maxFall = 0.032f, fallLerp = 0.09f)) {
                anyMoving = true
            }
            if (stepLayer(frontLevels, frontTargets, frontVel, attackLerp = 0.38f, fallAccel = 0.0032f, maxFall = 0.040f, fallLerp = 0.11f)) {
                anyMoving = true
            }

            invalidate()

            if (anyMoving) {
                handlerAnim.postDelayed(this, 16L)
            } else {
                isAnimRunning = false
            }
        }
    }

    private fun smoothBandsTwoPass() {
        for (i in 0 until bandCount) {
            val left = rawBands[if (i > 0) i - 1 else 0]
            val right = rawBands[if (i < bandCount - 1) i + 1 else bandCount - 1]
            smoothBandsA[i] = left * 0.20f + rawBands[i] * 0.60f + right * 0.20f
        }
        for (i in 0 until bandCount) {
            val left = smoothBandsA[if (i > 0) i - 1 else 0]
            val right = smoothBandsA[if (i < bandCount - 1) i + 1 else bandCount - 1]
            smoothBandsB[i] = left * 0.20f + smoothBandsA[i] * 0.60f + right * 0.20f
        }
    }

    private fun sampleSmoothedBand(normalizedPos: Float): Float {
        val pos = normalizedPos.coerceIn(0f, 1f) * (bandCount - 1).toFloat()
        val idx = pos.toInt().coerceIn(0, bandCount - 2)
        val frac = pos - idx.toFloat()
        return smoothBandsB[idx] + (smoothBandsB[idx + 1] - smoothBandsB[idx]) * frac
    }

    private fun computeLayerTargets(playing: Boolean, bassEnergy: Float, midEnergy: Float) {
        for (p in 0 until POINT_COUNT) {
            val u = p.toFloat() / (POINT_COUNT - 1).toFloat()
            val br = backRest[p]
            val mr = midRest[p]
            val fr = frontRest[p]
            if (!playing) {
                backTargets[p] = br
                midTargets[p] = mr
                frontTargets[p] = fr
                continue
            }

            // Capa trasera: graves + cuerpo amplio + vaivén lento de gran escala
            val backSpec = sampleSmoothedBand(u * 0.58f)
            val backSwell = 0.5f + 0.5f * sin(u * TWO_PI_F * 1.0f + phaseBack1)
            val backDrift = 0.5f + 0.5f * sin(u * TWO_PI_F * 1.0f - phaseBack2 + 1.2f)
            val backAudio = (bassEnergy * 0.22f + backSpec * 0.20f)
            val backMotion = (0.042f * backSwell + 0.024f * backDrift) * motionBlend
            backTargets[p] = (br + backAudio + backMotion).coerceIn(br, 0.62f)

            // Capa media: sigue las 24 bandas suavizadas con leve flujo lateral de fase
            val midSpec = sampleSmoothedBand(u)
            val midRipple = 0.5f + 0.5f * sin(u * TWO_PI_F * 2.0f + phaseMid1)
            val midCounter = 0.5f + 0.5f * sin(u * TWO_PI_F * 1.0f - phaseMid2 + 0.7f)
            val midAudio = midSpec * 0.34f + bassEnergy * 0.05f
            val midMotion = (0.036f * midRipple + 0.018f * midCounter) * motionBlend
            midTargets[p] = (mr + midAudio + midMotion).coerceIn(mr, 0.52f)

            // Capa frontal: más ágil en medios/agudos con contrapunto de fase
            val upperU = (0.18f + u * 0.82f).coerceAtMost(1f)
            val frontSpec = sampleSmoothedBand(upperU) * 0.72f + sampleSmoothedBand(1f - u * 0.65f) * 0.28f
            val frontRipple = 0.5f + 0.5f * sin(u * TWO_PI_F * 2.0f - phaseFront1)
            val frontAudio = frontSpec * 0.26f + midEnergy * 0.11f
            val frontMotion = (0.028f * frontRipple) * motionBlend
            frontTargets[p] = (fr + frontAudio + frontMotion).coerceIn(fr, 0.40f)
        }
    }

    private fun stepLayer(
        current: FloatArray,
        targets: FloatArray,
        velocities: FloatArray,
        attackLerp: Float,
        fallAccel: Float,
        maxFall: Float,
        fallLerp: Float
    ): Boolean {
        var moved = false
        for (i in 0 until POINT_COUNT) {
            val target = targets[i]
            val cur = current[i]
            if (target > cur + 0.0008f) {
                current[i] = cur + (target - cur) * attackLerp
                velocities[i] = 0f
                moved = true
            } else if (cur > target + 0.0010f) {
                val v = (velocities[i] + fallAccel).coerceAtMost(maxFall)
                velocities[i] = v
                val stepped = cur - (v * 0.60f + (cur - target) * fallLerp)
                current[i] = stepped.coerceAtLeast(target)
                moved = true
            } else {
                current[i] = target
                velocities[i] = 0f
            }
        }
        return moved
    }

    private fun rebuildShaders() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val isDark = theme.isDark

        val glowBase = ColorUtils.setAlphaComponent(
            if (isDark) theme.w1c2 else theme.w1c1,
            if (isDark) 64 else 52
        )
        ambientPaint.shader = LinearGradient(
            0f, h, 0f, h * 0.44f,
            intArrayOf(glowBase, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        val backTop = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(theme.w1c1, theme.accentDark, if (isDark) 0.28f else 0.14f),
            if (isDark) 152 else 138
        )
        val backMid = ColorUtils.setAlphaComponent(theme.w1c2, if (isDark) 108 else 96)
        val backBot = ColorUtils.setAlphaComponent(theme.bgBase, if (isDark) 185 else 172)
        backPaint.shader = LinearGradient(
            0f, h * 0.34f, 0f, h,
            intArrayOf(backTop, backMid, backBot),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        val midTop = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(theme.w2c1, theme.accent, if (isDark) 0.40f else 0.26f),
            if (isDark) 174 else 150
        )
        val midMid = ColorUtils.setAlphaComponent(theme.w2c2, if (isDark) 126 else 108)
        val midBot = ColorUtils.setAlphaComponent(theme.bgBase, if (isDark) 204 else 190)
        midPaint.shader = LinearGradient(
            0f, h * 0.46f, 0f, h,
            intArrayOf(midTop, midMid, midBot),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP
        )

        val frontPeakSource = if (isDark) {
            ColorUtils.blendARGB(theme.accentLight, theme.accent, 0.44f)
        } else {
            ColorUtils.blendARGB(theme.w3c, theme.accent, 0.28f)
        }
        val frontTop = ColorUtils.setAlphaComponent(frontPeakSource, if (isDark) 196 else 166)
        val frontMid = ColorUtils.setAlphaComponent(
            if (isDark) ColorUtils.blendARGB(theme.w3c, theme.accentDark, 0.35f) else theme.w3c,
            if (isDark) 144 else 124
        )
        val frontBot = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(theme.w3c, theme.bgBase, 0.72f),
            if (isDark) 218 else 204
        )
        frontPaint.shader = LinearGradient(
            0f, h * 0.58f, 0f, h,
            intArrayOf(frontTop, frontMid, frontBot),
            floatArrayOf(0f, 0.54f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun buildSmoothWavePath(path: Path, yPoints: FloatArray, w: Float, h: Float) {
        path.rewind()
        val step = w / (POINT_COUNT - 1).toFloat()
        val thirdStep = step / 3f

        path.moveTo(0f, yPoints[0])
        for (i in 0 until POINT_COUNT - 1) {
            val x1 = pointX[i]
            val y1 = yPoints[i]
            val x2 = pointX[i + 1]
            val y2 = yPoints[i + 1]
            val y0 = if (i > 0) yPoints[i - 1] else y1
            val y3 = if (i + 2 < POINT_COUNT) yPoints[i + 2] else y2

            val c1x = x1 + thirdStep
            val c1y = (y1 + (y2 - y0) / 6f).coerceIn(0f, h)
            val c2x = x2 - thirdStep
            val c2y = (y2 - (y3 - y1) / 6f).coerceIn(0f, h)
            path.cubicTo(c1x, c1y, c2x, c2y, x2, y2)
        }
        path.lineTo(w, h + 4f)
        path.lineTo(0f, h + 4f)
        path.close()
    }

    private fun ensureLoopRunning() {
        if (!isAttachedToWindow || visibility != VISIBLE) return
        if (!isAnimRunning) {
            isAnimRunning = true
            handlerAnim.removeCallbacks(frameRunnable)
            handlerAnim.post(frameRunnable)
        }
    }

    override fun onSpectrumPlaybackStateChanged(isPlaying: Boolean) {
        if (isPlaying) {
            handlerAnim.post { ensureLoopRunning() }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val wf = w.toFloat()
        for (p in 0 until POINT_COUNT) {
            pointX[p] = wf * (p.toFloat() / (POINT_COUNT - 1).toFloat())
        }
        rebuildShaders()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        AudioSpectrumBus.addListener(this)
        rebuildShaders()
        if (AudioSpectrumBus.isPlaybackActive) {
            ensureLoopRunning()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            rebuildShaders()
            if (AudioSpectrumBus.isPlaybackActive) {
                ensureLoopRunning()
            }
        } else {
            isAnimRunning = false
            handlerAnim.removeCallbacks(frameRunnable)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        AudioSpectrumBus.removeListener(this)
        isAnimRunning = false
        handlerAnim.removeCallbacks(frameRunnable)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(theme.bgBase)
        canvas.drawRect(0f, h * 0.44f, w, h, ambientPaint)

        for (i in 0 until POINT_COUNT) {
            backY[i] = (h - h * backLevels[i].coerceIn(0.02f, 0.72f)).coerceIn(h * 0.24f, h)
            midY[i] = (h - h * midLevels[i].coerceIn(0.02f, 0.64f)).coerceIn(h * 0.34f, h)
            frontY[i] = (h - h * frontLevels[i].coerceIn(0.02f, 0.54f)).coerceIn(h * 0.44f, h)
        }

        buildSmoothWavePath(backPath, backY, w, h)
        canvas.drawPath(backPath, backPaint)

        buildSmoothWavePath(midPath, midY, w, h)
        canvas.drawPath(midPath, midPaint)

        buildSmoothWavePath(frontPath, frontY, w, h)
        canvas.drawPath(frontPath, frontPaint)
    }

    companion object {
        private const val POINT_COUNT = 14
        private const val REST_BACK = 0.115f
        private const val REST_MID = 0.078f
        private const val REST_FRONT = 0.044f
        private const val PI_F = 3.1415927f
        private const val TWO_PI_F = 6.2831855f
    }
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

    fun setProgressPercent(percent: Int, allowDecrease: Boolean = false) {
        val normalized = (percent.coerceIn(0, 100) / 100f)
        if (isIndeterminateMode) {
            isIndeterminateMode = false
            displayProgress = normalized
        }
        targetProgress = if (allowDecrease) normalized else maxOf(targetProgress, normalized)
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
    val alpha = RellyAppearanceConfig.containerAlpha(isDark)
    val glassColor = if (isDark) Color.argb(alpha, 0, 0, 0) else Color.argb(alpha, 255, 255, 255)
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
 * Genera una paleta armónica completa a partir de 2 colores base elegidos por el usuario:
 * - Color base 1 (`baseBgColor`): define `bgBase`, el tono base de las ondas y decide automáticamente
 *   por luminancia relativa WCAG (`< 0.179`) si el tema es oscuro o claro para forzar texto puro
 *   `#FFFFFF` o `#000000` de alto contraste.
 * - Color base 2 (`baseAccentColor`): define `accent`, las ondas secundarias, `accentLight`/`accentDark`
 *   y los acentos de vinilo, `WavySeekBar` y `WavyDownloadProgressView`.
 */
fun buildCustomThemeColors(baseBgColor: Int, baseAccentColor: Int): ThemeColors {
    val bgBase = ColorUtils.setAlphaComponent(baseBgColor, 255)
    val accent = ColorUtils.setAlphaComponent(baseAccentColor, 255)
    val bgLum = ColorUtils.calculateLuminance(bgBase)
    val isDark = bgLum < 0.179

    val accentLight = if (isDark) {
        ColorUtils.blendARGB(accent, Color.parseColor("#24242A"), 0.50f)
    } else {
        ColorUtils.blendARGB(accent, Color.WHITE, 0.58f)
    }
    val accentDark = ColorUtils.blendARGB(accent, Color.BLACK, 0.28f)

    val w1c1Raw = ColorUtils.blendARGB(bgBase, accent, if (isDark) 0.45f else 0.32f)
    val w1c2Raw = ColorUtils.blendARGB(bgBase, accent, if (isDark) 0.26f else 0.18f)
    val w2c1Raw = ColorUtils.blendARGB(accent, bgBase, if (isDark) 0.44f else 0.58f)
    val w2c2Raw = ColorUtils.blendARGB(bgBase, w2c1Raw, 0.55f)
    val w3cRaw = ColorUtils.blendARGB(bgBase, if (isDark) accentDark else accentLight, 0.36f)

    val (w1c1, w1c2, w2c1, w2c2, w3c) = if (isDark) {
        listOf(
            calibrateWaveLuminance(w1c1Raw, 0.022, 0.135),
            calibrateWaveLuminance(w1c2Raw, 0.014, 0.095),
            calibrateWaveLuminance(w2c1Raw, 0.026, 0.145),
            calibrateWaveLuminance(w2c2Raw, 0.012, 0.085),
            calibrateWaveLuminance(w3cRaw, 0.010, 0.075)
        )
    } else {
        val minSafe = maxOf(0.30, bgLum * 0.88).coerceAtMost(0.60)
        listOf(
            calibrateWaveLuminance(w1c1Raw, minSafe, 0.80),
            calibrateWaveLuminance(w1c2Raw, minSafe + 0.08, 0.88),
            calibrateWaveLuminance(w2c1Raw, minSafe, 0.78),
            calibrateWaveLuminance(w2c2Raw, minSafe + 0.06, 0.86),
            calibrateWaveLuminance(w3cRaw, minSafe + 0.10, 0.92)
        )
    }

    val strictInk = if (isDark) Color.WHITE else Color.BLACK
    val cardAlpha = RellyAppearanceConfig.containerAlpha(isDark)
    val navAlpha = RellyAppearanceConfig.miniSurfaceAlpha(isDark)

    return ThemeColors(
        bgBase = bgBase,
        w1c1 = w1c1,
        w1c2 = w1c2,
        w2c1 = w2c1,
        w2c2 = w2c2,
        w3c = w3c,
        textPrimary = strictInk,
        textSecondary = strictInk,
        accent = accent,
        accentDark = accentDark,
        accentLight = accentLight,
        cardBg = if (isDark) Color.argb(cardAlpha, 0, 0, 0) else Color.argb(cardAlpha, 255, 255, 255),
        navBg = if (isDark) Color.argb(navAlpha, 0, 0, 0) else Color.argb(navAlpha, 255, 255, 255),
        isDark = isDark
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
