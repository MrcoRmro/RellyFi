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
    val miniHeightPx: Int = dp(66)

    // Progreso de expansión: 0f = mini, 1f = pantalla completa
    private var slideOffset: Float = 0f
    private var animator: ValueAnimator? = null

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
    val miniPlayPauseBtn: ImageButton
    val miniNextBtn: ImageButton
    val miniProgressBar: ProgressBar

    // Vistas del modo Expandido (EXPANDED)
    val expandedRoot: LinearLayout
    val expandedScrollView: ScrollView
    val expandedContentContainer: LinearLayout
    val collapseBtn: TextView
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
                val radius = dp(18) * (1f - slideOffset)
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        background = GradientDrawable().apply {
            setColor(Color.argb(242, 16, 16, 22))
            setStroke(dp(1), Color.argb(55, 255, 255, 255))
        }

        // --- CONSTRUCCIÓN DEL MINI REPRODUCTOR ---
        miniBarContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, miniHeightPx, Gravity.TOP)
        }

        miniProgressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2))
        }
        miniBarContainer.addView(miniProgressBar)

        val miniRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        miniCoverView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, dp(46), dp(46), dp(10).toFloat())
                }
            }
        }

        val miniTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        miniTitleView = TextView(context).apply {
            text = "Sin reproducción"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniArtistView = TextView(context).apply {
            text = "Toca para abrir el reproductor"
            textSize = 11.5f
            setTextColor(Color.argb(180, 255, 255, 255))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniTextCol.addView(miniTitleView)
        miniTextCol.addView(miniArtistView)

        miniPlayPauseBtn = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_media_play)
            setColorFilter(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        }
        miniNextBtn = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_media_next)
            setColorFilter(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
        }

        miniRow.addView(miniCoverView)
        miniRow.addView(miniTextCol)
        miniRow.addView(miniPlayPauseBtn)
        miniRow.addView(miniNextBtn)
        miniBarContainer.addView(miniRow)

        miniRow.setOnClickListener {
            if (state == SheetState.COLLAPSED) expand()
        }

        // --- CONSTRUCCIÓN DEL REPRODUCTOR COMPLETO ---
        expandedRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            alpha = 0f
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        // Barra superior del reproductor expandido
        val topHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(8))
        }
        collapseBtn = TextView(context).apply {
            text = "←  Reproductor"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(6), dp(6), dp(12), dp(6))
            visibility = View.GONE
            setOnClickListener { hideQueue() }
        }

        topHeader.addView(collapseBtn)
        topHeader.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        topHeader.minimumHeight = dp(38)
        expandedRoot.addView(topHeader)

        expandedScrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        expandedContentContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(4), dp(16), dp(36))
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
            ).apply { topMargin = dp(10) }
        }
        controlsHolder = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        lyricsHolder = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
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
        collapseBtn.visibility = View.VISIBLE
        expandedScrollView.visibility = View.GONE
        queueHolder.visibility = View.VISIBLE
        onQueueVisibilityChanged?.invoke(true)
    }

    fun hideQueue() {
        if (!isQueueVisible) return
        isQueueVisible = false
        collapseBtn.visibility = View.GONE
        queueHolder.visibility = View.GONE
        expandedScrollView.visibility = View.VISIBLE
        onQueueVisibilityChanged?.invoke(false)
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
        miniPlayPauseBtn.setImageResource(
            if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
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
            duration = 260L
            interpolator = DecelerateInterpolator()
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
        val collapsedHorizontalMargin = dp(10)

        val currentH = (miniHeightPx + (parentH - miniHeightPx) * slideOffset).toInt()
        val currentSideMargin = (collapsedHorizontalMargin * (1f - slideOffset)).toInt()
        val currentW = (parentW - currentSideMargin * 2).coerceAtLeast(0)

        setMeasuredDimension(currentW, currentH)
        measureChildren(
            MeasureSpec.makeMeasureSpec(currentW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(currentH, MeasureSpec.EXACTLY)
        )

        // Posicionamiento vertical dinámico anclado sin pisar bottomNavGlass
        val currentBottomOffset = (collapsedBottomMargin * (1f - slideOffset)).toInt()
        x = currentSideMargin.toFloat()
        y = (parentH - currentH - currentBottomOffset).toFloat()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (isPointInsideSeekBar(ev)) return false

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                startOffset = slideOffset
                isDragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (kotlin.math.abs(dy) > touchSlop && kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                    val pullingUpFromMini = state == SheetState.COLLAPSED && dy < 0
                    val pullingDownFromExpanded =
                        state == SheetState.EXPANDED && !isQueueVisible && dy > 0 && expandedScrollView.scrollY == 0
                    if (pullingUpFromMini || pullingDownFromExpanded) {
                        isDragging = true
                        return true
                    }
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val travelDistance = ((parent as? View)?.height ?: height) - miniHeightPx
        if (travelDistance <= 0) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dy = downY - event.rawY // positivo al subir
                val deltaOffset = dy / travelDistance.toFloat()
                applySlideOffset(startOffset + deltaOffset)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                val target = if (startOffset < 0.5f) {
                    if (slideOffset > 0.28f) 1f else 0f
                } else {
                    if (slideOffset < 0.72f) 0f else 1f
                }
                animateToOffset(target)
                return true
            }
        }
        return super.onTouchEvent(event)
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
