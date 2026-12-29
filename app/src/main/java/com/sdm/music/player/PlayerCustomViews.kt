package com.sdm.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import java.util.Collections
import kotlin.math.hypot
import kotlin.math.sin

class SwipePagingScrollView(context: Context) : HorizontalScrollView(context) {
    var currentPage: Int = 0
    var onPageSelected: ((Int) -> Unit)? = null
    private var downX = 0f
    private var downY = 0f
    private var isDraggingHorizontally = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (e1 == null) return false
            val diffX = e2.x - e1.x
            val diffY = e2.y - e1.y
            if (kotlin.math.abs(diffX) > kotlin.math.abs(diffY) && kotlin.math.abs(diffX) > 80 && kotlin.math.abs(velocityX) > 250) {
                if (diffX < 0) {
                    goToPage(currentPage + 1)
                } else {
                    goToPage(currentPage - 1)
                }
                return true
            }
            return false
        }
    })

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                isDraggingHorizontally = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = kotlin.math.abs(ev.x - downX)
                val dy = kotlin.math.abs(ev.y - downY)
                if (dx > touchSlop && dx > dy * 1.3f) {
                    isDraggingHorizontally = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDraggingHorizontally = false
            }
        }
        return isDraggingHorizontally
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (gestureDetector.onTouchEvent(ev)) return true

        when (ev.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val diffX = ev.x - downX
                val pageWidth = if (width > 0) width else resources.displayMetrics.widthPixels
                val threshold = pageWidth / 4f
                if (diffX < -threshold) {
                    goToPage(currentPage + 1)
                } else if (diffX > threshold) {
                    goToPage(currentPage - 1)
                } else {
                    goToPage(currentPage)
                }
                isDraggingHorizontally = false
                return true
            }
        }
        return true
    }

    fun goToPage(page: Int) {
        val target = page.coerceIn(0, 4)
        currentPage = target
        val pageWidth = if (width > 0) width else resources.displayMetrics.widthPixels
        post {
            smoothScrollTo(target * pageWidth, 0)
        }
        onPageSelected?.invoke(target)
    }
}

class VinylDiskView(context: Context) : View(context) {
    var bitmap: Bitmap? = null; set(value) { field = value; invalidate() }
    var isSpinning = false
    var spinEnabled: Boolean = RellyAppearanceConfig.vinylSpinEnabled
        set(value) {
            if (field != value) {
                field = value
                if (!value) {
                    spinRotation = 0f
                }
                invalidate()
            }
        }
    var isDarkTheme = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var holeColor: Int = Color.WHITE
    var beatPulse: Float = 0f
    var midPulse: Float = 0f
    var pulseColor: Int = Color.parseColor("#D50000")
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var secondaryPulseColor: Int = Color.parseColor("#FF6D00")
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    fun syncWaveColors(primary: Int, secondary: Int, triggerPulse: Boolean = false) {
        val changed = pulseColor != primary || secondaryPulseColor != secondary
        pulseColor = primary
        secondaryPulseColor = secondary
        if (triggerPulse) {
            beatPulse = beatPulse.coerceAtLeast(0.45f)
            midPulse = midPulse.coerceAtLeast(0.35f)
        }
        if (changed || triggerPulse) {
            invalidate()
        }
    }

    private var spinRotation = 0f
    private var wavePhase1 = 0f
    private var wavePhase2 = 1.9f
    private var sweepAngle = 0f

    private val ringCount = 18
    private val steps = 128
    private val cosTable = FloatArray(steps + 1)
    private val sinTable = FloatArray(steps + 1)
    private val wavePath = Path()
    private val meshPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val coreGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val diskBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#101012") }
    private val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#26262B")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val placeholderArtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY }
    private val clipPath = Path()
    private val artMatrix = Matrix()
    private val sweepMatrix = Matrix()

    private val handlerAnim = Handler(Looper.getMainLooper())
    private val runnable = object : Runnable {
        override fun run() {
            var needsRedraw = false
            val twoPi = (kotlin.math.PI * 2.0).toFloat()
            if (isSpinning) {
                if (spinEnabled) {
                    spinRotation = (spinRotation + 0.55f) % 360f
                }
                sweepAngle = (sweepAngle + 0.9f) % 360f
                val boost = 1f + beatPulse * 1.45f + midPulse * 0.85f
                wavePhase1 = (wavePhase1 + 0.042f * boost) % twoPi
                wavePhase2 -= 0.031f * boost
                if (wavePhase2 < 0f) wavePhase2 += twoPi
                needsRedraw = true
            } else if (beatPulse > 0.005f || midPulse > 0.005f) {
                wavePhase1 = (wavePhase1 + 0.022f) % twoPi
                needsRedraw = true
            }

            if (beatPulse > 0.005f) {
                beatPulse *= 0.87f
                if (beatPulse < 0.005f) beatPulse = 0f
                needsRedraw = true
            }
            if (midPulse > 0.005f) {
                midPulse *= 0.88f
                if (midPulse < 0.005f) midPulse = 0f
                needsRedraw = true
            }
            if (needsRedraw) invalidate()
            handlerAnim.postDelayed(this, 16)
        }
    }

    init {
        val twoPi = kotlin.math.PI * 2.0
        for (i in 0..steps) {
            val theta = (i.toDouble() / steps) * twoPi
            cosTable[i] = kotlin.math.cos(theta).toFloat()
            sinTable[i] = kotlin.math.sin(theta).toFloat()
        }
        handlerAnim.post(runnable)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxRadius = width.coerceAtMost(height) / 2f
        if (maxRadius <= 0f) return

        val baseRadius = maxRadius * 0.69f
        val diskRadius = baseRadius * (1f + beatPulse * 0.022f)
        val idleFlow = if (isSpinning) 0.22f else 0.05f
        val energy = (beatPulse * 0.90f + midPulse * 0.50f + idleFlow).coerceIn(0.05f, 1.35f)

        val cPrimary = pulseColor
        val cSecondary = secondaryPulseColor
        val cHighlight = if (isDarkTheme) {
            ColorUtils.blendARGB(cPrimary, Color.WHITE, 0.48f)
        } else {
            ColorUtils.blendARGB(cPrimary, Color.BLACK, 0.14f)
        }
        val cBridge = ColorUtils.blendARGB(cSecondary, cHighlight, 0.45f)

        // Halo suave pegado al borde del vinilo
        coreGlowPaint.color = ColorUtils.setAlphaComponent(cHighlight, (85 + 115 * energy).toInt().coerceIn(0, 225))
        coreGlowPaint.strokeWidth = 7f + 8f * energy
        canvas.drawCircle(cx, cy, diskRadius + 2f, coreGlowPaint)

        // Shader radial giratorio con los colores del tema actual / tema dinámico
        val sweep = SweepGradient(
            cx, cy,
            intArrayOf(cPrimary, cHighlight, cSecondary, cBridge, cPrimary),
            floatArrayOf(0f, 0.28f, 0.56f, 0.82f, 1f)
        )
        sweepMatrix.reset()
        sweepMatrix.setRotate(sweepAngle, cx, cy)
        sweep.setLocalMatrix(sweepMatrix)
        meshPaint.shader = sweep

        val maxBandWidth = (maxRadius - diskRadius - 3f).coerceAtLeast(10f)
        val twoPi = (kotlin.math.PI * 2.0).toFloat()

        // 18 anillos concéntricos finos que se entrelazan y expanden como malla de frecuencia
        for (ringIdx in 0 until ringCount) {
            val t = ringIdx.toFloat() / (ringCount - 1).toFloat() // 0f interno -> 1f externo
            val falloff = (1f - t) * (1f - t)
            val alpha = ((26 + 215 * falloff * (0.45f + 0.55f * energy))).toInt().coerceIn(10, 245)

            meshPaint.alpha = alpha
            meshPaint.strokeWidth = (2.3f - 1.15f * t).coerceAtLeast(0.95f)

            val radialRest = diskRadius + maxBandWidth * (0.04f + 0.68f * t)
            val amp1 = maxBandWidth * (0.04f + 0.24f * energy) * (0.35f + 0.65f * kotlin.math.sin(t * kotlin.math.PI.toFloat()))
            val amp2 = maxBandWidth * (0.02f + 0.14f * (midPulse + idleFlow * 0.6f)) * (0.4f + 0.6f * t)
            val phaseShift = t * 1.45f

            wavePath.reset()
            for (i in 0..steps) {
                val theta = (i.toFloat() / steps) * twoPi
                val harmonicA = kotlin.math.sin(5f * theta + wavePhase1 + phaseShift)
                val harmonicB = kotlin.math.cos(8f * theta - wavePhase2 - phaseShift * 1.3f)
                val harmonicC = kotlin.math.sin(3f * theta + wavePhase1 * 0.7f - t * 0.9f)

                val displacement = amp1 * harmonicA + amp2 * harmonicB + (amp1 * 0.45f) * harmonicC
                val r = (radialRest + displacement).coerceIn(diskRadius + 1f, maxRadius - 2f)

                val x = cx + r * cosTable[i]
                val y = cy + r * sinTable[i]
                if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
            }
            wavePath.close()
            canvas.drawPath(wavePath, meshPaint)
        }

        // Disco de vinilo giratorio en el centro
        canvas.save()
        canvas.rotate(spinRotation, cx, cy)

        canvas.drawCircle(cx, cy, diskRadius, diskBasePaint)
        for (i in 1..6) {
            canvas.drawCircle(cx, cy, diskRadius - (i * (diskRadius / 8f)), groovePaint)
        }

        rimPaint.color = ColorUtils.setAlphaComponent(cHighlight, (130 + 125 * beatPulse).toInt().coerceIn(0, 255))
        rimPaint.strokeWidth = 2.6f + beatPulse * 3.5f
        canvas.drawCircle(cx, cy, diskRadius, rimPaint)

        val artRadius = diskRadius * 0.47f
        bitmap?.let { bmp ->
            clipPath.reset()
            clipPath.addCircle(cx, cy, artRadius, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            val scale = (artRadius * 2) / bmp.width.coerceAtMost(bmp.height).toFloat()
            artMatrix.reset()
            artMatrix.setScale(scale, scale)
            artMatrix.postTranslate(cx - (bmp.width * scale) / 2f, cy - (bmp.height * scale) / 2f)
            canvas.drawBitmap(bmp, artMatrix, null)
            canvas.restore()
        } ?: run {
            canvas.drawCircle(cx, cy, artRadius, placeholderArtPaint)
        }

        holePaint.color = holeColor
        canvas.drawCircle(cx, cy, diskRadius * 0.055f, holePaint)
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handlerAnim.removeCallbacks(runnable)
    }
}

class WavySeekBar(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.2f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.2f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val thumbHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val thumbBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }

    private val wavePath = Path()
    private val thumbRect = android.graphics.RectF()
    private val haloRect = android.graphics.RectF()

    private var waveColor: Int = Color.parseColor("#D50000")
    private var thumbColor: Int = Color.parseColor("#B71C1C")
    private var borderColor: Int = Color.WHITE

    fun setColors(track: Int, wave: Int, thumb: Int) {
        trackPaint.color = ColorUtils.setAlphaComponent(track, 175)
        waveColor = wave
        wavePaint.color = wave
        thumbColor = thumb
        thumbPaint.color = thumb
        borderColor = bestOnColor(thumb)
        thumbBorderPaint.color = ColorUtils.setAlphaComponent(borderColor, 220)
        invalidate()
    }

    var progress: Float = 0.0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var isWaving: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                ensureAnimRunning()
            }
        }

    var onProgressChanged: ((Float, Boolean) -> Unit)? = null

    private var phase = 0f
    private var currentAmplitude = 0f
    private val maxAmplitude = 4.4f * density
    private var isDragging = false
    private var dragExpand = 0f
    private var animRunning = false

    private val handlerAnim = Handler(Looper.getMainLooper())
    private val runnable = object : Runnable {
        override fun run() {
            if (!animRunning) return
            val targetAmp = if (isWaving) maxAmplitude else 0f
            currentAmplitude += (targetAmp - currentAmplitude) * 0.18f
            if (kotlin.math.abs(targetAmp - currentAmplitude) < 0.04f) currentAmplitude = targetAmp

            val targetExpand = if (isDragging) 1f else 0f
            dragExpand += (targetExpand - dragExpand) * 0.28f
            if (kotlin.math.abs(targetExpand - dragExpand) < 0.01f) dragExpand = targetExpand

            if (isWaving || currentAmplitude > 0.05f) {
                phase += 0.16f
            }

            if (isShown) invalidate()

            val keepGoing = isAttachedToWindow &&
                (isWaving || currentAmplitude > 0.05f || isDragging || dragExpand > 0.01f)
            if (keepGoing) {
                handlerAnim.postDelayed(this, 24L)
            } else {
                animRunning = false
            }
        }
    }

    private fun ensureAnimRunning() {
        if (!animRunning && isAttachedToWindow) {
            animRunning = true
            handlerAnim.removeCallbacks(runnable)
            handlerAnim.post(runnable)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isWaving || currentAmplitude > 0.05f || isDragging || dragExpand > 0.01f) {
            ensureAnimRunning()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat()
        if (w <= 0f) return false
        val padX = 11f * density
        val usableW = (w - padX * 2f).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                isDragging = true
                ensureAnimRunning()
                progress = ((event.x - padX) / usableW).coerceIn(0f, 1f)
                onProgressChanged?.invoke(progress, true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                progress = ((event.x - padX) / usableW).coerceIn(0f, 1f)
                onProgressChanged?.invoke(progress, true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                isDragging = false
                ensureAnimRunning()
                onProgressChanged?.invoke(progress, false)
                invalidate()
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

        val padX = 11f * density
        val usableW = (w - padX * 2f).coerceAtLeast(1f)
        val centerY = h / 2f
        val currentX = padX + usableW * progress.coerceIn(0f, 1f)

        val thumbW = (5.0f + 2.2f * dragExpand) * density
        val thumbH = (22.0f + 8.0f * dragExpand) * density
        val thumbHalfW = thumbW / 2f
        val thumbHalfH = thumbH / 2f
        val gap = thumbHalfW + 5.2f * density

        val trackStartX = (currentX + gap).coerceAtMost(w - padX)
        if (trackStartX < w - padX) {
            canvas.drawLine(trackStartX, centerY, w - padX, centerY, trackPaint)
        }

        val waveEndX = (currentX - gap).coerceAtLeast(padX)
        if (waveEndX > padX + 1f) {
            val freq = 0.048f / density.coerceAtLeast(1f)
            val taperDist = 12f * density
            val stepPx = (3.0f * density).coerceAtLeast(3f)

            wavePath.reset()
            wavePath.moveTo(padX, centerY + sin((padX * freq) + phase) * currentAmplitude)
            var x = padX + stepPx
            while (x < waveEndX) {
                val distToEnd = waveEndX - x
                val taper = if (distToEnd < taperDist) (distToEnd / taperDist).coerceIn(0f, 1f) else 1f
                wavePath.lineTo(x, centerY + sin((x * freq) + phase) * (currentAmplitude * taper))
                x += stepPx
            }
            wavePath.lineTo(waveEndX, centerY)
            canvas.drawPath(wavePath, wavePaint)
        }

        // Halo suave y cápsula vertical M3 Expressive
        val haloPad = (3.2f + 2.2f * dragExpand) * density
        haloRect.set(
            currentX - thumbHalfW - haloPad,
            centerY - thumbHalfH - haloPad,
            currentX + thumbHalfW + haloPad,
            centerY + thumbHalfH + haloPad
        )
        thumbHaloPaint.color = ColorUtils.setAlphaComponent(waveColor, (48 + 56 * dragExpand).toInt().coerceIn(0, 140))
        val haloRadius = (thumbHalfW + haloPad)
        canvas.drawRoundRect(haloRect, haloRadius, haloRadius, thumbHaloPaint)

        thumbRect.set(
            currentX - thumbHalfW,
            centerY - thumbHalfH,
            currentX + thumbHalfW,
            centerY + thumbHalfH
        )
        canvas.drawRoundRect(thumbRect, thumbHalfW, thumbHalfW, thumbPaint)
        canvas.drawRoundRect(thumbRect, thumbHalfW, thumbHalfW, thumbBorderPaint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animRunning = false
        handlerAnim.removeCallbacks(runnable)
    }
}

class CrtOverlayView(context: Context) : View(context) {
    enum class Mode(val label: String) {
        OFF("FILTRO: OFF"),
        CRT("FILTRO: CRT"),
        VHS("FILTRO: VHS")
    }

    var mode: Mode = Mode.OFF
        set(value) {
            field = value
            visibility = if (value == Mode.OFF) GONE else VISIBLE
            if (value != Mode.OFF) {
                handlerAnim.removeCallbacks(runnable)
                handlerAnim.post(runnable)
            } else {
                handlerAnim.removeCallbacks(runnable)
            }
            invalidate()
        }

    private var scanOffset = 0f
    private var trackingY = 0f
    private val scanPaint = Paint().apply { strokeWidth = 2f }
    private val barPaint = Paint().apply { style = Paint.Style.FILL }
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handlerAnim = Handler(Looper.getMainLooper())
    private val runnable = object : Runnable {
        override fun run() {
            if (mode == Mode.OFF) return
            scanOffset = (scanOffset + 1f) % 6f
            trackingY += if (mode == Mode.VHS) 4.5f else 1.5f
            if (height > 0 && trackingY > height + 60f) trackingY = -60f
            invalidate()
            handlerAnim.postDelayed(this, 45L)
        }
    }

    fun cycleMode(): Mode {
        mode = when (mode) {
            Mode.OFF -> Mode.CRT
            Mode.CRT -> Mode.VHS
            Mode.VHS -> Mode.OFF
        }
        return mode
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (mode == Mode.OFF) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        scanPaint.color = if (mode == Mode.CRT) Color.parseColor("#38000000") else Color.parseColor("#2A000000")
        var y = scanOffset
        while (y < h) {
            canvas.drawLine(0f, y, w, y, scanPaint)
            y += 6f
        }

        if (mode == Mode.VHS) {
            canvas.drawColor(Color.parseColor("#1018FFFF"))
            barPaint.color = Color.parseColor("#22FFFFFF")
            canvas.drawRect(0f, trackingY, w, trackingY + 26f, barPaint)
            barPaint.color = Color.parseColor("#18FF2A6D")
            canvas.drawRect(0f, trackingY + 26f, w, trackingY + 34f, barPaint)
        }

        val radius = hypot(w.toDouble(), h.toDouble()).toFloat() * 0.56f
        vignettePaint.shader = RadialGradient(
            w / 2f, h / 2f, radius,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.parseColor("#88000000")),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, vignettePaint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handlerAnim.removeCallbacks(runnable)
    }
}
