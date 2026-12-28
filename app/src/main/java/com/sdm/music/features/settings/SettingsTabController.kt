package com.sdm.music

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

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
    // Otros diálogos
    private val mostrarDialogoOpcionesDescarga: () -> Unit
) {

    private var txtSettingsHeaderRef: TextView? = null
    private var txtPlaybackHeaderRef: TextView? = null
    private var btnCambiarTemaRef: Button? = null
    private var themeSubLabelRef: TextView? = null
    private var themeCardRef: LinearLayout? = null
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

    private fun currentThemeLabel(): String {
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
            text = "APARIENCIA Y SISTEMA"
            textSize = 11.5f
            letterSpacing = 0.11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(8), dp(4), dp(10))
        }
        txtSettingsHeaderRef = txtSettingsHeader

        // Tarjeta agrupada 1: Apariencia (item único con esquinas de 24dp)
        val themeCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) }
            attachElasticPressFeedback(0.98f)
            setOnClickListener { mostrarSelectorTemas() }
        }
        themeCardRef = themeCard

        val btnCambiarTema = Button(activity).apply {
            text = "Tema Visual"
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

        val txtHeaderPlayback = TextView(activity).apply {
            text = "REPRODUCCIÓN Y DESCARGAS"
            textSize = 11.5f
            letterSpacing = 0.11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(4), dp(4), dp(10))
        }
        txtPlaybackHeaderRef = txtHeaderPlayback

        // Bloque agrupado 2 (3 ítems segmentados: 22dp / 8dp / 22dp)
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
        settingsContent.addView(txtHeaderPlayback)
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

        themeCardRef?.let { card ->
            applyM3SegmentedBackground(card, 0, 1, t, dp, isActive = false, outerDp = 24, innerDp = 8)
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

        val groupRows = listOfNotNull(switchRowRef, downloadsRowRef, sleepRowRef)
        groupRows.forEachIndexed { idx, row ->
            applyM3SegmentedBackground(row, idx, groupRows.size, t, dp, isActive = false, outerDp = 22, innerDp = 8)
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
        val dynamicOptions = arrayOf(
            DynamicThemeMode.DARK.displayName,
            DynamicThemeMode.LIGHT.displayName
        )
        val staticNames = THEMES.keys.toTypedArray()
        val allOptions = (dynamicOptions + staticNames).toList()

        val currentMode = getDynamicThemeMode()
        val savedName = prefs().getString("APP_THEME", "Blanco con rojo") ?: "Blanco con rojo"
        val checkedIndex = when (currentMode) {
            DynamicThemeMode.DARK -> 0
            DynamicThemeMode.LIGHT -> 1
            DynamicThemeMode.OFF -> {
                val idx = staticNames.indexOf(savedName)
                if (idx >= 0) dynamicOptions.size + idx else 2
            }
        }

        showM3ExpressiveItemsDialog(
            activity = activity,
            t = theme(),
            dp = dp,
            title = "Tema Visual",
            items = allOptions,
            checkedIndex = checkedIndex
        ) { which ->
            when (which) {
                0 -> {
                    setDynamicThemeMode(DynamicThemeMode.DARK)
                    prefs().edit().putString("APP_THEME", DynamicThemeMode.DARK.prefKey).apply()
                    onDynamicThemeEnabled()
                }
                1 -> {
                    setDynamicThemeMode(DynamicThemeMode.LIGHT)
                    prefs().edit().putString("APP_THEME", DynamicThemeMode.LIGHT.prefKey).apply()
                    onDynamicThemeEnabled()
                }
                else -> {
                    val selectedName = allOptions[which]
                    setDynamicThemeMode(DynamicThemeMode.OFF)
                    prefs().edit().putString("APP_THEME", selectedName).apply()
                    stopLiveVideoTheme()
                    animateThemeTransition(THEMES[selectedName] ?: THEMES["Blanco con rojo"]!!)
                }
            }
            themeSubLabelRef?.text = "Activo: ${currentThemeLabel()}"
        }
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

