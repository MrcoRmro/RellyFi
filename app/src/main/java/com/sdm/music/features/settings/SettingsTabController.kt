package com.sdm.music

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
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
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

/** Vistas de la pestaña Ajustes (MainActivity las asigna a sus propiedades lateinit). */
class SettingsViews(
    val root: LinearLayout,
    val contentContainer: LinearLayout,
    val txtSettingsHeader: TextView,
    val btnCambiarTema: Button,
    val switchCrossfade: Switch,
    val btnOpcionesDescarga: Button,
    val btnSleepTimer: Button
)

class SettingsTabController(
    private val activity: Activity,
    private val scope: LifecycleCoroutineScope,
    private val handler: Handler,
    private val prefs: () -> SharedPreferences,
    private val dp: (Int) -> Int,
    private val coverArtManager: () -> CoverArtManager,
    private val getBaseMusicDirectory: () -> File,
    // Cola / pista actual
    private val getPlaylistActual: () -> List<String>,
    private val getCurrentIndex: () -> Int,
    private val notifyQueueDataSetChanged: () -> Unit,
    private val refreshHomeRecommendationsOnly: () -> Unit,
    private val launchCoverPicker: () -> Unit,
    private val setVinylBitmap: (Bitmap) -> Unit,
    private val updateNowPlayingMeta: (Bitmap) -> Unit,
    // Servicio / reproducción
    private val isAudioPlaying: () -> Boolean,
    private val pausePlayback: () -> Unit,
    private val isCrossfadeEnabled: () -> Boolean,
    private val onCrossfadeChanged: (Boolean) -> Unit,
    // Tema
    private val theme: () -> ThemeColors,
    private val animateThemeTransition: (ThemeColors) -> Unit,
    private val isTvMode: () -> Boolean,
    private val getDynamicThemeMode: () -> DynamicThemeMode,
    private val setDynamicThemeMode: (DynamicThemeMode) -> Unit,
    private val onDynamicThemeEnabled: () -> Unit,
    private val stopLiveVideoTheme: () -> Unit,
    private val onRefreshDynamicTheme: (Bitmap) -> Unit,
    private val isCustomThemeActive: () -> Boolean = { false },
    private val setCustomThemeActive: (Boolean) -> Unit = {},
    private val onContainerOpacityChanged: (Int) -> Unit = {},
    private val onBackgroundAnimationModeChanged: (BackgroundAnimationMode) -> Unit = {},
    private val onVinylSpinChanged: (Boolean) -> Unit = {},
    private val onRequestCavaPermission: ((onResult: (Boolean) -> Unit) -> Unit)? = null,
    private val getAudioSessionId: () -> Int = { 0 },
    private val onEqualizerSettingsChanged: () -> Unit = {},
    // Otros diálogos
    private val mostrarDialogoOpcionesDescarga: () -> Unit
) {

    private var txtSettingsHeaderRef: TextView? = null
    private var txtPlaybackHeaderRef: TextView? = null
    private var btnCambiarTemaRef: Button? = null
    private var themeSubLabelRef: TextView? = null
    private var themeCardRef: LinearLayout? = null
    private var opacityRowRef: LinearLayout? = null
    private var opacityTitleRef: TextView? = null
    private var opacityValueRef: TextView? = null
    private var opacityResetBtnRef: TextView? = null
    private var opacitySubRef: TextView? = null
    private var opacitySeekBarRef: SeekBar? = null
    private var animationsRowRef: LinearLayout? = null
    private var animationsTitleRef: TextView? = null
    private var animationsSubRef: TextView? = null
    private var eqRowRef: LinearLayout? = null
    private var eqTitleRef: TextView? = null
    private var eqSubRef: TextView? = null
    private var switchRowRef: LinearLayout? = null
    private var switchRef: Switch? = null
    private var switchSubRef: TextView? = null
    private var downloadsRowRef: LinearLayout? = null
    private var btnOpcionesDescargaRef: Button? = null
    private var downloadsSubRef: TextView? = null
    private var sleepRowRef: LinearLayout? = null
    private var btnSleepTimerRef: Button? = null
    private var sleepSubRef: TextView? = null
    private var txtAboutHeaderRef: TextView? = null
    private var updateRowRef: LinearLayout? = null
    private var btnCheckUpdatesRef: Button? = null
    private var updateSubRef: TextView? = null

    private fun animationsSummaryLabel(): String {
        val bg = RellyAppearanceConfig.backgroundAnimationMode.displayName
        val vinyl = if (RellyAppearanceConfig.vinylSpinEnabled) "Vinilo activo" else "Vinilo detenido"
        return "$bg · $vinyl"
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun SeekBar.enableSmoothHorizontalDrag(minHeightDp: Int = 44) {
        minimumHeight = dp(minHeightDp)
        splitTrack = false
        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
    }

    private fun styleSeekBarMonochrome(bar: SeekBar, t: ThemeColors, accentTrackColor: Int = t.accent) {
        val primary = neutralPrimaryInk(t)
        val invertedBg = neutralInvertedBg(t)
        val thumbSize = dp(20)
        bar.thumb = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(thumbSize, thumbSize)
            setColor(invertedBg)
            setStroke(dp(2).coerceAtLeast(2), primary)
        }
        bar.thumbOffset = thumbSize / 2
        bar.progressTintList = ColorStateList.valueOf(accentTrackColor)
        bar.progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 54))
    }

    private fun savedCustomBgColor(): Int =
        prefs().getInt(RellyAppearanceConfig.PREF_CUSTOM_BG_COLOR, RellyAppearanceConfig.DEFAULT_CUSTOM_BG_COLOR)

    private fun savedCustomAccentColor(): Int =
        prefs().getInt(RellyAppearanceConfig.PREF_CUSTOM_ACCENT_COLOR, RellyAppearanceConfig.DEFAULT_CUSTOM_ACCENT_COLOR)

    private fun formatHexColor(color: Int): String =
        String.format("#%06X", color and 0xFFFFFF)

    private fun currentThemeLabel(): String {
        if (isCustomThemeActive()) {
            return RellyAppearanceConfig.CUSTOM_THEME_DISPLAY_NAME
        }
        val mode = getDynamicThemeMode()
        return if (mode.isDynamic) {
            mode.displayName
        } else {
            prefs().getString("APP_THEME", "Blanco con rojo") ?: "Blanco con rojo"
        }
    }

    fun buildSettingsView(pageLayoutParams: ViewGroup.LayoutParams): SettingsViews {
        val t0 = theme()
        val root = LinearLayout(activity).apply {
            layoutParams = pageLayoutParams
            orientation = LinearLayout.VERTICAL
            markSkipMonoTree()
        }
        val settingsScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(20))
            clipToPadding = false
        }
        val settingsContent = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(56), dp(16), dp(24))
        }

        val txtSettingsHeader = TextView(activity).apply {
            text = "APARIENCIA"
            textSize = 11.5f
            letterSpacing = 0.11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(8), dp(4), dp(10))
        }
        txtSettingsHeaderRef = txtSettingsHeader

        // Bloque agrupado 1: Apariencia (3 ítems segmentados: Tema visual, Opacidad, Animaciones)
        val themeCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(3) }
            attachElasticPressFeedback(0.98f)
            setOnClickListener { mostrarSelectorTemas() }
        }
        themeCardRef = themeCard

        val btnCambiarTema = Button(activity).apply {
            text = "Tema visual"
            isAllCaps = false
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = null
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { mostrarSelectorTemas() }
        }
        btnCambiarTemaRef = btnCambiarTema

        val themeSubLabel = TextView(activity).apply {
            text = "Activo: ${currentThemeLabel()}"
            textSize = 12.5f
        }
        themeSubLabelRef = themeSubLabel

        themeCard.addView(btnCambiarTema)
        themeCard.addView(themeSubLabel)

        val opacityRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(3) }
        }
        opacityRowRef = opacityRow

        val opacityHeaderRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(2) }
        }
        val opacityTitle = TextView(activity).apply {
            text = "Opacidad de contenedores"
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        opacityTitleRef = opacityTitle
        val opacityValue = TextView(activity).apply {
            text = "${RellyAppearanceConfig.containerOpacityPercent}%"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setPadding(dp(6), 0, dp(8), 0)
        }
        opacityValueRef = opacityValue
        val opacityResetBtn = TextView(activity).apply {
            text = "Por defecto"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(4), dp(10), dp(4))
            attachElasticPressFeedback(0.92f)
        }
        opacityResetBtnRef = opacityResetBtn
        opacityHeaderRow.addView(opacityTitle)
        opacityHeaderRow.addView(opacityValue)
        opacityHeaderRow.addView(opacityResetBtn)

        val opacitySub = TextView(activity).apply {
            text = "Ajusta tarjetas, barras y dock sin afectar menús ni reproductor"
            textSize = 12f
            setPadding(0, 0, 0, dp(4))
        }
        opacitySubRef = opacitySub

        val opacitySeekBar = SeekBar(activity).apply {
            max = RellyAppearanceConfig.MAX_CONTAINER_OPACITY_PCT - RellyAppearanceConfig.MIN_CONTAINER_OPACITY_PCT
            progress = (RellyAppearanceConfig.containerOpacityPercent - RellyAppearanceConfig.MIN_CONTAINER_OPACITY_PCT)
                .coerceIn(0, max)
            setPadding(dp(10), dp(10), dp(10), dp(8))
            enableSmoothHorizontalDrag(minHeightDp = 46)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val pct = (RellyAppearanceConfig.MIN_CONTAINER_OPACITY_PCT + progress)
                        .coerceIn(RellyAppearanceConfig.MIN_CONTAINER_OPACITY_PCT, RellyAppearanceConfig.MAX_CONTAINER_OPACITY_PCT)
                    opacityValue.text = "${pct}%"
                    if (fromUser) {
                        RellyAppearanceConfig.containerOpacityPercent = pct
                        onContainerOpacityChanged(pct)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    prefs().edit()
                        .putInt(RellyAppearanceConfig.PREF_CONTAINER_OPACITY_PCT, RellyAppearanceConfig.containerOpacityPercent)
                        .apply()
                }
            })
        }
        opacitySeekBarRef = opacitySeekBar

        opacityResetBtn.setOnClickListener {
            val defPct = RellyAppearanceConfig.DEFAULT_CONTAINER_OPACITY_PCT
            RellyAppearanceConfig.containerOpacityPercent = defPct
            prefs().edit().putInt(RellyAppearanceConfig.PREF_CONTAINER_OPACITY_PCT, defPct).apply()
            opacitySeekBar.progress = defPct - RellyAppearanceConfig.MIN_CONTAINER_OPACITY_PCT
            opacityValue.text = "${defPct}%"
            onContainerOpacityChanged(defPct)
        }

        opacityRow.addView(opacityHeaderRow)
        opacityRow.addView(opacitySub)
        opacityRow.addView(opacitySeekBar)

        val animationsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) }
            attachElasticPressFeedback(0.98f)
            setOnClickListener { mostrarDialogoAnimaciones() }
        }
        animationsRowRef = animationsRow

        val animationsTitle = TextView(activity).apply {
            text = "Animaciones"
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(2))
        }
        animationsTitleRef = animationsTitle
        val animationsSub = TextView(activity).apply {
            text = animationsSummaryLabel()
            textSize = 12f
        }
        animationsSubRef = animationsSub
        animationsRow.addView(animationsTitle)
        animationsRow.addView(animationsSub)

        val txtHeaderPlayback = TextView(activity).apply {
            text = "REPRODUCCIÓN Y AUDIO"
            textSize = 11.5f
            letterSpacing = 0.11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(4), dp(4), dp(10))
        }
        txtPlaybackHeaderRef = txtHeaderPlayback

        // Bloque agrupado 2 (4 ítems segmentados: Ecualizador, Fade Out, Descargas, Temporizador)
        val eqRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(3) }
            attachElasticPressFeedback(0.98f)
            setOnClickListener { mostrarDialogoEcualizador() }
        }
        eqRowRef = eqRow
        val eqTitle = TextView(activity).apply {
            text = "Ecualizador"
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(2))
        }
        eqTitleRef = eqTitle
        val eqSub = TextView(activity).apply {
            text = RellyEqualizerConfig.summaryLabel(prefs())
            textSize = 12f
        }
        eqSubRef = eqSub
        eqRow.addView(eqTitle)
        eqRow.addView(eqSub)
        val switchRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(13), dp(14), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(3) }
        }
        switchRowRef = switchRow

        val switchCrossfade = Switch(activity).apply {
            text = "Fundido Suave (Fade Out)"
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isChecked = isCrossfadeEnabled()
            setPadding(0, 0, 0, dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnCheckedChangeListener { _, checked ->
                onCrossfadeChanged(checked)
                prefs().edit().putBoolean("CROSSFADE", checked).apply()
            }
        }
        switchRef = switchCrossfade

        val switchSub = TextView(activity).apply {
            text = "Suaviza el volumen durante los últimos segundos de cada pista"
            textSize = 12f
        }
        switchSubRef = switchSub
        switchRow.addView(switchCrossfade)
        switchRow.addView(switchSub)

        val downloadsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(3) }
            attachElasticPressFeedback(0.98f)
            setOnClickListener { mostrarDialogoOpcionesDescarga() }
        }
        downloadsRowRef = downloadsRow

        val btnOpcionesDescarga = Button(activity).apply {
            text = "Opciones de descargas"
            isAllCaps = false
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = null
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { mostrarDialogoOpcionesDescarga() }
        }
        btnOpcionesDescargaRef = btnOpcionesDescarga

        val downloadsSub = TextView(activity).apply {
            text = "Modo streaming, guardado local y descarga automática de videoclips"
            textSize = 12f
        }
        downloadsSubRef = downloadsSub
        downloadsRow.addView(btnOpcionesDescarga)
        downloadsRow.addView(downloadsSub)

        val sleepRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            attachElasticPressFeedback(0.98f)
            setOnClickListener { mostrarDialogoSleepTimer() }
        }
        sleepRowRef = sleepRow

        val btnSleepTimer = Button(activity).apply {
            text = "Temporizador de Apagado"
            isAllCaps = false
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = null
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { mostrarDialogoSleepTimer() }
        }
        btnSleepTimerRef = btnSleepTimer

        val sleepSub = TextView(activity).apply {
            text = "Detiene la música automáticamente tras el intervalo elegido"
            textSize = 12f
        }
        sleepSubRef = sleepSub
        sleepRow.addView(btnSleepTimer)
        sleepRow.addView(sleepSub)

        val installedVersion = UpdateChecker.getInstalledVersionName(activity)
        val txtAboutHeader = TextView(activity).apply {
            text = "VERSIÓN Y ACTUALIZACIONES"
            textSize = 11.5f
            letterSpacing = 0.11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(18), dp(4), dp(10))
        }
        txtAboutHeaderRef = txtAboutHeader

        val updateRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            attachElasticPressFeedback(0.98f)
            setOnClickListener {
                Toast.makeText(activity, "Comprobando actualizaciones...", Toast.LENGTH_SHORT).show()
                UpdateChecker.verificarActualizacion(
                    activity = activity,
                    forzar = true,
                    activeTheme = theme(),
                    showUpToDateToast = true
                )
            }
        }
        updateRowRef = updateRow

        val btnCheckUpdates = Button(activity).apply {
            text = "RellyFi v$installedVersion"
            isAllCaps = false
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = null
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                Toast.makeText(activity, "Comprobando actualizaciones...", Toast.LENGTH_SHORT).show()
                UpdateChecker.verificarActualizacion(
                    activity = activity,
                    forzar = true,
                    activeTheme = theme(),
                    showUpToDateToast = true
                )
            }
        }
        btnCheckUpdatesRef = btnCheckUpdates

        val updateSub = TextView(activity).apply {
            text = "Toca para buscar nuevas versiones en GitHub"
            textSize = 12f
        }
        updateSubRef = updateSub
        updateRow.addView(btnCheckUpdates)
        updateRow.addView(updateSub)

        settingsContent.addView(txtSettingsHeader)
        settingsContent.addView(themeCard)
        settingsContent.addView(opacityRow)
        settingsContent.addView(animationsRow)
        settingsContent.addView(txtHeaderPlayback)
        settingsContent.addView(eqRow)
        settingsContent.addView(switchRow)
        settingsContent.addView(downloadsRow)
        settingsContent.addView(sleepRow)
        settingsContent.addView(txtAboutHeader)
        settingsContent.addView(updateRow)
        settingsScroll.addView(settingsContent)
        root.addView(settingsScroll)

        applyTheme(t0)
        return SettingsViews(root, settingsContent, txtSettingsHeader, btnCambiarTema, switchCrossfade, btnOpcionesDescarga, btnSleepTimer)
    }

    /**
     * Actualiza la opacidad de las tarjetas en vivo sin mutar el thumb ni los drawables
     * del `SeekBar` mientras el usuario lo está arrastrando.
     */
    fun applyContainerOpacityLive(t: ThemeColors) {
        val fill = m3SurfaceContainer(t)
        listOfNotNull(
            themeCardRef,
            opacityRowRef,
            animationsRowRef,
            eqRowRef,
            switchRowRef,
            downloadsRowRef,
            sleepRowRef,
            updateRowRef
        ).forEach { row ->
            (row.background as? FrostedGlassDrawable)?.setColor(fill)
        }
        (opacityResetBtnRef?.background as? FrostedGlassDrawable)?.setColor(m3ChipBg(t, active = false))
    }

    fun applyTheme(t: ThemeColors) {
        val primary = neutralPrimaryInk(t)
        val secondary = neutralSecondaryInk(t, 0.74f)

        txtSettingsHeaderRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        txtPlaybackHeaderRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        val appearanceRows = listOfNotNull(themeCardRef, opacityRowRef, animationsRowRef)
        appearanceRows.forEachIndexed { idx, row ->
            applyM3SegmentedBackground(row, idx, appearanceRows.size, t, dp, isActive = false, outerDp = 22, innerDp = 8)
        }
        btnCambiarTemaRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        themeSubLabelRef?.apply {
            text = "Activo: ${currentThemeLabel()}"
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        opacityTitleRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        opacityValueRef?.apply {
            text = "${RellyAppearanceConfig.containerOpacityPercent}%"
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        opacityResetBtnRef?.apply {
            applyFrostedGlassSurface(this, t, dp, cornerDp = 14f, fillColor = m3ChipBg(t, active = false))
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        opacitySubRef?.apply {
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        opacitySeekBarRef?.let { bar ->
            styleSeekBarMonochrome(bar, t, t.accent)
        }

        animationsTitleRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        animationsSubRef?.apply {
            text = animationsSummaryLabel()
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        val groupRows = listOfNotNull(eqRowRef, switchRowRef, downloadsRowRef, sleepRowRef)
        groupRows.forEachIndexed { idx, row ->
            applyM3SegmentedBackground(row, idx, groupRows.size, t, dp, isActive = false, outerDp = 22, innerDp = 8)
        }

        eqTitleRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        eqSubRef?.apply {
            text = RellyEqualizerConfig.summaryLabel(prefs())
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        switchRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            styleM3Switch(this, t)
        }
        switchSubRef?.apply {
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        btnOpcionesDescargaRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        downloadsSubRef?.apply {
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        btnSleepTimerRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        sleepSubRef?.apply {
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        txtAboutHeaderRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        updateRowRef?.let { row ->
            applyM3SegmentedBackground(row, 0, 1, t, dp, isActive = false, outerDp = 24, innerDp = 8)
        }
        btnCheckUpdatesRef?.apply {
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        updateSubRef?.apply {
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
    }

    fun mostrarDialogoSleepTimer() {
        val options = listOf("Desactivar", "15 minutos", "30 minutos", "45 minutos", "60 minutos")
        showM3ExpressiveItemsDialog(
            activity = activity,
            t = theme(),
            dp = dp,
            title = "Apagar música en...",
            items = options
        ) { w ->
            handler.removeCallbacksAndMessages("SLEEP_TIMER")
            if (w == 0) {
                Toast.makeText(activity, "Temporizador desactivado", Toast.LENGTH_SHORT).show()
                return@showM3ExpressiveItemsDialog
            }
            val mins = w * 15
            handler.postDelayed(
                {
                    if (isAudioPlaying()) pausePlayback()
                    Toast.makeText(activity, "Música apagada", Toast.LENGTH_LONG).show()
                },
                "SLEEP_TIMER",
                (mins * 60 * 1000).toLong()
            )
            Toast.makeText(activity, "La música se pausará en $mins minutos", Toast.LENGTH_SHORT).show()
        }
    }

    fun mostrarSelectorTemas() {
        val t = theme()
        val primary = neutralPrimaryInk(t)
        val secondary = neutralSecondaryInk(t, 0.74f)

        val dynamicOptions = arrayOf(
            DynamicThemeMode.DARK.displayName,
            DynamicThemeMode.LIGHT.displayName,
            RellyAppearanceConfig.CUSTOM_THEME_DISPLAY_NAME
        )
        val staticNames = THEMES.keys.toTypedArray()
        val allOptions = (dynamicOptions + staticNames).toList()

        val currentMode = getDynamicThemeMode()
        val savedName = prefs().getString("APP_THEME", "Blanco con rojo") ?: "Blanco con rojo"
        val checkedIndex = when {
            isCustomThemeActive() -> 2
            currentMode == DynamicThemeMode.DARK -> 0
            currentMode == DynamicThemeMode.LIGHT -> 1
            else -> {
                val idx = staticNames.indexOf(savedName)
                if (idx >= 0) dynamicOptions.size + idx else 3
            }
        }

        val contentBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        lateinit var dialogRef: androidx.appcompat.app.AlertDialog

        // Chip / fila integrada "Personalizar colores" con vista previa de los 2 círculos elegidos
        val customBg = savedCustomBgColor()
        val customAccent = savedCustomAccentColor()
        val customizeBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            attachElasticPressFeedback(0.97f)
            applyFrostedGlassSurface(
                this,
                t,
                dp,
                cornerDp = 20f,
                fillColor = m3ElevatedInnerFill(t, active = isCustomThemeActive())
            )
            setOnClickListener {
                dialogRef.dismiss()
                mostrarCreadorTemaPersonalizado()
            }
        }
        val custTextCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        custTextCol.addView(TextView(activity).apply {
            text = "Personalizar colores"
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        })
        custTextCol.addView(TextView(activity).apply {
            text = "Fondo ${formatHexColor(customBg)} · Acento ${formatHexColor(customAccent)}"
            textSize = 11.5f
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        })

        val previewChip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(6), dp(9), dp(6))
            applyFrostedGlassSurface(this, t, dp, cornerDp = 16f, fillColor = m3ChipBg(t, active = false))
        }
        val dotStroke = ColorUtils.setAlphaComponent(primary, 110)
        val strokePx = dp(1).coerceAtLeast(1)
        previewChip.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(5) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(customBg)
                setStroke(strokePx, dotStroke)
            }
        })
        previewChip.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(customAccent)
                setStroke(strokePx, dotStroke)
            }
        })
        customizeBtn.addView(custTextCol)
        customizeBtn.addView(previewChip)
        contentBox.addView(customizeBtn)

        val listContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        allOptions.forEachIndexed { idx, label ->
            val isChecked = idx == checkedIndex
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < allOptions.lastIndex) bottomMargin = dp(3)
                }
                attachElasticPressFeedback(0.97f)
            }
            applyM3SegmentedBackground(row, idx, allOptions.size, t, dp, isActive = isChecked, outerDp = 20, innerDp = 8, onElevatedSurface = true)
            row.addView(TextView(activity).apply {
                text = label
                textSize = 14.5f
                typeface = if (isChecked) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(primary)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginStart = dp(10) }
                background = GradientDrawable().apply {
                    cornerRadius = dp(5).toFloat()
                    setColor(if (isChecked) primary else Color.TRANSPARENT)
                    if (!isChecked) setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(primary, 120))
                }
            })
            row.setOnClickListener {
                dialogRef.dismiss()
                when (idx) {
                    0 -> {
                        setCustomThemeActive(false)
                        setDynamicThemeMode(DynamicThemeMode.DARK)
                        prefs().edit().putString("APP_THEME", DynamicThemeMode.DARK.prefKey).apply()
                        onDynamicThemeEnabled()
                    }
                    1 -> {
                        setCustomThemeActive(false)
                        setDynamicThemeMode(DynamicThemeMode.LIGHT)
                        prefs().edit().putString("APP_THEME", DynamicThemeMode.LIGHT.prefKey).apply()
                        onDynamicThemeEnabled()
                    }
                    2 -> {
                        setDynamicThemeMode(DynamicThemeMode.OFF)
                        setCustomThemeActive(true)
                        prefs().edit().putString("APP_THEME", RellyAppearanceConfig.CUSTOM_THEME_PREF_KEY).apply()
                        stopLiveVideoTheme()
                        animateThemeTransition(buildCustomThemeColors(savedCustomBgColor(), savedCustomAccentColor()))
                    }
                    else -> {
                        val selectedName = allOptions[idx]
                        setCustomThemeActive(false)
                        setDynamicThemeMode(DynamicThemeMode.OFF)
                        prefs().edit().putString("APP_THEME", selectedName).apply()
                        stopLiveVideoTheme()
                        animateThemeTransition(THEMES[selectedName] ?: THEMES["Blanco con rojo"]!!)
                    }
                }
                themeSubLabelRef?.text = "Activo: ${currentThemeLabel()}"
            }
            listContainer.addView(row)
        }

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(300)
            )
            addView(listContainer)
        }
        contentBox.addView(scroll)

        dialogRef = showM3ExpressiveDialog(
            activity = activity,
            t = t,
            dp = dp,
            title = "Tema visual",
            contentView = contentBox,
            negativeText = "Cancelar"
        )
    }

    private fun mostrarDialogoAnimaciones() {
        val t = theme()
        val primary = neutralPrimaryInk(t)
        val secondary = neutralSecondaryInk(t, 0.74f)

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        container.addView(TextView(activity).apply {
            text = "ANIMACIÓN DE FONDO"
            textSize = 11f
            letterSpacing = 0.10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            setPadding(dp(4), 0, dp(4), dp(8))
        })

        val modes = listOf(
            BackgroundAnimationMode.WAVES to "Ondas suaves continuas con colores del tema",
            BackgroundAnimationMode.CAVA to "Olas líquidas superpuestas que fluyen al ritmo del audio",
            BackgroundAnimationMode.STATIC to "Fondo fijo sin animación para ahorrar batería"
        )
        val modeRows = mutableListOf<Triple<BackgroundAnimationMode, LinearLayout, View>>()

        fun refreshModeRows(activeMode: BackgroundAnimationMode) {
            modeRows.forEachIndexed { idx, (mode, row, dot) ->
                val isSel = mode == activeMode
                applyM3SegmentedBackground(row, idx, modeRows.size, t, dp, isActive = isSel, outerDp = 20, innerDp = 8, onElevatedSurface = true)
                dot.background = GradientDrawable().apply {
                    cornerRadius = dp(5).toFloat()
                    setColor(if (isSel) primary else Color.TRANSPARENT)
                    if (!isSel) setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(primary, 120))
                }
            }
        }

        fun commitBackgroundMode(mode: BackgroundAnimationMode) {
            RellyAppearanceConfig.backgroundAnimationMode = mode
            prefs().edit()
                .putString(RellyAppearanceConfig.PREF_BACKGROUND_ANIM_MODE, mode.prefKey)
                .putBoolean(RellyAppearanceConfig.PREF_ANIMATED_WAVES, mode == BackgroundAnimationMode.WAVES)
                .apply()
            refreshModeRows(mode)
            animationsSubRef?.text = animationsSummaryLabel()
            onBackgroundAnimationModeChanged(mode)
        }

        modes.forEachIndexed { idx, (mode, desc) ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = if (idx < modes.lastIndex) dp(3) else dp(14) }
                attachElasticPressFeedback(0.97f)
            }
            val textCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
            }
            textCol.addView(TextView(activity).apply {
                text = mode.displayName
                textSize = 14.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(primary)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            })
            textCol.addView(TextView(activity).apply {
                text = desc
                textSize = 11.8f
                setTextColor(secondary)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            })
            val dot = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(10), dp(10))
            }
            row.addView(textCol)
            row.addView(dot)
            modeRows.add(Triple(mode, row, dot))

            row.setOnClickListener {
                if (mode == BackgroundAnimationMode.CAVA &&
                    activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                ) {
                    val reqHelper = onRequestCavaPermission
                    if (reqHelper != null) {
                        reqHelper { granted ->
                            if (granted) {
                                commitBackgroundMode(BackgroundAnimationMode.CAVA)
                            } else {
                                Toast.makeText(
                                    activity,
                                    "Permiso de audio denegado: no se puede activar el modo CAVA",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    } else {
                        Toast.makeText(activity, "Se requiere permiso de audio para el modo CAVA", Toast.LENGTH_SHORT).show()
                    }
                    return@setOnClickListener
                }
                commitBackgroundMode(mode)
            }
            container.addView(row)
        }
        refreshModeRows(RellyAppearanceConfig.backgroundAnimationMode)

        container.addView(TextView(activity).apply {
            text = "REPRODUCTOR"
            textSize = 11f
            letterSpacing = 0.10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            setPadding(dp(4), 0, dp(4), dp(8))
        })

        val vinylCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        applyM3SegmentedBackground(vinylCard, 0, 1, t, dp, isActive = false, outerDp = 20, innerDp = 8, onElevatedSurface = true)

        val vinylSwitch = Switch(activity).apply {
            text = "Giro del vinilo"
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            isChecked = RellyAppearanceConfig.vinylSpinEnabled
            styleM3Switch(this, t)
            setPadding(0, 0, 0, dp(3))
            setOnCheckedChangeListener { _, checked ->
                RellyAppearanceConfig.vinylSpinEnabled = checked
                prefs().edit().putBoolean(RellyAppearanceConfig.PREF_VINYL_SPIN_ENABLED, checked).apply()
                animationsSubRef?.text = animationsSummaryLabel()
                onVinylSpinChanged(checked)
            }
        }
        vinylCard.addView(vinylSwitch)
        vinylCard.addView(TextView(activity).apply {
            text = "Activa o detiene la rotación de la carátula en el reproductor"
            textSize = 12f
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        })
        container.addView(vinylCard)

        showM3ExpressiveDialog(
            activity = activity,
            t = t,
            dp = dp,
            title = "Animaciones",
            contentView = container,
            positiveText = "Listo"
        )
    }

    private fun mostrarDialogoEcualizador() {
        val t = theme()
        val primary = neutralPrimaryInk(t)
        val secondary = neutralSecondaryInk(t, 0.74f)

        val meta = RellyEqualizerConfig.probeEqualizerMeta(getAudioSessionId())
        var eqEnabled = RellyEqualizerConfig.isEnabled(prefs())
        var activePreset = RellyEqualizerConfig.getPresetName(prefs())
        val bandLevels = RellyEqualizerConfig.loadBandLevelsMb(prefs(), meta)
        var bassStrength = RellyEqualizerConfig.getBassBoostStrength(prefs())
        var isSyncing = false

        val minMb = meta.minLevelMb.toInt()
        val maxMb = meta.maxLevelMb.toInt()
        val spanMb = (maxMb - minMb).coerceAtLeast(100)

        val rootCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        val masterCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        applyM3SegmentedBackground(masterCard, 0, 1, t, dp, isActive = false, outerDp = 20, innerDp = 8, onElevatedSurface = true)

        val masterSwitch = Switch(activity).apply {
            text = "Activar ecualizador"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            isChecked = eqEnabled
            styleM3Switch(this, t)
        }
        masterCard.addView(masterSwitch)
        rootCol.addView(masterCard)

        val controlsGroup = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Chips de presets rápidos
        val presetScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val presetRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val presetChips = mutableListOf<Pair<String, ExpressiveMorphChip>>()

        val bandHolders = mutableListOf<Triple<Int, SeekBar, TextView>>()
        lateinit var bassBarRef: SeekBar
        lateinit var bassValRef: TextView

        fun formatDb(mb: Short): String {
            val db = mb.toFloat() / 100f
            return String.format(Locale.US, "%+.1f dB", db)
        }

        fun persistAndApply() {
            RellyEqualizerConfig.saveSettings(
                prefs = prefs(),
                enabled = eqEnabled,
                presetName = activePreset,
                levelsMb = bandLevels,
                bassBoostStrength = bassStrength
            )
            eqSubRef?.text = RellyEqualizerConfig.summaryLabel(prefs())
            onEqualizerSettingsChanged()
        }

        fun refreshEqUi() {
            isSyncing = true
            try {
                controlsGroup.alpha = if (eqEnabled) 1f else 0.45f
                presetChips.forEach { (name, chip) ->
                    chip.setSelectedState(name == activePreset, t, animate = false)
                }
                bandHolders.forEach { (idx, bar, labelTv) ->
                    val mb = bandLevels[idx]
                    bar.progress = (mb.toInt() - minMb).coerceIn(0, spanMb)
                    labelTv.text = formatDb(mb)
                }
                bassBarRef.progress = bassStrength.coerceIn(0, 1000)
                bassValRef.text = "${bassStrength / 10}%"
            } finally {
                isSyncing = false
            }
        }

        RellyEqualizerConfig.PRESET_NAMES.forEach { presetName ->
            val chip = ExpressiveMorphChip(activity, dp(10).toFloat(), dp(18).toFloat()).apply {
                text = presetName
                textSize = 12f
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(7) }
                setOnClickListener {
                    if (presetName != RellyEqualizerConfig.PRESET_CUSTOM) {
                        val presetCurve = RellyEqualizerConfig.computePresetLevelsMb(presetName, meta)
                        for (i in bandLevels.indices) {
                            bandLevels[i] = presetCurve[i]
                        }
                        activePreset = presetName
                        if (!eqEnabled) {
                            eqEnabled = true
                            masterSwitch.isChecked = true
                        }
                        refreshEqUi()
                        persistAndApply()
                    }
                }
            }
            presetChips.add(presetName to chip)
            presetRow.addView(chip)
        }
        presetScroll.addView(presetRow)
        controlsGroup.addView(presetScroll)

        // Sliders por banda de frecuencia
        meta.bands.forEach { spec ->
            val bandRow = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            val headRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            headRow.addView(TextView(activity).apply {
                text = spec.label
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(primary)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val dbTv = TextView(activity).apply {
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                fontFeatureSettings = "tnum"
                setTextColor(secondary)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            headRow.addView(dbTv)

            val bar = SeekBar(activity).apply {
                max = spanMb
                setPadding(dp(10), dp(8), dp(10), dp(8))
                enableSmoothHorizontalDrag(minHeightDp = 42)
                styleSeekBarMonochrome(this, t, t.accent)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (!fromUser || isSyncing) return
                        val mb = (minMb + progress).coerceIn(minMb, maxMb).toShort()
                        bandLevels[spec.index] = mb
                        dbTv.text = formatDb(mb)
                        if (activePreset != RellyEqualizerConfig.PRESET_CUSTOM) {
                            activePreset = RellyEqualizerConfig.PRESET_CUSTOM
                            presetChips.forEach { (name, chip) ->
                                chip.setSelectedState(name == activePreset, t, animate = false)
                            }
                        }
                        if (!eqEnabled) {
                            eqEnabled = true
                            masterSwitch.isChecked = true
                            controlsGroup.alpha = 1f
                        }
                        RellyEqualizerConfig.saveSettings(prefs(), eqEnabled, activePreset, bandLevels, bassStrength)
                        onEqualizerSettingsChanged()
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        eqSubRef?.text = RellyEqualizerConfig.summaryLabel(prefs())
                    }
                })
            }
            bandHolders.add(Triple(spec.index, bar, dbTv))
            bandRow.addView(headRow)
            bandRow.addView(bar)
            controlsGroup.addView(bandRow)
        }

        // Refuerzo de graves (BassBoost)
        val bassHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(8), dp(2), 0)
        }
        bassHeader.addView(TextView(activity).apply {
            text = "Refuerzo de graves (Bass Boost)"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        bassValRef = TextView(activity).apply {
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        bassHeader.addView(bassValRef)
        bassBarRef = SeekBar(activity).apply {
            max = 1000
            setPadding(dp(10), dp(8), dp(10), dp(8))
            enableSmoothHorizontalDrag(minHeightDp = 42)
            styleSeekBarMonochrome(this, t, t.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || isSyncing) return
                    bassStrength = progress.coerceIn(0, 1000)
                    bassValRef.text = "${bassStrength / 10}%"
                    if (!eqEnabled && bassStrength > 0) {
                        eqEnabled = true
                        masterSwitch.isChecked = true
                        controlsGroup.alpha = 1f
                    }
                    RellyEqualizerConfig.saveSettings(prefs(), eqEnabled, activePreset, bandLevels, bassStrength)
                    onEqualizerSettingsChanged()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    eqSubRef?.text = RellyEqualizerConfig.summaryLabel(prefs())
                }
            })
        }
        controlsGroup.addView(bassHeader)
        controlsGroup.addView(bassBarRef)

        masterSwitch.setOnCheckedChangeListener { _, checked ->
            if (isSyncing) return@setOnCheckedChangeListener
            eqEnabled = checked
            refreshEqUi()
            persistAndApply()
        }

        rootCol.addView(controlsGroup)
        refreshEqUi()

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(rootCol)
        }

        showM3ExpressiveDialog(
            activity = activity,
            t = t,
            dp = dp,
            title = "Ecualizador",
            contentView = scroll,
            neutralText = "Restablecer",
            onNeutral = {
                activePreset = RellyEqualizerConfig.PRESET_NORMAL
                val normalCurve = RellyEqualizerConfig.computePresetLevelsMb(activePreset, meta)
                for (i in bandLevels.indices) {
                    bandLevels[i] = normalCurve[i]
                }
                bassStrength = 0
                refreshEqUi()
                persistAndApply()
                Toast.makeText(activity, "Ecualizador restablecido", Toast.LENGTH_SHORT).show()
            },
            positiveText = "Listo",
            onPositive = { dlg ->
                eqSubRef?.text = RellyEqualizerConfig.summaryLabel(prefs())
                dlg.dismiss()
            }
        )
    }

    private fun mostrarCreadorTemaPersonalizado() {
        val t = theme()
        val primary = neutralPrimaryInk(t)
        val secondary = neutralSecondaryInk(t, 0.74f)

        var draftBg = savedCustomBgColor()
        var draftAccent = savedCustomAccentColor()
        var editingTarget = 0 // 0 = Fondo, 1 = Acento

        val curHsv = FloatArray(3)
        Color.colorToHSV(draftBg, curHsv)
        var hue = curHsv[0]
        var sat = curHsv[1]
        var value = curHsv[2]
        var isSyncingUi = false

        val rootCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Vista previa en vivo: fondo, ondas armónicas, mini contenedor, acento y texto estricto blanco/negro
        val previewView = object : View(activity) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val clipPath = Path()
            private val rect = RectF()
            private val cardRect = RectF()
            private val corner = dp(20).toFloat()

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat()
                val h = height.toFloat()
                if (w <= 0f || h <= 0f) return

                val previewTheme = buildCustomThemeColors(draftBg, draftAccent)
                rect.set(0f, 0f, w, h)
                clipPath.reset()
                clipPath.addRoundRect(rect, corner, corner, Path.Direction.CW)

                canvas.save()
                canvas.clipPath(clipPath)
                canvas.drawColor(previewTheme.bgBase)

                paint.shader = RadialGradient(
                    w * 0.24f, h * 0.55f, w * 0.65f,
                    intArrayOf(previewTheme.w1c1, previewTheme.w1c2, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(w * 0.24f, h * 0.55f, w * 0.65f, paint)

                paint.shader = RadialGradient(
                    w * 0.84f, h * 0.25f, w * 0.58f,
                    intArrayOf(previewTheme.w2c1, previewTheme.w2c2, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.50f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(w * 0.84f, h * 0.25f, w * 0.58f, paint)

                paint.shader = RadialGradient(
                    w * 0.66f, h * 0.90f, w * 0.45f,
                    intArrayOf(previewTheme.w3c, Color.TRANSPARENT),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(w * 0.66f, h * 0.90f, w * 0.45f, paint)
                paint.shader = null

                // Mini tarjeta interna semi-transparente respetando el % de opacidad actual
                val pad = dp(12).toFloat()
                cardRect.set(pad, pad, w - pad, h - pad)
                cardPaint.color = m3SurfaceContainer(previewTheme)
                canvas.drawRoundRect(cardRect, dp(14).toFloat(), dp(14).toFloat(), cardPaint)

                // Círculo de acento + mini barra de progreso
                val cx = pad + dp(24)
                val cy = h * 0.5f - dp(4)
                cardPaint.color = previewTheme.accent
                canvas.drawCircle(cx, cy, dp(13).toFloat(), cardPaint)
                cardPaint.color = previewTheme.bgBase
                canvas.drawCircle(cx, cy, dp(4).toFloat(), cardPaint)

                val ink = neutralPrimaryInk(previewTheme)
                textPaint.color = ink
                textPaint.textSize = 14f * resources.displayMetrics.scaledDensity
                textPaint.typeface = Typeface.DEFAULT_BOLD
                val textX = cx + dp(22)
                canvas.drawText("Vista previa en vivo", textX, cy - dp(2), textPaint)

                subPaint.color = neutralSecondaryInk(previewTheme, 0.80f)
                subPaint.textSize = 11.5f * resources.displayMetrics.scaledDensity
                val modeDesc = if (previewTheme.isDark) "Modo oscuro · texto blanco" else "Modo claro · texto negro"
                canvas.drawText(modeDesc, textX, cy + dp(14), subPaint)

                // Mini barra acento inferior
                val barY = h - pad - dp(10)
                val barStart = pad + dp(14)
                val barEnd = w - pad - dp(14)
                cardPaint.color = ColorUtils.setAlphaComponent(previewTheme.accentLight, 185)
                canvas.drawRoundRect(barStart, barY, barEnd, barY + dp(4), dp(2).toFloat(), dp(2).toFloat(), cardPaint)
                cardPaint.color = previewTheme.accent
                canvas.drawRoundRect(barStart, barY, barStart + (barEnd - barStart) * 0.62f, barY + dp(4), dp(2).toFloat(), dp(2).toFloat(), cardPaint)

                canvas.restore()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(108)
            ).apply { bottomMargin = dp(12) }
        }
        rootCol.addView(previewView)

        // Selector rápido entre Color 1 (Fondo) y Color 2 (Acento)
        val targetRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        fun makeTargetChip(label: String, addEndMargin: Boolean): Triple<LinearLayout, View, TextView> {
            val chip = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(9), dp(10), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (addEndMargin) marginEnd = dp(6)
                }
                attachElasticPressFeedback(0.95f)
            }
            val dot = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(7) }
            }
            val tv = TextView(activity).apply {
                text = label
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            chip.addView(dot)
            chip.addView(tv)
            return Triple(chip, dot, tv)
        }
        val (chipBg, dotBg, txtBgChip) = makeTargetChip("Color 1 · Fondo", addEndMargin = true)
        val (chipAccent, dotAccent, txtAccentChip) = makeTargetChip("Color 2 · Acento", addEndMargin = false)
        targetRow.addView(chipBg)
        targetRow.addView(chipAccent)
        rootCol.addView(targetRow)

        // Paleta rápida de swatches curados (2 filas de 7)
        val curatedSwatches = listOf(
            Color.parseColor("#101014"),
            Color.parseColor("#0F172A"),
            Color.parseColor("#0B1F17"),
            Color.parseColor("#2A0D18"),
            Color.parseColor("#1E1B2E"),
            Color.parseColor("#FFF7F8"),
            Color.parseColor("#F4F7FB"),
            Color.parseColor("#EFE5FD"),
            Color.parseColor("#D50000"),
            Color.parseColor("#FF5252"),
            Color.parseColor("#8E24AA"),
            Color.parseColor("#2E7D32"),
            Color.parseColor("#00ACC1"),
            Color.parseColor("#FB8C00")
        )
        val swatchViews = mutableListOf<Pair<Int, View>>()
        val swatchesWrapper = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        // Sliders HSV + campo hex
        val hueBar = SeekBar(activity).apply { max = 360 }
        val satBar = SeekBar(activity).apply { max = 100 }
        val valBar = SeekBar(activity).apply { max = 100 }
        val hueValTv = TextView(activity)
        val satValTv = TextView(activity)
        val valValTv = TextView(activity)
        val hexInput = EditText(activity).apply {
            hint = "#RRGGBB"
            setSingleLine(true)
            textSize = 13.5f
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(7))
            styleM3DialogEditText(this, t, dp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }

        fun activeColor(): Int = if (editingTarget == 0) draftBg else draftAccent

        fun refreshCreatorUi(syncText: Boolean = true) {
            isSyncingUi = true
            try {
                previewView.invalidate()

                val bgSelected = editingTarget == 0
                applyFrostedGlassSurface(
                    chipBg, t, dp, cornerDp = 16f,
                    fillColor = if (bgSelected) neutralInvertedBg(t) else m3ElevatedInnerFill(t, active = false)
                )
                txtBgChip.setTextColor(if (bgSelected) neutralInvertedInk(t) else primary)
                applyFrostedGlassSurface(
                    chipAccent, t, dp, cornerDp = 16f,
                    fillColor = if (!bgSelected) neutralInvertedBg(t) else m3ElevatedInnerFill(t, active = false)
                )
                txtAccentChip.setTextColor(if (!bgSelected) neutralInvertedInk(t) else primary)

                dotBg.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(draftBg)
                    setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(if (bgSelected) neutralInvertedInk(t) else primary, 150))
                }
                dotAccent.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(draftAccent)
                    setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(if (!bgSelected) neutralInvertedInk(t) else primary, 150))
                }

                val active = activeColor()
                swatchViews.forEach { (swColor, view) ->
                    val isSel = (swColor and 0xFFFFFF) == (active and 0xFFFFFF)
                    view.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(swColor)
                        setStroke(
                            if (isSel) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1),
                            if (isSel) primary else ColorUtils.setAlphaComponent(primary, 76)
                        )
                    }
                }

                val hInt = hue.toInt().coerceIn(0, 360)
                val sInt = (sat * 100f).toInt().coerceIn(0, 100)
                val vInt = (value * 100f).toInt().coerceIn(0, 100)
                if (hueBar.progress != hInt) hueBar.progress = hInt
                if (satBar.progress != sInt) satBar.progress = sInt
                if (valBar.progress != vInt) valBar.progress = vInt
                hueValTv.text = "${hInt}°"
                satValTv.text = "${sInt}%"
                valValTv.text = "${vInt}%"

                val pureHueColor = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
                val satPreview = Color.HSVToColor(floatArrayOf(hue, sat, 1f))
                satBar.progressTintList = ColorStateList.valueOf(pureHueColor)
                satBar.thumbTintList = ColorStateList.valueOf(active)
                valBar.progressTintList = ColorStateList.valueOf(satPreview)
                valBar.thumbTintList = ColorStateList.valueOf(active)
                hueBar.thumbTintList = ColorStateList.valueOf(pureHueColor)

                if (syncText) {
                    val formatted = formatHexColor(active)
                    if (hexInput.text?.toString() != formatted) {
                        hexInput.setText(formatted)
                        hexInput.setSelection(formatted.length)
                    }
                }
            } finally {
                isSyncingUi = false
            }
        }

        fun applyEditedColor(color: Int, syncText: Boolean = true) {
            if (editingTarget == 0) draftBg = color else draftAccent = color
            refreshCreatorUi(syncText)
        }

        fun switchEditingTarget(newTarget: Int) {
            editingTarget = newTarget
            val hsv = FloatArray(3)
            Color.colorToHSV(activeColor(), hsv)
            hue = hsv[0]
            sat = hsv[1]
            value = hsv[2]
            refreshCreatorUi(syncText = true)
        }

        chipBg.setOnClickListener { switchEditingTarget(0) }
        chipAccent.setOnClickListener { switchEditingTarget(1) }

        curatedSwatches.chunked(7).forEach { rowColors ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            rowColors.forEach { swColor ->
                val cell = LinearLayout(activity).apply {
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
                }
                val circle = View(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                    attachElasticPressFeedback(0.88f)
                    setOnClickListener {
                        val hsv = FloatArray(3)
                        Color.colorToHSV(swColor, hsv)
                        hue = hsv[0]
                        sat = hsv[1]
                        value = hsv[2]
                        applyEditedColor(swColor, syncText = true)
                    }
                }
                swatchViews.add(swColor to circle)
                cell.addView(circle)
                row.addView(cell)
            }
            swatchesWrapper.addView(row)
        }
        rootCol.addView(swatchesWrapper)

        // Barra arcoíris de matiz en Hue SeekBar con altura delgada de 5dp
        val hueSpectrum = intArrayOf(
            Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED
        )
        val hueTrack = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, hueSpectrum).apply {
            cornerRadius = dp(3).toFloat()
        }
        hueBar.progressDrawable = LayerDrawable(arrayOf(hueTrack)).apply {
            setLayerHeight(0, dp(5))
            setLayerGravity(0, Gravity.CENTER_VERTICAL)
        }
        hueBar.splitTrack = false
        hueBar.progressTintList = null
        satBar.progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 52))
        valBar.progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 52))

        fun addSliderRow(label: String, bar: SeekBar, valueTv: TextView) {
            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(2), dp(2), 0)
            }
            header.addView(TextView(activity).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(secondary)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            valueTv.apply {
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                fontFeatureSettings = "tnum"
                setTextColor(primary)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            header.addView(valueTv)
            rootCol.addView(header)
            rootCol.addView(bar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) })
        }

        addSliderRow("Matiz", hueBar, hueValTv)
        addSliderRow("Saturación", satBar, satValTv)
        addSliderRow("Brillo", valBar, valValTv)

        val hsvListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || isSyncingUi) return
                when (seekBar) {
                    hueBar -> hue = progress.toFloat().coerceIn(0f, 360f)
                    satBar -> sat = (progress / 100f).coerceIn(0f, 1f)
                    valBar -> value = (progress / 100f).coerceIn(0f, 1f)
                }
                val newColor = Color.HSVToColor(floatArrayOf(hue, sat, value))
                applyEditedColor(newColor, syncText = true)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }
        hueBar.setOnSeekBarChangeListener(hsvListener)
        satBar.setOnSeekBarChangeListener(hsvListener)
        valBar.setOnSeekBarChangeListener(hsvListener)

        rootCol.addView(TextView(activity).apply {
            text = "Código HEX exacto (opcional)"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(secondary)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            setPadding(dp(2), dp(4), dp(2), 0)
        })
        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isSyncingUi) return
                val raw = s?.toString()?.trim().orEmpty()
                val hex = if (raw.startsWith("#")) raw.substring(1) else raw
                if (hex.length == 6 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                    try {
                        val parsed = Color.parseColor("#$hex")
                        val hsv = FloatArray(3)
                        Color.colorToHSV(parsed, hsv)
                        hue = hsv[0]
                        sat = hsv[1]
                        value = hsv[2]
                        applyEditedColor(parsed, syncText = false)
                    } catch (_: Exception) {}
                }
            }
        })
        rootCol.addView(hexInput)

        refreshCreatorUi(syncText = true)

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(rootCol)
        }

        showM3ExpressiveDialog(
            activity = activity,
            t = t,
            dp = dp,
            title = "Tema personalizado",
            contentView = scroll,
            positiveText = "Guardar y aplicar",
            onPositive = { dlg ->
                prefs().edit()
                    .putInt(RellyAppearanceConfig.PREF_CUSTOM_BG_COLOR, draftBg)
                    .putInt(RellyAppearanceConfig.PREF_CUSTOM_ACCENT_COLOR, draftAccent)
                    .putString("APP_THEME", RellyAppearanceConfig.CUSTOM_THEME_PREF_KEY)
                    .apply()
                setDynamicThemeMode(DynamicThemeMode.OFF)
                setCustomThemeActive(true)
                stopLiveVideoTheme()
                val built = buildCustomThemeColors(draftBg, draftAccent)
                animateThemeTransition(built)
                themeSubLabelRef?.text = "Activo: ${currentThemeLabel()}"
                dlg.dismiss()
            },
            negativeText = "Cancelar"
        )
    }

    fun solicitarExencionBateria() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = activity.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(activity.packageName)) {
                try {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:${activity.packageName}")
                    }
                    activity.startActivity(intent)
                } catch (_: Exception) {}
            }
        }
    }

    fun handleEditCurrentTrackCoverClick() {
        val currentPath = getPlaylistActual().getOrNull(getCurrentIndex())
        if (currentPath == null || currentPath.startsWith("LIVE_STREAM|") || currentPath.startsWith("PENDING_YT|")) {
            Toast.makeText(activity, "Disponible para pistas locales descargadas", Toast.LENGTH_SHORT).show()
            return
        }
        val trackFile = File(currentPath)
        if (!trackFile.exists()) {
            Toast.makeText(activity, "No se encontró el archivo de la pista", Toast.LENGTH_SHORT).show()
            return
        }
        showCoverEditOptions(
            title = "Carátula de canción",
            type = CoverArtManager.TargetType.TRACK,
            key = trackFile.absolutePath,
            hasCustom = hasCustomTrackCover(trackFile.absolutePath)
        ) { bmp ->
            refreshIfCurrentTrackMatches(trackFile.absolutePath, bmp)
            notifyQueueDataSetChanged()
            refreshHomeRecommendationsOnly()
        }
    }

    fun showCoverEditOptions(
        title: String,
        type: CoverArtManager.TargetType,
        key: String,
        hasCustom: Boolean,
        onUpdated: (Bitmap?) -> Unit
    ) {
        val launchPicker = {
            coverArtManager().pendingEditRequest = CoverArtManager.EditRequest(
                type = type,
                key = key
            ) { bmp ->
                activity.runOnUiThread {
                    onUpdated(bmp)
                    Toast.makeText(activity, "Imagen actualizada", Toast.LENGTH_SHORT).show()
                }
            }
            launchCoverPicker()
        }

        if (!hasCustom) {
            launchPicker()
            return
        }

        val options = listOf("Elegir imagen de galería", "Restaurar imagen original")
        showM3ExpressiveItemsDialog(
            activity = activity,
            t = theme(),
            dp = dp,
            title = title,
            items = options
        ) { which ->
            if (which == 0) {
                launchPicker()
            } else {
                coverArtManager().resetCustomCover(type, key)
                onUpdated(null)
                Toast.makeText(activity, "Imagen restaurada", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun refreshIfCurrentTrackMatches(trackPath: String, customBitmap: Bitmap?) {
        val currentPath = getPlaylistActual().getOrNull(getCurrentIndex()) ?: return
        if (currentPath != trackPath) return
        val trackFile = File(trackPath)
        if (customBitmap != null) {
            setVinylBitmap(customBitmap)
            updateNowPlayingMeta(customBitmap)
            if (!isTvMode() && getDynamicThemeMode().isDynamic) {
                onRefreshDynamicTheme(customBitmap)
            }
        } else if (trackFile.exists()) {
            scope.launch(Dispatchers.IO) {
                val restored = coverArtManager().resolveTrackBitmap(trackFile, 600)
                withContext(Dispatchers.Main) {
                    if (getPlaylistActual().getOrNull(getCurrentIndex()) == trackPath) {
                        setVinylBitmap(restored)
                        updateNowPlayingMeta(restored)
                        if (!isTvMode() && getDynamicThemeMode().isDynamic) {
                            onRefreshDynamicTheme(restored)
                        }
                    }
                }
            }
        }
    }

    fun hasCustomTrackCover(trackPath: String): Boolean {
        return try {
            val hash = MessageDigest.getInstance("MD5")
                .digest(trackPath.toByteArray())
                .joinToString("") { "%02x".format(it) }
            File(getBaseMusicDirectory(), ".custom_covers/$hash.jpg").exists()
        } catch (_: Exception) {
            false
        }
    }

    fun hasCustomArtistCover(artistName: String): Boolean {
        val safe = artistName.lowercase().trim().replace(Regex("[^a-z0-9áéíóúñ_-]"), "_")
        return File(getBaseMusicDirectory(), ".artist_covers/$safe.jpg").exists()
    }
}

