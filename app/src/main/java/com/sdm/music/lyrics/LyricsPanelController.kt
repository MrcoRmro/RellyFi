package com.sdm.music

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Controlador del panel de letras. `ctx` debe ser la Activity (se usa para AlertDialog).
 * Las vistas se piden con lambdas porque en MainActivity son lateinit.
 */
class LyricsPanelController(
    private val ctx: Context,
    private val scope: LifecycleCoroutineScope,
    private val lyricsLinesContainer: () -> LinearLayout?,
    private val lyricsScrollView: () -> ScrollView?,
    private val txtLyricsHeader: () -> TextView?,
    private val txtTvSubtitle: () -> TextView?,
    private val currentSongPath: () -> String?,
    private val currentTitle: () -> String,
    private val positionMs: () -> Int,
    private val seekTo: (Int) -> Unit,
    private val onSeekUi: (Int) -> Unit,
    private val seekVideo: (Int) -> Unit,
    private val theme: () -> ThemeColors,
    private val isTvMode: () -> Boolean,
    private val isVideoPrepared: () -> Boolean,
    private val isTvLyricsEnabled: () -> Boolean
) {
    var currentLyrics: List<LyricLine> = emptyList()
    var activeLyricIndex: Int = -1
    var currentLyricOffsetMs: Long = 0L
    private var lyricsFetchJob: Job? = null

    fun loadLyricsForTrack(songPath: String, displayTitle: String, forceRefresh: Boolean = false) {
        lyricsFetchJob?.cancel()
        currentLyrics = emptyList()
        activeLyricIndex = -1
        renderLyricsLines(emptyList(), statusMessage = "Buscando letra sincronizada...")
        updateTvSubtitleVisibility()

        lyricsFetchJob = scope.launch(Dispatchers.IO) {
            val savedOffset = LrcManager.getOffsetMs(ctx, songPath, displayTitle)
            val lines = LrcManager.fetchOrLoadLyrics(ctx, songPath, displayTitle, forceRefresh)
            withContext(Dispatchers.Main) {
                if (currentSongPath() != songPath) return@withContext
                currentLyricOffsetMs = savedOffset
                currentLyrics = lines
                activeLyricIndex = -1
                if (lines.isEmpty()) {
                    renderLyricsLines(emptyList(), statusMessage = "No existe la letra actualmente")
                } else {
                    renderLyricsLines(lines, statusMessage = null)
                    updateLyricsForPosition(positionMs())
                }
                updateTvSubtitleVisibility()
            }
        }
    }

    fun promptSetYoutubeLinkForLyrics() {
        val songPath = currentSongPath() ?: return
        val title = currentTitle()
        val input = EditText(ctx).apply {
            hint = "https://www.youtube.com/watch?v=..."
            setText(LrcManager.resolveVideoUrlForSong(ctx, songPath, title) ?: "")
            setSelection(text.length)
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
            addView(input)
        }
        AlertDialog.Builder(ctx)
            .setTitle("Enlace de YouTube para letra karaoke")
            .setMessage("Pega el link del video para extraer sus subtítulos sincronizados:")
            .setView(box)
            .setPositiveButton("Obtener letra") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) {
                    LrcManager.saveVideoSourceForSong(ctx, songPath, title, url)
                    loadLyricsForTrack(songPath, title, forceRefresh = true)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun adjustLyricOffset(deltaMs: Long) {
        val songPath = currentSongPath() ?: return
        val title = currentTitle()
        currentLyricOffsetMs = (currentLyricOffsetMs + deltaMs).coerceIn(-15_000L, 15_000L)
        LrcManager.setOffsetMs(ctx, songPath, title, currentLyricOffsetMs)
        val secStr = String.format("%+.1fs", currentLyricOffsetMs / 1000.0)
        txtLyricsHeader()?.text = if (currentLyricOffsetMs == 0L) "LETRA KARAOKE" else "LETRA ($secStr)"
        val pos = positionMs().toLong() + currentLyricOffsetMs
        activeLyricIndex = LrcManager.findActiveLineIndex(currentLyrics, pos)
        refreshLyricsHighlight(forceScroll = true, currentPosMs = pos)
        updateTvSubtitleVisibility()
        Toast.makeText(ctx, "Ajuste de letra: $secStr", Toast.LENGTH_SHORT).show()
    }

    fun openLyricsStudioDialog() {
        val songPath = currentSongPath() ?: return
        val title = currentTitle()

        val searchInput = EditText(ctx).apply {
            hint = "Buscar letra (Artista - Canción)"
            setText(title.replace("_", " "))
        }
        val editorInput = EditText(ctx).apply {
            hint = "Pega o edita líneas [mm:ss.xx] letra..."
            minLines = 6
            maxLines = 12
            gravity = Gravity.TOP or Gravity.START
            setText(
                if (currentLyrics.isNotEmpty()) LrcManager.toLrcText(currentLyrics)
                else ""
            )
        }
        val btnStampNow = Button(ctx).apply {
            text = "Insertar tiempo actual en la letra"
            isAllCaps = false
            setOnClickListener {
                val nowMs = (positionMs().toLong() + currentLyricOffsetMs).coerceAtLeast(0L)
                val mins = nowMs / 60_000L
                val secs = (nowMs % 60_000L) / 1000L
                val centis = (nowMs % 1000L) / 10L
                val stamp = String.format("[%02d:%02d.%02d] ", mins, secs, centis)
                val start = editorInput.selectionStart.coerceIn(0, editorInput.text.length)
                editorInput.text.insert(start, stamp)
            }
        }
        val btnSearchOnline = Button(ctx).apply {
            text = "Buscar letra sincronizada"
            isAllCaps = false
            setOnClickListener {
                val query = searchInput.text.toString().trim()
                if (query.isEmpty()) return@setOnClickListener
                Toast.makeText(ctx, "Buscando letra...", Toast.LENGTH_SHORT).show()
                scope.launch(Dispatchers.IO) {
                    val found = LrcManager.searchSyncedLyricsByQuery(ctx, songPath, title, query)
                    withContext(Dispatchers.Main) {
                        if (found.isNotEmpty()) {
                            editorInput.setText(LrcManager.toLrcText(found))
                            currentLyrics = found
                            activeLyricIndex = -1
                            renderLyricsLines(found, null)
                            Toast.makeText(ctx, "Letra sincronizada cargada (${found.size} líneas)", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(ctx, "No se encontró letra sincronizada", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 24, 44, 12)
            addView(searchInput)
            addView(btnSearchOnline)
            addView(btnStampNow)
            addView(editorInput)
        }

        AlertDialog.Builder(ctx)
            .setTitle("Estudio de Letras Sincronizadas")
            .setView(container)
            .setPositiveButton("Guardar letra") { _, _ ->
                val raw = editorInput.text.toString()
                if (raw.isNotBlank()) {
                    val parsed = LrcManager.saveCustomLrcForTrack(ctx, songPath, title, raw)
                    currentLyrics = parsed
                    activeLyricIndex = -1
                    renderLyricsLines(parsed, null)
                    val pos = positionMs().toLong() + currentLyricOffsetMs
                    updateLyricsForPosition(pos.toInt())
                    Toast.makeText(ctx, "Letra guardada", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Link YouTube") { _, _ ->
                promptSetYoutubeLinkForLyrics()
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    fun seekToLyricLine(index: Int, line: LyricLine) {
        if (line.timeMs < 0L) {
            Toast.makeText(ctx, "Esta línea no tiene marca de tiempo", Toast.LENGTH_SHORT).show()
            return
        }
        val targetMs = (line.timeMs - currentLyricOffsetMs).toInt().coerceAtLeast(0)
        try {
            seekTo(targetMs)
        } catch (_: Exception) {}

        if (isTvMode() && isVideoPrepared()) {
            seekVideo(targetMs)
        }

        try {
            onSeekUi(targetMs)
        } catch (_: Exception) {}

        activeLyricIndex = index
        refreshLyricsHighlight(forceScroll = true, currentPosMs = targetMs.toLong())
        updateTvSubtitleVisibility()
    }

    fun renderLyricsLines(lines: List<LyricLine>, statusMessage: String?) {
        val container = lyricsLinesContainer() ?: return
        val t = theme()
        container.removeAllViews()
        if (lines.isEmpty()) {
            val tvEmpty = TextView(ctx).apply {
                text = "No existe la letra actualmente"
                textSize = 12.5f
                alpha = 0.78f
                gravity = Gravity.CENTER
                setPadding(16, 32, 16, 32)
                applyContrastingText(t.isDark)
                setOnClickListener { promptSetYoutubeLinkForLyrics() }
            }
            container.addView(tvEmpty)
            return
        }

        lines.forEachIndexed { idx, line ->
            val row = KaraokeLineView(ctx).apply {
                txtTime.text = LrcManager.formatTimestamp(line.timeMs)
                txtLyric.text = line.text
                txtTime.applyContrastingText(t.isDark)
                txtLyric.applyContrastingText(t.isDark)
                sweepColor = ColorUtils.setAlphaComponent(t.accent, 155)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(4, 5, 4, 5) }
                setOnClickListener {
                    seekToLyricLine(idx, line)
                }
            }
            container.addView(row)
        }
    }

    fun updateLyricsForPosition(positionMs: Int) {
        if (currentLyrics.isEmpty()) return
        val container = lyricsLinesContainer() ?: return
        val posLong = (positionMs.toLong() + currentLyricOffsetMs).coerceAtLeast(0L)
        val newIdx = LrcManager.findActiveLineIndex(currentLyrics, posLong)
        if (newIdx != activeLyricIndex) {
            activeLyricIndex = newIdx
            refreshLyricsHighlight(forceScroll = true, currentPosMs = posLong)
            updateTvSubtitleVisibility()
        } else if (newIdx in 0 until container.childCount) {
            val row = container.getChildAt(newIdx) as? KaraokeLineView ?: return
            val line = currentLyrics[newIdx]
            val span = (line.endTimeMs - line.timeMs).coerceAtLeast(500L)
            row.progressRatio = ((posLong - line.timeMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        }
    }

    fun refreshLyricsHighlight(forceScroll: Boolean, currentPosMs: Long = positionMs().toLong()) {
        val container = lyricsLinesContainer() ?: return
        if (currentLyrics.isEmpty()) return
        val t = theme()
        val count = container.childCount

        for (i in 0 until count) {
            val row = container.getChildAt(i) as? KaraokeLineView ?: continue
            val line = currentLyrics.getOrNull(i) ?: continue
            val isCurrent = (i == activeLyricIndex)

            row.isCurrentLine = isCurrent
            row.sweepColor = ColorUtils.setAlphaComponent(t.accent, 165)

            if (isCurrent) {
                val span = (line.endTimeMs - line.timeMs).coerceAtLeast(500L)
                row.progressRatio = ((currentPosMs - line.timeMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)

                row.txtTime.setTextColor(Color.WHITE)
                row.txtTime.alpha = 0.95f
                row.txtLyric.textSize = 17f
                row.txtLyric.typeface = Typeface.DEFAULT_BOLD
                row.txtLyric.alpha = 1.0f
                row.txtLyric.setTextColor(Color.WHITE)
                row.txtLyric.setShadowLayer(8f, 0f, 0f, Color.BLACK)
                row.animate().scaleX(1.02f).scaleY(1.02f).setDuration(120L).start()
            } else {
                row.progressRatio = 0f
                row.txtLyric.textSize = 14f
                row.txtLyric.typeface = Typeface.DEFAULT
                row.txtLyric.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                row.scaleX = 1.0f
                row.scaleY = 1.0f

                val rowAlpha = when {
                    activeLyricIndex < 0 -> 0.85f
                    i < activeLyricIndex -> 0.42f
                    else -> 0.72f
                }
                row.txtTime.alpha = rowAlpha * 0.8f
                row.txtLyric.alpha = rowAlpha
                row.txtTime.applyContrastingText(t.isDark)
                row.txtLyric.applyContrastingText(t.isDark)
            }
        }
        if (forceScroll && activeLyricIndex in 0 until count) {
            val scroll = lyricsScrollView() ?: return
            val targetView = container.getChildAt(activeLyricIndex)
            scroll.post {
                val targetY = (targetView.top - (scroll.height / 2) + (targetView.height / 2)).coerceAtLeast(0)
                scroll.smoothScrollTo(0, targetY)
            }
        }
    }

    fun updateTvSubtitleVisibility() {
        val tv = txtTvSubtitle() ?: return
        val currentText = if (activeLyricIndex in currentLyrics.indices) currentLyrics[activeLyricIndex].text else ""
        if (isTvMode() && isTvLyricsEnabled() && currentText.isNotBlank()) {
            tv.text = currentText
            tv.visibility = View.VISIBLE
        } else {
            tv.visibility = View.GONE
        }
    }

    fun cancel() {
        lyricsFetchJob?.cancel()
    }
}
