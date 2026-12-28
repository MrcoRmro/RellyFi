package com.sdm.music

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils

/**
 * Chip/segmento Material 3 Expressive con shape morphing en esquinas
 * (más recto cuando está inactivo -> cápsula completa rellena con accent/tonal al activarse)
 * y física táctil elástica.
 */
class ExpressiveMorphChip(
    context: Context,
    private val inactiveRadiusPx: Float,
    private val activeRadiusPx: Float
) : TextView(context) {

    var isSelectedChip: Boolean = false
        private set

    private var currentRadius = inactiveRadiusPx
    private var radiusAnimator: ValueAnimator? = null
    private val pillDrawable = FrostedGlassDrawable().apply {
        cornerRadius = inactiveRadiusPx
    }

    init {
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        background = pillDrawable
        markSkipMonoTree()
        attachElasticPressFeedback(pressedScale = 0.92f)
    }

    fun setSelectedState(selected: Boolean, t: ThemeColors, animate: Boolean = isLaidOut && isAttachedToWindow) {
        val changed = isSelectedChip != selected
        isSelectedChip = selected
        val targetRadius = if (selected) activeRadiusPx else inactiveRadiusPx

        val fill = m3ChipBg(t, selected)
        val fg = if (selected) neutralInvertedInk(t) else neutralSecondaryInk(t, 0.85f)
        pillDrawable.setColor(fill)
        pillDrawable.setStroke(0, Color.TRANSPARENT)
        setTextColor(fg)
        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)

        if (!animate || !changed) {
            radiusAnimator?.cancel()
            currentRadius = targetRadius
            pillDrawable.cornerRadius = targetRadius
            invalidate()
            return
        }

        radiusAnimator?.cancel()
        val start = currentRadius
        radiusAnimator = ValueAnimator.ofFloat(start, targetRadius).apply {
            duration = 280L
            interpolator = OvershootInterpolator(1.7f)
            addUpdateListener { anim ->
                currentRadius = (anim.animatedValue as Float).coerceAtLeast(0f)
                pillDrawable.cornerRadius = currentRadius
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        radiusAnimator?.cancel()
    }
}

/**
 * Barra de búsqueda estilo cápsula M3 Expressive con fondo tonal translúcido,
 * borde que se ilumina con accent al enfocar, botón de limpiar integrado y chip opcional de acción.
 */
class M3ExpressiveSearchBar(
    context: Context,
    private val dp: (Int) -> Int,
    hintText: String,
    existingEditText: EditText? = null,
    showActionButton: Boolean = false
) {
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(6), dp(8), dp(6))
        markSkipMonoTree()
    }
    val pillDrawable = FrostedGlassDrawable().apply {
        cornerRadius = dp(28).toFloat()
    }
    val leadingIcon = ImageView(context).apply {
        setImageResource(R.drawable.ic_m3_search)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
            marginStart = dp(4)
            marginEnd = dp(8)
        }
    }
    val input: EditText = (existingEditText ?: EditText(context)).apply {
        hint = hintText
        setSingleLine(true)
        textSize = 14f
        background = null
        setPadding(0, dp(8), dp(6), dp(8))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    val clearChipDrawable = GradientDrawable().apply {
        cornerRadius = dp(16).toFloat()
    }
    val clearBtn = ImageButton(context).apply {
        contentDescription = "Limpiar búsqueda"
        setImageResource(R.drawable.ic_m3_close)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = clearChipDrawable
        visibility = if (input.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
            marginEnd = if (showActionButton) dp(6) else dp(2)
        }
        attachElasticPressFeedback(0.88f)
        setOnClickListener {
            input.text?.clear()
            input.requestFocus()
        }
    }
    val actionChipDrawable = GradientDrawable().apply {
        cornerRadius = dp(18).toFloat()
    }
    val actionBtn: ImageButton? = if (showActionButton) {
        ImageButton(context).apply {
            contentDescription = "Buscar"
            setImageResource(R.drawable.ic_m3_search)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = actionChipDrawable
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            attachElasticPressFeedback(0.88f)
        }
    } else null

    private var lastTheme: ThemeColors? = null

    init {
        root.background = pillDrawable
        root.addView(leadingIcon)
        root.addView(input)
        root.addView(clearBtn)
        actionBtn?.let { root.addView(it) }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                clearBtn.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
        })
        input.setOnFocusChangeListener { _, hasFocus ->
            lastTheme?.let { applyTheme(it, hasFocus) }
        }
    }

    fun applyTheme(t: ThemeColors, forceFocused: Boolean = input.hasFocus()) {
        lastTheme = t
        pillDrawable.setColor(m3InputBg(t))
        pillDrawable.setStroke(0, Color.TRANSPARENT)

        input.setTextColor(neutralPrimaryInk(t))
        input.setHintTextColor(neutralSecondaryInk(t, 0.70f))
        input.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)

        leadingIcon.setColorFilter(if (forceFocused) neutralPrimaryInk(t) else neutralSecondaryInk(t, 0.75f))

        clearChipDrawable.setColor(m3ChipBg(t, active = false))
        clearBtn.setColorFilter(neutralPrimaryInk(t))

        actionBtn?.let { btn ->
            actionChipDrawable.setColor(neutralInvertedBg(t))
            btn.setColorFilter(neutralInvertedInk(t))
        }
    }
}

/**
 * Estiliza un EditText de diálogo como cápsula plana sin reflejos ni bordes llamativos.
 */
fun styleM3DialogEditText(editText: EditText, t: ThemeColors, dp: (Int) -> Int) {
    val gd = (editText.background as? FrostedGlassDrawable) ?: FrostedGlassDrawable()
    gd.cornerRadius = dp(20).toFloat()
    gd.setColor(m3ElevatedInnerFill(t, active = editText.hasFocus()))
    gd.setStroke(0, Color.TRANSPARENT)
    editText.background = gd
    editText.setPadding(dp(16), dp(13), dp(16), dp(13))
    editText.setTextColor(neutralPrimaryInk(t))
    editText.setHintTextColor(neutralSecondaryInk(t, 0.70f))
    editText.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
    editText.setOnFocusChangeListener { _, hasFocus ->
        gd.setColor(m3ElevatedInnerFill(t, active = hasFocus))
    }
}

/**
 * Crea un botón tipo pill para acciones de diálogos en contraste estricto blanco/negro.
 */
fun createM3DialogActionButton(
    context: Context,
    label: String,
    t: ThemeColors,
    dp: (Int) -> Int,
    isPrimary: Boolean,
    isDestructive: Boolean = false
): TextView {
    val bg = when {
        isPrimary -> neutralInvertedBg(t)
        else -> m3ElevatedInnerFill(t, active = isDestructive)
    }
    val fg = if (isPrimary) neutralInvertedInk(t) else neutralPrimaryInk(t)
    return TextView(context).apply {
        text = label
        textSize = 13.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(fg)
        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = FrostedGlassDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(bg)
            setStroke(0, Color.TRANSPARENT)
        }
        attachElasticPressFeedback(0.92f)
    }
}

/**
 * Construye y muestra un AlertDialog con superficie plana prácticamente opaca (28dp),
 * cabecera nítida en blanco/negro, botones en píldora y velo oscuro reforzado (dim).
 */
fun showM3ExpressiveDialog(
    activity: Activity,
    t: ThemeColors,
    dp: (Int) -> Int,
    title: String,
    message: String? = null,
    contentView: View? = null,
    positiveText: String? = null,
    onPositive: ((AlertDialog) -> Unit)? = null,
    negativeText: String? = null,
    onNegative: ((AlertDialog) -> Unit)? = null,
    neutralText: String? = null,
    onNeutral: ((AlertDialog) -> Unit)? = null,
    cancelable: Boolean = true,
    destructiveNegative: Boolean = false
): AlertDialog {
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        markSkipMonoTree()
        setPadding(dp(22), dp(22), dp(22), dp(18))
        applyFrostedGlassSurface(
            view = this,
            t = t,
            dp = dp,
            cornerDp = 28f,
            fillColor = m3SurfaceElevated(t)
        )
    }

    root.addView(TextView(activity).apply {
        text = title
        textSize = 19f
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = -0.015f
        setTextColor(neutralPrimaryInk(t))
        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        setPadding(0, 0, 0, if (!message.isNullOrBlank() || contentView != null) dp(8) else dp(14))
    })

    if (!message.isNullOrBlank()) {
        root.addView(TextView(activity).apply {
            text = message
            textSize = 13.5f
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextColor(neutralSecondaryInk(t, 0.75f))
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            setPadding(0, 0, 0, dp(14))
        })
    }

    if (contentView != null) {
        root.addView(contentView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })
    }

    val dialog = AlertDialog.Builder(activity)
        .setView(root)
        .setCancelable(cancelable)
        .create()

    if (positiveText != null || negativeText != null || neutralText != null) {
        val actionsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        if (neutralText != null) {
            val btnNeutral = createM3DialogActionButton(activity, neutralText, t, dp, isPrimary = false)
            btnNeutral.setOnClickListener {
                if (onNeutral != null) onNeutral(dialog) else dialog.dismiss()
            }
            actionsRow.addView(btnNeutral, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) })
        }
        if (negativeText != null) {
            val btnNeg = createM3DialogActionButton(
                activity,
                negativeText,
                t,
                dp,
                isPrimary = false,
                isDestructive = destructiveNegative
            )
            btnNeg.setOnClickListener {
                if (onNegative != null) onNegative(dialog) else dialog.dismiss()
            }
            actionsRow.addView(btnNeg, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { if (positiveText != null) marginEnd = dp(8) })
        }
        if (positiveText != null) {
            val btnPos = createM3DialogActionButton(activity, positiveText, t, dp, isPrimary = true)
            btnPos.setOnClickListener {
                if (onPositive != null) {
                    onPositive(dialog)
                } else {
                    dialog.dismiss()
                }
            }
            actionsRow.addView(btnPos, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        root.addView(actionsRow)
    }

    dialog.show()
    dialog.window?.let { win ->
        win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        win.setDimAmount(if (t.isDark) 0.72f else 0.56f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            win.attributes = win.attributes.apply {
                blurBehindRadius = dp(20)
            }
        }
    }
    return dialog
}

/**
 * Muestra un diálogo de selección M3 Expressive con filas segmentadas (22dp/8dp/22dp)
 * e indicador de opción activa opcional (`checkedIndex >= 0`).
 */
fun showM3ExpressiveItemsDialog(
    activity: Activity,
    t: ThemeColors,
    dp: (Int) -> Int,
    title: String,
    items: List<String>,
    checkedIndex: Int = -1,
    negativeText: String? = "Cancelar",
    onSelected: (Int) -> Unit
): AlertDialog {
    val listContainer = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }
    lateinit var dialogRef: AlertDialog

    items.forEachIndexed { idx, label ->
        val isChecked = idx == checkedIndex
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (idx < items.lastIndex) bottomMargin = dp(3)
            }
            attachElasticPressFeedback(0.97f)
        }
        applyM3SegmentedBackground(row, idx, items.size, t, dp, isActive = isChecked, outerDp = 20, innerDp = 8, onElevatedSurface = true)

        row.addView(TextView(activity).apply {
            text = label
            textSize = 14.5f
            typeface = if (isChecked) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(neutralPrimaryInk(t))
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        if (checkedIndex >= 0) {
            val dot = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginStart = dp(10) }
                background = GradientDrawable().apply {
                    cornerRadius = dp(5).toFloat()
                    setColor(if (isChecked) neutralPrimaryInk(t) else Color.TRANSPARENT)
                    if (!isChecked) setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(neutralPrimaryInk(t), 120))
                }
            }
            row.addView(dot)
        }

        row.setOnClickListener {
            dialogRef.dismiss()
            onSelected(idx)
        }
        listContainer.addView(row)
    }

    val scroll = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(listContainer)
    }
    if (items.size > 6) {
        scroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(320)
        )
    }

    dialogRef = showM3ExpressiveDialog(
        activity = activity,
        t = t,
        dp = dp,
        title = title,
        contentView = scroll,
        negativeText = negativeText
    )
    return dialogRef
}

/**
 * Muestra un diálogo de progreso M3 Expressive (28dp) con mensaje actualizable dinámicamente.
 */
fun showM3ExpressiveProgressDialog(
    activity: Activity,
    t: ThemeColors,
    dp: (Int) -> Int,
    title: String,
    initialMessage: String
): Pair<AlertDialog, TextView> {
    val row = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(6), dp(4), dp(6))
    }
    val spinner = ProgressBar(activity).apply {
        indeterminateTintList = android.content.res.ColorStateList.valueOf(neutralPrimaryInk(t))
        layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(14) }
    }
    val msgTv = TextView(activity).apply {
        text = initialMessage
        textSize = 13.5f
        setTextColor(neutralSecondaryInk(t, 0.75f))
        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    row.addView(spinner)
    row.addView(msgTv)

    val dialog = showM3ExpressiveDialog(
        activity = activity,
        t = t,
        dp = dp,
        title = title,
        contentView = row,
        cancelable = false
    )
    return dialog to msgTv
}
