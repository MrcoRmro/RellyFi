package com.sdm.music

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*

class NowPlayingSheetLayout(
    context: Context,
    private val dp: (Int) -> Int
) : FrameLayout(context) {

    enum class SheetState { COLLAPSED, EXPANDED }
    enum class DockAnchor { BOTTOM_ABOVE_NAV, TOP }

    var state: SheetState = SheetState.COLLAPSED
        private set

    var dockAnchor: DockAnchor = DockAnchor.BOTTOM_ABOVE_NAV
        set(value) {
            field = value
            requestLayout()
        }

    var bottomNavHeightPx: Int = dp(68)
    var topInsetPx: Int = dp(12)
    val miniHeightPx: Int = dp(68)
    private val collapsedCornerPx: Float = dp(26).toFloat()
    private val expandedCornerPx: Float = dp(34).toFloat()
    private val expandedHorizontalMarginPx: Int = dp(14)
    private val expandedBottomMarginPx: Int = dp(14)

    // Progreso de expansión: 0f = mini, 1f = tarjeta flotante expandida
    private var slideOffset: Float = 0f
    private var animator: ValueAnimator? = null
    private var velocityTracker: VelocityTracker? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var startOffset = 0f
    private var isDragging = false

    var onSlideProgressChanged: ((Float) -> Unit)? = null
    var onStateChanged: ((SheetState) -> Unit)? = null

    // Vistas del modo Mini (COLLAPSED)
    val miniBarContainer: LinearLayout
    val miniCoverView: ImageView
    val miniTitleView: TextView
    val miniArtistView: TextView
    val miniPlayPauseBtn: ExpressivePlayPauseButton
    val miniNextBtn: ImageButton
    val miniProgressBar: ProgressBar
    val miniNextDrawable = FrostedGlassDrawable().apply { cornerRadius = dp(19).toFloat() }
    private val sheetSurfaceDrawable = FrostedGlassDrawable().apply {
        cornerRadius = collapsedCornerPx
    }

    // Vistas del modo Expandido (EXPANDED)
    val expandedRoot: LinearLayout
    val topHeader: FrameLayout
    val expandedScrollView: ScrollView
    val expandedContentContainer: LinearLayout
    val collapseBtn: TextView
    val collapseBtnDrawable = FrostedGlassDrawable().apply { cornerRadius = dp(18).toFloat() }
    val dragHandleView: View
    private val dragHandleDrawable = GradientDrawable().apply {
        cornerRadius = dp(3).toFloat()
        setColor(Color.argb(95, 255, 255, 255))
    }
    private lateinit var queueHolder: FrameLayout

    var isQueueVisible: Boolean = false
        private set
    var onQueueVisibilityChanged: ((Boolean) -> Unit)? = null
    val stageHolder: FrameLayout      // Aquí se insertan VinylDiskView y tvContainer + CrtOverlayView
    val seekBarHolder: FrameLayout    // Aquí se inserta WavySeekBar + tiempos
    val controlsHolder: FrameLayout   // Aquí se insertan botones de transporte + RadialLikeButton
    val lyricsHolder: FrameLayout     // Aquí se inserta karaokeContainer (.lrc) + offset

    private var protectedSeekView: View? = null

    init {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val radius = collapsedCornerPx + (expandedCornerPx - collapsedCornerPx) * slideOffset
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        sheetSurfaceDrawable.apply {
            setColor(Color.argb(72, 0, 0, 0))
            setStroke(0, Color.TRANSPARENT)
        }
        background = sheetSurfaceDrawable

        // --- CONSTRUCCIÓN DEL MINI REPRODUCTOR (CÁPSULA FLOTANTE M3 EXPRESSIVE) ---
        miniBarContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, miniHeightPx, Gravity.TOP)
        }

        val miniRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(10), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        miniCoverView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            clipToOutline = true
            outlineProvider = SharedOutlines.rounded(dp(14).toFloat())
        }

        val miniTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        miniTitleView = TextView(context).apply {
            text = "Sin reproducción"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = -0.01f
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniArtistView = TextView(context).apply {
            text = "Toca para abrir el reproductor"
            textSize = 11.5f
            setTextColor(Color.argb(185, 255, 255, 255))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniTextCol.addView(miniTitleView)
        miniTextCol.addView(miniArtistView)

        miniPlayPauseBtn = ExpressivePlayPauseButton(
            context = context,
            pausedRadiusPx = dp(20).toFloat(),
            playingRadiusPx = dp(12).toFloat(),
            morphDurationMs = 320L
        ).apply {
            setPadding(dp(9), dp(9), dp(9), dp(9))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(40)).apply {
                marginEnd = dp(6)
            }
        }
        miniNextBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_m3_next)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(Color.WHITE)
            background = miniNextDrawable
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            attachElasticPressFeedback(pressedScale = 0.90f)
        }

        miniRow.addView(miniCoverView)
        miniRow.addView(miniTextCol)
        miniRow.addView(miniPlayPauseBtn)
        miniRow.addView(miniNextBtn)

        miniProgressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            clipToOutline = true
            outlineProvider = SharedOutlines.rounded(dp(2).toFloat())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3)).apply {
                setMargins(dp(24), 0, dp(24), dp(5))
            }
        }

        miniBarContainer.addView(miniRow)
        miniBarContainer.addView(miniProgressBar)

        miniRow.setOnClickListener {
            if (state == SheetState.COLLAPSED) expand()
        }

        // --- CONSTRUCCIÓN DEL REPRODUCTOR COMPLETO (TARJETA FLOTANTE) ---
        expandedRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            alpha = 0f
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        // Barra superior del reproductor expandido (drag handle sutil + botón volver de cola)
        topHeader = FrameLayout(context).apply {
            setPadding(dp(16), dp(4), dp(16), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        dragHandleView = View(context).apply {
            background = dragHandleDrawable
            layoutParams = FrameLayout.LayoutParams(dp(40), dp(4), Gravity.CENTER).apply {
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
        }
        collapseBtn = TextView(context).apply {
            text = "←  Reproductor"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = collapseBtnDrawable
            setPadding(dp(12), dp(6), dp(14), dp(6))
            visibility = View.GONE
            attachElasticPressFeedback(0.92f)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL
            )
            setOnClickListener { hideQueue() }
        }

        topHeader.addView(dragHandleView)
        topHeader.addView(collapseBtn)
        expandedRoot.addView(topHeader)

        expandedScrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        expandedContentContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14), dp(2), dp(14), dp(24))
        }

        stageHolder = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        seekBarHolder = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        controlsHolder = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        lyricsHolder = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        expandedContentContainer.addView(stageHolder)
        expandedContentContainer.addView(seekBarHolder)
        expandedContentContainer.addView(controlsHolder)
        expandedContentContainer.addView(lyricsHolder)

        expandedScrollView.addView(expandedContentContainer)
        expandedRoot.addView(expandedScrollView)

        queueHolder = FrameLayout(context).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        expandedRoot.addView(queueHolder)

        addView(expandedRoot)
        addView(miniBarContainer)
    }

    /**
     * Transfiere tus vistas existentes (Vinilo, TV + CRT/VHS, WavySeekBar, Controles, .lrc)
     * desde el antiguo layout hacia la lengüeta deslizante.
     */
    fun mountPlayerModules(
        stageView: View,
        seekBarContainer: View,
        wavySeekBarRef: View,
        controlsContainer: View,
        lyricsContainer: View
    ) {
        protectedSeekView = wavySeekBarRef
        reparent(stageView, stageHolder)
        reparent(seekBarContainer, seekBarHolder)
        reparent(controlsContainer, controlsHolder)
        reparent(lyricsContainer, lyricsHolder)
    }

    fun mountQueueModule(queueView: View) {
        reparent(queueView, queueHolder)
    }

    fun showQueue() {
        if (isQueueVisible) return
        isQueueVisible = true
        dragHandleView.visibility = View.GONE
        collapseBtn.visibility = View.VISIBLE
        expandedScrollView.visibility = View.GONE
        queueHolder.visibility = View.VISIBLE
        onQueueVisibilityChanged?.invoke(true)
    }

    fun hideQueue() {
        if (!isQueueVisible) return
        isQueueVisible = false
        collapseBtn.visibility = View.GONE
        dragHandleView.visibility = View.VISIBLE
        queueHolder.visibility = View.GONE
        expandedScrollView.visibility = View.VISIBLE
        onQueueVisibilityChanged?.invoke(false)
    }

    fun setDragHandleColor(color: Int) {
        dragHandleDrawable.setColor(color)
        dragHandleView.invalidate()
    }

    fun updateSurfaceAppearance(
        fillColorTop: Int,
        fillColorBottom: Int = fillColorTop,
        strokeColor: Int = Color.TRANSPARENT,
        progress: Float
    ) {
        val p = progress.coerceIn(0f, 1f)
        sheetSurfaceDrawable.cornerRadius = collapsedCornerPx + (expandedCornerPx - collapsedCornerPx) * p
        sheetSurfaceDrawable.orientation = GradientDrawable.Orientation.TOP_BOTTOM
        sheetSurfaceDrawable.colors = intArrayOf(fillColorTop, fillColorBottom)
        if (Color.alpha(strokeColor) > 0) {
            sheetSurfaceDrawable.setStroke(dp(1), strokeColor)
        } else {
            sheetSurfaceDrawable.setStroke(0, Color.TRANSPARENT)
        }
        if (background !== sheetSurfaceDrawable) {
            background = sheetSurfaceDrawable
        } else {
            invalidate()
        }
    }

    fun toggleQueue() {
        if (isQueueVisible) hideQueue() else showQueue()
    }

    private fun reparent(child: View, target: ViewGroup) {
        (child.parent as? ViewGroup)?.removeView(child)
        target.addView(child)
    }

    fun updateNowPlayingMeta(title: String, artist: String, cover: Bitmap?, isPlaying: Boolean) {
        miniTitleView.text = title
        miniArtistView.text = artist
        if (cover != null) miniCoverView.setImageBitmap(cover)
        miniPlayPauseBtn.setPlayingMorph(isPlaying)
    }

    fun updateMiniProgress(normalized0to1: Float) {
        miniProgressBar.progress = (normalized0to1.coerceIn(0f, 1f) * 1000).toInt()
    }

    fun expand() = animateToOffset(1f)
    fun collapse() {
        if (isQueueVisible) hideQueue()
        animateToOffset(0f)
    }

    private fun animateToOffset(target: Float) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(slideOffset, target).apply {
            duration = 280L
            interpolator = DecelerateInterpolator(1.35f)
            addUpdateListener { applySlideOffset(it.animatedValue as Float) }
            start()
        }
    }

    private fun applySlideOffset(offset: Float) {
        slideOffset = offset.coerceIn(0f, 1f)

        miniBarContainer.alpha = (1f - slideOffset * 2.2f).coerceIn(0f, 1f)
        miniBarContainer.visibility = if (slideOffset > 0.5f) View.GONE else View.VISIBLE

        expandedRoot.visibility = if (slideOffset <= 0.01f) View.GONE else View.VISIBLE
        expandedRoot.alpha = ((slideOffset - 0.15f) / 0.85f).coerceIn(0f, 1f)

        invalidateOutline()
        requestLayout()
        onSlideProgressChanged?.invoke(slideOffset)

        val newState = when {
            slideOffset >= 0.99f -> SheetState.EXPANDED
            slideOffset <= 0.01f -> SheetState.COLLAPSED
            else -> state
        }
        if (newState != state) {
            state = newState
            onStateChanged?.invoke(state)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val parentW = MeasureSpec.getSize(widthMeasureSpec)
        val parentH = MeasureSpec.getSize(heightMeasureSpec)

        val collapsedBottomMargin = if (dockAnchor == DockAnchor.BOTTOM_ABOVE_NAV) {
            bottomNavHeightPx + dp(8)
        } else {
            parentH - topInsetPx - miniHeightPx
        }
        val collapsedHorizontalMargin = dp(12)
        val expandedTopMargin = topInsetPx.coerceAtLeast(dp(6))
        val expandedTargetH = (parentH - expandedTopMargin - expandedBottomMarginPx).coerceAtLeast(miniHeightPx)

        val currentH = (miniHeightPx + (expandedTargetH - miniHeightPx) * slideOffset).toInt()
        val currentSideMargin = (collapsedHorizontalMargin + (expandedHorizontalMarginPx - collapsedHorizontalMargin) * slideOffset).toInt()
        val currentW = (parentW - currentSideMargin * 2).coerceAtLeast(0)

        setMeasuredDimension(currentW, currentH)
        measureChildren(
            MeasureSpec.makeMeasureSpec(currentW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(currentH, MeasureSpec.EXACTLY)
        )

        val currentBottomOffset = (collapsedBottomMargin + (expandedBottomMarginPx - collapsedBottomMargin) * slideOffset).toInt()
        x = currentSideMargin.toFloat()
        y = (parentH - currentH - currentBottomOffset).toFloat()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (isPointInsideSeekBar(ev)) return false

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                downX = ev.rawX
                downY = ev.rawY
                startOffset = slideOffset
                isDragging = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (kotlin.math.abs(dy) > touchSlop && kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                    val headerBottom = (topHeader.bottom + expandedRoot.paddingTop).coerceAtLeast(dp(40))
                    val touchingHeader = ev.y <= headerBottom
                    val pullingUpFromMini = state == SheetState.COLLAPSED && dy < 0
                    val pullingDownFromExpanded = state == SheetState.EXPANDED && dy > 0 &&
                        (touchingHeader || (!isQueueVisible && expandedScrollView.scrollY == 0))
                    if (pullingUpFromMini || pullingDownFromExpanded) {
                        isDragging = true
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val parentH = (parent as? View)?.height ?: height
        val expandedTopMargin = topInsetPx.coerceAtLeast(dp(6))
        val expandedTargetH = (parentH - expandedTopMargin - expandedBottomMarginPx).coerceAtLeast(miniHeightPx + 1)
        val travelDistance = (expandedTargetH - miniHeightPx).coerceAtLeast(1)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                downX = event.rawX
                downY = event.rawY
                startOffset = slideOffset
                isDragging = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val dy = downY - event.rawY // positivo al subir
                if (!isDragging && kotlin.math.abs(dy) > touchSlop) {
                    isDragging = true
                }
                if (isDragging) {
                    val deltaOffset = dy / travelDistance.toFloat()
                    applySlideOffset(startOffset + deltaOffset)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000)
                val vy = velocityTracker?.yVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null

                val wasDragging = isDragging
                isDragging = false
                if (!wasDragging) return true

                val target = when {
                    vy < -900f -> 1f
                    vy > 900f -> 0f
                    startOffset < 0.5f -> if (slideOffset > 0.28f) 1f else 0f
                    else -> if (slideOffset < 0.72f) 0f else 1f
                }
                animateToOffset(target)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun isPointInsideSeekBar(ev: MotionEvent): Boolean {
        val seek = protectedSeekView ?: return false
        if (!seek.isShown) return false
        val loc = IntArray(2)
        seek.getLocationInWindow(loc)
        val rawX = ev.rawX
        val rawY = ev.rawY
        return rawX >= loc[0] && rawX <= loc[0] + seek.width &&
               rawY >= loc[1] && rawY <= loc[1] + seek.height
    }
}
