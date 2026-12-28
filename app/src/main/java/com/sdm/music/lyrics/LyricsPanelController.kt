package com.sdm.music

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Controlador completo de letras sincronizadas a 60 fps, tap-to-seek, ajuste de desfase,
 * selector manual (LRCLIB), detección de pausas instrumentales y scroll inteligente.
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
    private val isTvLyricsEnabled: () -> Boolean,
    private val audioDurationMs: () -> Int = { 0 },
    private val isSheetExpanded: () -> Boolean = { true },
    private val isPlaying: () -> Boolean = { false },
    private val txtLyricsSourceBadge: () -> TextView? = { null },
    private val btnOffsetReset: () -> TextView? = { null },
    private val btnResyncPill: () -> TextView? = { null }
) {
    var currentLyrics: List<LyricLine> = emptyList()
    var currentDocument: LyricsDocument? = null
    var activeLyricIndex: Int = -1
    var currentLyricOffsetMs: Long = 0L

    private var lyricsFetchJob: Job? = null
    private var lastLoadedTrackKey: String? = null
    private var isUserScrollingManually: Boolean = false
    private var lastManualTouchAtMs: Long = 0L
    private var suppressScrollDetectionUntilMs: Long = 0L
    private var isSyncLoopRunning: Boolean = false

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val resyncTimeoutRunnable = Runnable {
        if (isUserScrollingManually) {
            resumeAutoSync()
        }
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isSyncLoopRunning) return
            if (isPlaying() && isSheetExpanded() && LrcManager.hasSyncedTimestamps(currentLyrics)) {
                updateLyricsForPosition(positionMs())
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                isSyncLoopRunning = false
            }
        }
    }

    private fun dp(value: Int): Int = (value * ctx.resources.displayMetrics.density).toInt()

    fun attachScrollInteraction(scrollView: ScrollView) {
        scrollView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            val now = System.currentTimeMillis()
            if (now >= suppressScrollDetectionUntilMs &&
                scrollY != oldScrollY &&
                (now - lastManualTouchAtMs) < 1_600L &&
                LrcManager.hasSyncedTimestamps(currentLyrics)
            ) {
                enterManualScrollMode()
            }
        }
    }

    fun noteManualDragTouch(actionMasked: Int) {
        when (actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (LrcManager.hasSyncedTimestamps(currentLyrics)) {
                    lastManualTouchAtMs = System.currentTimeMillis()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isUserScrollingManually) {
                    scheduleAutoResyncTimeout()
                }
            }
        }
    }

    private fun enterManualScrollMode() {
        if (!isUserScrollingManually) {
            isUserScrollingManually = true
            btnResyncPill()?.let { pill ->
                pill.visibility = View.VISIBLE
                pill.alpha = 0f
                pill.animate().alpha(1f).setDuration(150L).start()
            }
        }
        scheduleAutoResyncTimeout()
    }

    private fun scheduleAutoResyncTimeout() {
        handler.removeCallbacks(resyncTimeoutRunnable)
        handler.postDelayed(resyncTimeoutRunnable, 8_500L)
    }

    fun resumeAutoSync() {
        handler.removeCallbacks(resyncTimeoutRunnable)
        isUserScrollingManually = false
        lastManualTouchAtMs = 0L
        suppressScrollDetectionUntilMs = System.currentTimeMillis() + 600L
        btnResyncPill()?.let { pill ->
            if (pill.visibility == View.VISIBLE) {
                pill.animate().alpha(0f).setDuration(130L).withEndAction {
                    if (!isUserScrollingManually) pill.visibility = View.GONE
                }.start()
            }
        }
        if (activeLyricIndex >= 0) {
            val posLong = (positionMs().toLong() + currentLyricOffsetMs).coerceAtLeast(0L)
            refreshLyricsHighlight(forceScroll = true, currentPosMs = posLong)
        }
    }

    fun updateSyncLoopState() {
        val shouldRun = isPlaying() && isSheetExpanded() && LrcManager.hasSyncedTimestamps(currentLyrics)
        if (shouldRun && !isSyncLoopRunning) {
            isSyncLoopRunning = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        } else if (!shouldRun && isSyncLoopRunning) {
            isSyncLoopRunning = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
    }

    fun loadLyricsForTrack(songPath: String, displayTitle: String, forceRefresh: Boolean = false) {
        lyricsFetchJob?.cancel()
        handler.removeCallbacks(resyncTimeoutRunnable)
        isUserScrollingManually = false
        btnResyncPill()?.visibility = View.GONE

        val reqKey = "$songPath|$displayTitle"
        lastLoadedTrackKey = reqKey
        currentLyrics = emptyList()
        currentDocument = null
        activeLyricIndex = -1
        currentLyricOffsetMs = LrcManager.getOffsetMs(ctx, songPath, displayTitle)
        updateHeaderLabels()
        renderLyricsLines(emptyList(), statusMessage = "Buscando letra...")
        updateTvSubtitleVisibility()
        updateSyncLoopState()

        val durSec = (audioDurationMs() / 1000).coerceAtLeast(0)
        lyricsFetchJob = scope.launch(Dispatchers.IO) {
            if (forceRefresh) LyricsRepository.invalidateCache(songPath)
            val doc = LyricsRepository.resolveLyricsForTrack(
                context = ctx,
                songPath = songPath,
                displayTitle = displayTitle,
                durationHintSec = durSec,
                forceRefresh = forceRefresh
            )
            withContext(Dispatchers.Main) {
                if (currentSongPath() != songPath && lastLoadedTrackKey != reqKey) return@withContext
                currentDocument = doc
                currentLyrics = doc?.lines.orEmpty()
                currentLyricOffsetMs = doc?.offsetMs ?: LrcManager.getOffsetMs(ctx, songPath, displayTitle)
                activeLyricIndex = -1
                updateHeaderLabels()

                if (currentLyrics.isEmpty()) {
                    renderLyricsLines(emptyList(), statusMessage = "Sin letra disponible · Toca Cambiar o + link")
                } else {
                    renderLyricsLines(currentLyrics, statusMessage = null)
                    updateLyricsForPosition(positionMs())
                    if (LrcManager.hasSyncedTimestamps(currentLyrics)) {
                        refreshLyricsHighlight(forceScroll = true, currentPosMs = (positionMs().toLong() + currentLyricOffsetMs).coerceAtLeast(0L))
                    }
                }
                updateTvSubtitleVisibility()
                updateSyncLoopState()
            }
        }
    }

    fun updateHeaderLabels() {
        val doc = currentDocument
        val t = theme()
        val isSynced = LrcManager.hasSyncedTimestamps(currentLyrics)
        txtLyricsHeader()?.text = when {
            doc == null && currentLyrics.isEmpty() -> "LETRA"
            isSynced -> "LETRA · Sincronizada"
            currentLyrics.isNotEmpty() -> "LETRA · Plana"
            else -> "LETRA"
        }
        txtLyricsSourceBadge()?.text = doc?.source?.badge.orEmpty()
        btnOffsetReset()?.apply {
            val hasOffset = currentLyricOffsetMs != 0L
            val secStr = if (!hasOffset) "0s" else String.format("↺ %+.1fs", currentLyricOffsetMs / 1000.0)
            text = secStr
            (background as? FrostedGlassDrawable)?.apply {
                setColor(m3ChipBg(t, active = hasOffset))
                setStroke(0, Color.TRANSPARENT)
            }
            setTextColor(if (hasOffset) neutralInvertedInk(t) else neutralPrimaryInk(t))
        }
    }

    fun adjustLyricOffset(deltaMs: Long) {
        val songPath = currentSongPath() ?: return
        val title = currentTitle()
        val next = (currentLyricOffsetMs + deltaMs).coerceIn(-20_000L, 20_000L)
        applyOffsetChange(songPath, title, next)
    }

    fun resetLyricOffset() {
        val songPath = currentSongPath() ?: return
        val title = currentTitle()
        applyOffsetChange(songPath, title, 0L)
    }

    private fun applyOffsetChange(songPath: String, title: String, newOffsetMs: Long) {
        currentLyricOffsetMs = newOffsetMs
        currentDocument = currentDocument?.copy(offsetMs = newOffsetMs)
        scope.launch(Dispatchers.IO) {
            LrcManager.setOffsetMs(ctx, songPath, title, newOffsetMs)
            LyricsRepository.invalidateCache(songPath)
        }
        updateHeaderLabels()
        val pos = (positionMs().toLong() + currentLyricOffsetMs).coerceAtLeast(0L)
        activeLyricIndex = LrcManager.findActiveLineIndex(currentLyrics, pos)
        refreshLyricsHighlight(forceScroll = !isUserScrollingManually, currentPosMs = pos)
        updateTvSubtitleVisibility()
        val secStr = if (newOffsetMs == 0L) "0.0s" else String.format("%+.1fs", newOffsetMs / 1000.0)
        Toast.makeText(ctx, "Desfase: $secStr", Toast.LENGTH_SHORT).show()
    }

    fun copyFullLyricsToClipboard() {
        val text = currentLyrics
            .filter { !it.isInstrumental && it.text.isNotBlank() }
            .joinToString("\n") { it.text }
        if (text.isBlank()) {
            Toast.makeText(ctx, "No hay letra para copiar", Toast.LENGTH_SHORT).show()
            return
        }
        copyTextToClipboard("Letra", text)
        Toast.makeText(ctx, "Letra completa copiada", Toast.LENGTH_SHORT).show()
    }

    private fun copyTextToClipboard(label: String, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun showLineLongPressMenu(line: LyricLine) {
        if (line.isInstrumental || line.text.isBlank()) return
        val act = ctx as? Activity ?: return
        val t = theme()
        showM3ExpressiveItemsDialog(
            activity = act,
            t = t,
            dp = ::dp,
            title = line.text,
            items = listOf(
                "Copiar este verso",
                "Copiar letra completa",
                "Cambiar letra"
            ),
            negativeText = "Cerrar"
        ) { idx ->
            when (idx) {
                0 -> {
                    copyTextToClipboard("Verso", line.text)
                    Toast.makeText(ctx, "Verso copiado", Toast.LENGTH_SHORT).show()
                }
                1 -> copyFullLyricsToClipboard()
                2 -> openManualLyricsSelectorDialog()
            }
        }
    }

    /** Buscador y selector manual de candidatos LRCLIB ("Cambiar letra") en diálogo mate opaco. */
    fun openManualLyricsSelectorDialog() {
        val songPath = currentSongPath() ?: return
        val titleRaw = currentTitle()
        val act = ctx as? Activity ?: return
        val t = theme()

        val refTitle = LrcManager.resolveReferenceTitle(ctx, songPath, titleRaw)
        val (initArtist, initTrack) = LrcManager.normalizeMetadata(refTitle, "")

        val edtTrack = EditText(ctx).apply {
            hint = "Nombre de la canción"
            setText(initTrack.ifBlank { refTitle })
            setSelection(text.length)
            styleM3DialogEditText(this, t, ::dp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val edtArtist = EditText(ctx).apply {
            hint = "Artista (opcional)"
            setText(initArtist)
            setSelection(text.length)
            styleM3DialogEditText(this, t, ::dp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val txtStatus = TextView(ctx).apply {
            text = "Buscando versiones en LRCLIB..."
            textSize = 12f
            setTextColor(neutralSecondaryInk(t, 0.74f))
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            setPadding(dp(4), dp(4), dp(4), dp(6))
        }
        val resultsList = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        val resultsScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(230)
            ).apply { topMargin = dp(6) }
            addView(resultsList)
        }

        lateinit var dialogRef: androidx.appcompat.app.AlertDialog
        var searchJob: Job? = null

        fun runCandidateSearch() {
            val qTrack = edtTrack.text.toString().trim()
            val qArtist = edtArtist.text.toString().trim()
            if (qTrack.isBlank() && qArtist.isBlank()) return
            searchJob?.cancel()
            resultsList.removeAllViews()
            txtStatus.text = "Buscando en LRCLIB..."
            val durSec = (audioDurationMs() / 1000).coerceAtLeast(0)

            searchJob = scope.launch(Dispatchers.IO) {
                val cands = LrclibClient.searchManualCandidates(qTrack, qArtist, durSec)
                withContext(Dispatchers.Main) {
                    resultsList.removeAllViews()
                    if (cands.isEmpty()) {
                        txtStatus.text = "No se encontraron resultados. Prueba editando el título o artista."
                        return@withContext
                    }
                    txtStatus.text = "${cands.size} resultados — toca uno para aplicarlo y guardar .lrc:"
                    val primaryInk = neutralPrimaryInk(t)
                    val secondaryInk = neutralSecondaryInk(t, 0.72f)
                    val shown = cands.take(20)
                    shown.forEachIndexed { idx, cand ->
                        val row = LinearLayout(ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { if (idx < shown.lastIndex) bottomMargin = dp(3) }
                            attachElasticPressFeedback(0.97f)
                        }
                        applyM3SegmentedBackground(row, idx, shown.size, t, ::dp, isActive = false, outerDp = 18, innerDp = 8, onElevatedSurface = true)

                        val textCol = LinearLayout(ctx).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = dp(8)
                            }
                        }
                        val tvTitle = TextView(ctx).apply {
                            text = "${cand.trackName} — ${cand.artistName}".trim(' ', '—')
                            textSize = 13.5f
                            typeface = Typeface.DEFAULT_BOLD
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setTextColor(primaryInk)
                            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                        }
                        val durLabel = if (cand.durationSec > 0) LrcManager.formatTimestamp(cand.durationSec * 1000L) else "--:--"
                        val albumLabel = cand.albumName.ifBlank { "Sencillo" }
                        val tvMeta = TextView(ctx).apply {
                            text = "$albumLabel · $durLabel"
                            textSize = 11.5f
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setTextColor(secondaryInk)
                            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                        }
                        textCol.addView(tvTitle)
                        textCol.addView(tvMeta)

                        val badge = TextView(ctx).apply {
                            text = if (cand.isSynced) "Sincronizada" else "Plana"
                            textSize = 10.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(dp(9), dp(4), dp(9), dp(4))
                            applyFrostedGlassSurface(
                                view = this,
                                t = t,
                                dp = ::dp,
                                cornerDp = 12f,
                                fillColor = if (cand.isSynced) neutralInvertedBg(t) else m3ChipBg(t, active = false)
                            )
                            setTextColor(if (cand.isSynced) neutralInvertedInk(t) else primaryInk)
                            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                        }

                        row.addView(textCol)
                        row.addView(badge)
                        row.setOnClickListener {
                            val chosenRaw = if (cand.isSynced) cand.syncedLyrics else cand.plainLyrics
                            scope.launch(Dispatchers.IO) {
                                LyricsRepository.invalidateCache(songPath)
                                val savedDoc = LrcManager.saveCustomLrcForTrack(
                                    context = ctx,
                                    songPath = songPath,
                                    displayTitle = cand.trackName.ifBlank { titleRaw },
                                    rawContent = chosenRaw,
                                    artistHint = cand.artistName,
                                    source = LyricsSource.LRCLIB
                                )
                                withContext(Dispatchers.Main) {
                                    currentDocument = savedDoc
                                    currentLyrics = savedDoc.lines
                                    currentLyricOffsetMs = savedDoc.offsetMs
                                    activeLyricIndex = -1
                                    isUserScrollingManually = false
                                    btnResyncPill()?.visibility = View.GONE
                                    updateHeaderLabels()
                                    renderLyricsLines(currentLyrics, statusMessage = null)
                                    updateLyricsForPosition(positionMs())
                                    if (LrcManager.hasSyncedTimestamps(currentLyrics)) {
                                        refreshLyricsHighlight(forceScroll = true, currentPosMs = (positionMs().toLong() + currentLyricOffsetMs).coerceAtLeast(0L))
                                    }
                                    updateTvSubtitleVisibility()
                                    updateSyncLoopState()
                                    Toast.makeText(ctx, "Letra guardada (.lrc)", Toast.LENGTH_SHORT).show()
                                    dialogRef.dismiss()
                                }
                            }
                        }
                        resultsList.addView(row)
                    }
                }
            }
        }

        val btnSearch = createM3DialogActionButton(ctx, "Buscar versiones", t, ::dp, isPrimary = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { runCandidateSearch() }
        }

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(edtTrack)
            addView(edtArtist)
            addView(btnSearch)
            addView(txtStatus)
            addView(resultsScroll)
        }

        dialogRef = showM3ExpressiveDialog(
            activity = act,
            t = t,
            dp = ::dp,
            title = "Cambiar letra",
            contentView = container,
            neutralText = "Estudio .lrc",
            onNeutral = { dlg ->
                searchJob?.cancel()
                dlg.dismiss()
                openLyricsStudioDialog()
            },
            negativeText = "Cerrar",
            onNegative = { dlg ->
                searchJob?.cancel()
                dlg.dismiss()
            }
        )
        dialogRef.setOnDismissListener { searchJob?.cancel() }
        if (initTrack.isNotBlank() || refTitle.isNotBlank()) {
            runCandidateSearch()
        }
    }

    fun promptSetYoutubeLinkForLyrics() {
        val songPath = currentSongPath() ?: return
        val title = currentTitle()
        val t = theme()
        val input = EditText(ctx).apply {
            hint = "https://www.youtube.com/watch?v=..."
            setText(LrcManager.resolveVideoUrlForSong(ctx, songPath, title) ?: "")
            setSelection(text.length)
            styleM3DialogEditText(this, t, ::dp)
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(input)
        }
        val act = ctx as? Activity ?: return
        showM3ExpressiveDialog(
            activity = act,
            t = t,
            dp = ::dp,
            title = "Enlace de YouTube para letra",
            message = "Vincula el video para consultar YouTube Music y subtítulos:",
            contentView = box,
            positiveText = "Obtener letra",
            onPositive = { dlg ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) {
                    LrcManager.saveVideoSourceForSong(ctx, songPath, title, url)
                    loadLyricsForTrack(songPath, title, forceRefresh = true)
                }
                dlg.dismiss()
            },
            negativeText = "Cancelar"
        )
    }

    fun openLyricsStudioDialog() {
        val songPath = currentSongPath() ?: return
        val title = currentTitle()
        val t = theme()
        val act = ctx as? Activity ?: return

        val editorInput = EditText(ctx).apply {
            hint = "Pega o edita líneas [mm:ss.xx] letra..."
            minLines = 6
            maxLines = 11
            gravity = Gravity.TOP or Gravity.START
            setText(if (currentLyrics.isNotEmpty()) LrcManager.toLrcText(currentLyrics) else "")
            styleM3DialogEditText(this, t, ::dp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val btnStampNow = createM3DialogActionButton(ctx, "Insertar tiempo actual", t, ::dp, isPrimary = false).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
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

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(btnStampNow)
            addView(editorInput)
        }

        showM3ExpressiveDialog(
            activity = act,
            t = t,
            dp = ::dp,
            title = "Editor manual .lrc",
            contentView = container,
            positiveText = "Guardar .lrc",
            onPositive = { dlg ->
                val raw = editorInput.text.toString()
                if (raw.isNotBlank()) {
                    LyricsRepository.invalidateCache(songPath)
                    val savedDoc = LrcManager.saveCustomLrcForTrack(ctx, songPath, title, raw, source = LyricsSource.MANUAL)
                    currentDocument = savedDoc
                    currentLyrics = savedDoc.lines
                    currentLyricOffsetMs = savedDoc.offsetMs
                    activeLyricIndex = -1
                    updateHeaderLabels()
                    renderLyricsLines(currentLyrics, null)
                    updateLyricsForPosition(positionMs())
                    updateTvSubtitleVisibility()
                    updateSyncLoopState()
                    Toast.makeText(ctx, "Letra guardada (.lrc)", Toast.LENGTH_SHORT).show()
                }
                dlg.dismiss()
            },
            neutralText = "Link YT",
            onNeutral = { dlg ->
                dlg.dismiss()
                promptSetYoutubeLinkForLyrics()
            },
            negativeText = "Cerrar"
        )
    }

    fun seekToLyricLine(index: Int, line: LyricLine) {
        if (line.timeMs < 0L) return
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
        resumeAutoSync()
        updateTvSubtitleVisibility()
    }

    fun renderLyricsLines(lines: List<LyricLine>, statusMessage: String?) {
        val container = lyricsLinesContainer() ?: return
        val t = theme()
        container.removeAllViews()
        if (lines.isEmpty()) {
            val tvEmpty = TextView(ctx).apply {
                text = statusMessage ?: "No existe letra disponible"
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(28), dp(12), dp(28))
                setTextColor(neutralSecondaryInk(t, 0.72f))
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                setOnClickListener { openManualLyricsSelectorDialog() }
            }
            container.addView(tvEmpty)
            return
        }

        val isSynced = LrcManager.hasSyncedTimestamps(lines)
        val primaryInk = neutralPrimaryInk(t)

        lines.forEachIndexed { idx, line ->
            val row = KaraokeLineView(ctx).apply {
                isDarkMode = t.isDark
                isInstrumentalLine = line.isInstrumental
                txtTime.text = if (isSynced && !line.isInstrumental && line.timeMs >= 0L) {
                    LrcManager.formatTimestamp(line.timeMs)
                } else {
                    ""
                }
                txtTime.visibility = if (isSynced && !line.isInstrumental && line.timeMs >= 0L) View.VISIBLE else View.GONE
                txtLyric.text = if (line.isInstrumental) "" else line.text
                txtTime.setTextColor(primaryInk)
                txtLyric.setTextColor(primaryInk)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    if (line.isInstrumental) dp(42) else LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(2), dp(4), dp(2), dp(4)) }

                if (isSynced) {
                    setOnClickListener { seekToLyricLine(idx, line) }
                }
                setOnLongClickListener {
                    showLineLongPressMenu(line)
                    true
                }
            }
            container.addView(row)
        }

        if (!isSynced) {
            stylePlainLyricsRows(t)
        }
    }

    private fun stylePlainLyricsRows(t: ThemeColors) {
        val container = lyricsLinesContainer() ?: return
        val primaryInk = neutralPrimaryInk(t)
        for (i in 0 until container.childCount) {
            val row = container.getChildAt(i) as? KaraokeLineView ?: continue
            val line = currentLyrics.getOrNull(i) ?: continue
            val isSectionHeader = line.text.startsWith("[") && line.text.endsWith("]")
            row.isCurrentLine = false
            row.isDarkMode = t.isDark
            row.progressRatio = 0f
            row.txtLyric.textSize = if (isSectionHeader) 12.5f else 15f
            row.txtLyric.typeface = if (isSectionHeader) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
            row.txtLyric.alpha = if (isSectionHeader) 0.45f else 0.92f
            row.txtLyric.setTextColor(primaryInk)
        }
    }

    fun updateLyricsForPosition(positionMs: Int) {
        if (currentLyrics.isEmpty()) return
        if (!LrcManager.hasSyncedTimestamps(currentLyrics)) return
        val container = lyricsLinesContainer() ?: return
        val posLong = (positionMs.toLong() + currentLyricOffsetMs).coerceAtLeast(0L)
        val newIdx = LrcManager.findActiveLineIndex(currentLyrics, posLong)
        if (newIdx != activeLyricIndex) {
            activeLyricIndex = newIdx
            refreshLyricsHighlight(forceScroll = !isUserScrollingManually, currentPosMs = posLong)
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
        if (!LrcManager.hasSyncedTimestamps(currentLyrics)) {
            stylePlainLyricsRows(t)
            return
        }

        val count = container.childCount
        val primaryInk = neutralPrimaryInk(t)

        for (i in 0 until count) {
            val row = container.getChildAt(i) as? KaraokeLineView ?: continue
            val line = currentLyrics.getOrNull(i) ?: continue
            val isCurrent = (i == activeLyricIndex)

            row.isCurrentLine = isCurrent
            row.isDarkMode = t.isDark
            row.isInstrumentalLine = line.isInstrumental

            if (isCurrent) {
                val span = (line.endTimeMs - line.timeMs).coerceAtLeast(500L)
                row.progressRatio = ((currentPosMs - line.timeMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)

                row.txtTime.setTextColor(primaryInk)
                row.txtTime.alpha = 0.72f
                row.txtLyric.textSize = 16.5f
                row.txtLyric.typeface = Typeface.DEFAULT_BOLD
                row.txtLyric.alpha = 1.0f
                row.txtLyric.setTextColor(primaryInk)
                row.animate().scaleX(1.015f).scaleY(1.015f).setDuration(110L).start()
            } else {
                row.progressRatio = 0f
                row.txtLyric.textSize = 14f
                row.txtLyric.typeface = Typeface.DEFAULT
                row.scaleX = 1.0f
                row.scaleY = 1.0f

                // Past = 36%, Future = 44% (strictly within 35%-45% white/black opacity)
                val rowAlpha = when {
                    activeLyricIndex < 0 -> 0.44f
                    i < activeLyricIndex -> 0.36f
                    else -> 0.44f
                }
                row.txtTime.alpha = rowAlpha
                row.txtLyric.alpha = rowAlpha
                row.txtTime.setTextColor(primaryInk)
                row.txtLyric.setTextColor(primaryInk)
            }
        }
        if (forceScroll && !isUserScrollingManually && activeLyricIndex in 0 until count) {
            val scroll = lyricsScrollView() ?: return
            val targetView = container.getChildAt(activeLyricIndex) ?: return
            suppressScrollDetectionUntilMs = System.currentTimeMillis() + 550L
            scroll.post {
                val targetY = (targetView.top - (scroll.height / 2) + (targetView.height / 2)).coerceAtLeast(0)
                scroll.smoothScrollTo(0, targetY)
            }
        }
    }

    fun updateTvSubtitleVisibility() {
        val tv = txtTvSubtitle() ?: return
        val currentLine = activeLyricIndex.takeIf { it in currentLyrics.indices }?.let { currentLyrics[it] }
        val currentText = if (currentLine != null && !currentLine.isInstrumental) currentLine.text else ""
        if (isTvMode() && isTvLyricsEnabled() && currentText.isNotBlank()) {
            tv.text = currentText
            tv.visibility = View.VISIBLE
        } else {
            tv.visibility = View.GONE
        }
    }

    fun cancel() {
        isSyncLoopRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        handler.removeCallbacksAndMessages(null)
        lyricsFetchJob?.cancel()
    }
}
