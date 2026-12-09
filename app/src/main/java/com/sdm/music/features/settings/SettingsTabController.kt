package com.sdm.music

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Vistas de la pestaña Ajustes (MainActivity las asigna a sus propiedades lateinit). */
class SettingsViews(
    val root: LinearLayout,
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

    fun buildSettingsView(pageLayoutParams: ViewGroup.LayoutParams): SettingsViews {
        val root = LinearLayout(activity).apply { layoutParams = pageLayoutParams; orientation = LinearLayout.VERTICAL }
        val settingsScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        val settingsContent = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 140, 40, dp(96))
        }
        val txtSettingsHeader = TextView(activity).apply { text = "Ajustes del Sistema"; textSize = 22f; setPadding(0, 20, 0, 30); setTypeface(null, Typeface.BOLD) }
        val btnCambiarTema = Button(activity).apply { text = "Cambiar Tema Visual"; setOnClickListener { mostrarSelectorTemas() }; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 20) } }
        val txtHeaderPlayback = TextView(activity).apply { text = "Ajustes de Reproducción"; textSize = 22f; setPadding(0, 60, 0, 30); setTypeface(null, Typeface.BOLD) }
        val switchCrossfade = Switch(activity).apply {
            text = "Fundido Suave (Fade Out)"
            textSize = 16f
            isChecked = isCrossfadeEnabled()
            setPadding(40, 40, 40, 40)
            setOnCheckedChangeListener { _, checked ->
                onCrossfadeChanged(checked)
                prefs().edit().putBoolean("CROSSFADE", checked).apply()
            }
        }
        val btnSleepTimer = Button(activity).apply { text = "Temporizador de Apagado"; setOnClickListener { mostrarDialogoSleepTimer() }; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 20, 0, 20) } }

        val btnOpcionesDescarga = Button(activity).apply {
            text = "Opciones de descargas"
            setOnClickListener { mostrarDialogoOpcionesDescarga() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 10, 0, 20) }
        }

        settingsContent.addView(txtSettingsHeader); settingsContent.addView(btnCambiarTema); settingsContent.addView(txtHeaderPlayback); settingsContent.addView(switchCrossfade); settingsContent.addView(btnOpcionesDescarga); settingsContent.addView(btnSleepTimer)
        settingsScroll.addView(settingsContent)
        root.addView(settingsScroll)

        return SettingsViews(root, txtSettingsHeader, btnCambiarTema, switchCrossfade, btnOpcionesDescarga, btnSleepTimer)
    }

    fun mostrarDialogoSleepTimer() {
        val options = arrayOf("Desactivar", "15 minutos", "30 minutos", "45 minutos", "60 minutos")
        AlertDialog.Builder(activity).setTitle("Apagar música en...").setItems(options) { _, w ->
            handler.removeCallbacksAndMessages("SLEEP_TIMER")
            if (w == 0) { Toast.makeText(activity, "Temporizador desactivado", Toast.LENGTH_SHORT).show(); return@setItems }
            val mins = w * 15; handler.postDelayed({ if (isAudioPlaying()) pausePlayback(); Toast.makeText(activity, "Música apagada", Toast.LENGTH_LONG).show() }, "SLEEP_TIMER", (mins * 60 * 1000).toLong())
            Toast.makeText(activity, "La música se pausará en $mins minutos", Toast.LENGTH_SHORT).show()
        }.show()
    }

    fun mostrarSelectorTemas() {
        val dynamicOptions = arrayOf(DynamicThemeMode.DARK.displayName)
        val staticNames = THEMES.keys.toTypedArray()
        val allOptions = dynamicOptions + staticNames

        val currentMode = getDynamicThemeMode()
        val savedName = prefs().getString("APP_THEME", "Blanco con rojo") ?: "Blanco con rojo"
        val checkedIndex = when (currentMode) {
            DynamicThemeMode.DARK -> 0
            DynamicThemeMode.OFF -> {
                val idx = staticNames.indexOf(savedName)
                if (idx >= 0) dynamicOptions.size + idx else 1
            }
        }

        AlertDialog.Builder(activity)
            .setTitle("Tema Visual")
            .setSingleChoiceItems(allOptions, checkedIndex) { dialog, which ->
                if (which == 0) {
                    setDynamicThemeMode(DynamicThemeMode.DARK)
                    prefs().edit().putString("APP_THEME", DynamicThemeMode.DARK.prefKey).apply()
                    onDynamicThemeEnabled()
                } else {
                    val selectedName = allOptions[which]
                    setDynamicThemeMode(DynamicThemeMode.OFF)
                    prefs().edit().putString("APP_THEME", selectedName).apply()
                    stopLiveVideoTheme()
                    animateThemeTransition(THEMES[selectedName] ?: THEMES["Blanco con rojo"]!!)
                }
                dialog.dismiss()
            }
            .setNegativeButton("Cancelar", null)
            .show()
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

        val options = arrayOf("Elegir imagen de galería", "Restaurar imagen original")
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setItems(options) { _, which ->
                if (which == 0) {
                    launchPicker()
                } else {
                    coverArtManager().resetCustomCover(type, key)
                    onUpdated(null)
                    Toast.makeText(activity, "Imagen restaurada", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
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
