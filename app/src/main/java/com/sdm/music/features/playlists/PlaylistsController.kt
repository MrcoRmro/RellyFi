package com.sdm.music

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import java.io.File

/** Vistas que usa el controlador (se arman bajo demanda porque en MainActivity son lateinit). */
class PlaylistsViews(
    val foldersContainer: LinearLayout,
    val btnCrearPlaylist: View,
    val txtFoldersHeader: View,
    val txtFolderTitle: TextView,
    val btnPlaylistFavorite: RadialLikeButton,
    val songsListVerticalContainer: LinearLayout,
    val btnSelectMode: TextView,
    val selectionActionsScroll: View,
    val btnSelectAll: TextView,
    val btnAddSelectedToPlaylist: View,
    val btnRenameSelected: View,
    val btnDeleteSelected: View,
    val btnBackFolder: View,
    val scrollFoldersView: View,
    val playlistSongsContainer: View
)

class PlaylistsController(
    private val activity: Activity,
    private val views: () -> PlaylistsViews,
    private val theme: () -> ThemeColors,
    private val coverArtManager: () -> CoverArtManager,
    // Datos / ViewModel
    private val getBaseMusicDirectory: () -> File,
    private val getMapPlaylists: () -> Map<String, List<String>>,
    private val reloadMapPlaylists: () -> Unit,
    private val getPlaylistNames: () -> Collection<String>,
    private val loadLocalMusic: () -> Unit,
    private val addSongToPlaylist: (String, String, (Boolean) -> Unit) -> Unit,
    private val isSongLiked: (String) -> Boolean,
    private val toggleLike: (String) -> Unit,
    // Cola / reproducción / servicio
    private val getPlaylistActual: () -> MutableList<String>,
    private val getCurrentIndex: () -> Int,
    private val getCurrentPlaylistName: () -> String?,
    private val onCurrentPlaylistRenamed: (oldName: String, newName: String) -> Unit,
    private val onFolderDeleted: (String) -> Unit,
    private val onSongsDeleted: (Set<String>) -> Unit,
    private val renameInServiceQueue: (oldPath: String, newPath: String) -> Unit,
    private val updateQueue: (MutableList<String>) -> Unit,
    private val notifyQueueItemChanged: (Int) -> Unit,
    private val setNowPlayingTitle: (String) -> Unit,
    private val playLocalTrackWithQueue: (folderName: String, queue: List<String>, index: Int) -> Unit,
    // UI / otros
    private val launchCoverPicker: () -> Unit,
    private val refreshHomePlaylistsOnly: () -> Unit,
    private val refreshHomeSections: () -> Unit,
    private val loadCoverListAsync: (String, ImageView) -> Unit,
    private val isTvMode: () -> Boolean,
    private val reloadTvVideo: () -> Unit,
    private val markFavButtonLiked: () -> Unit,
    private val onDefaultFavoritesChanged: () -> Unit = {}
) {

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    private var activeOpenFolderName: String? = null
    private var folderSelectionMode: Boolean = false
    private val folderSelectedSongs = mutableSetOf<String>()

    fun renderizarListaDeCarpetas() {
        val v = views()
        val t = theme()
        v.foldersContainer.markSkipMonoTree()
        v.foldersContainer.removeAllViews()
        v.foldersContainer.addView(v.btnCrearPlaylist)
        v.foldersContainer.addView(v.txtFoldersHeader)
        styleFolderHeaderViews(v, t)

        val baseDir = getBaseMusicDirectory()
        val map = getMapPlaylists()
        map.keys.filter { !it.startsWith(".") }.forEach { folderName ->
            val songCount = map[folderName]?.size ?: 0
            val folderWrapper = FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(4), 0, dp(6)) }
                applyFrostedGlassSurface(this, t, ::dp, cornerDp = 24f)
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
                tag = folderName
                markSkipMonoTree()
                attachElasticPressFeedback(0.98f)
            }
            val folderRow = LinearLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setOnClickListener { abrirCarpetaPlaylist(folderName) }
            }
            val coverSize = dp(60)
            val imgPlaylistCover = ImageView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(coverSize, coverSize).apply {
                    marginEnd = dp(14)
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.rounded(dp(16).toFloat())
                setBackgroundColor(m3ChipBg(t, active = false))
            }
            coverArtManager().bindPlaylistCover(File(baseDir, folderName), imgPlaylistCover, coverSize)

            val textCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            val txtFolder = TextView(activity).apply {
                text = folderName
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = -0.01f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(neutralPrimaryInk(t))
            }
            val countPillFill = m3ChipBg(t, active = false)
            val txtCountPill = TextView(activity).apply {
                text = if (songCount == 1) "1 pista" else "$songCount pistas"
                textSize = 11f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                fontFeatureSettings = "tnum"
                setTextColor(neutralPrimaryInk(t))
                setPadding(dp(9), dp(3), dp(9), dp(3))
                applyFrostedGlassSurface(
                    view = this,
                    t = t,
                    dp = ::dp,
                    cornerDp = 10f,
                    fillColor = countPillFill
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            }
            textCol.addView(txtFolder)
            textCol.addView(txtCountPill)

            val btnEdit = ImageButton(activity).apply {
                contentDescription = "Editar carpeta"
                setImageResource(R.drawable.ic_m3_edit)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(9), dp(9), dp(9), dp(9))
                applyFrostedGlassSurface(
                    view = this,
                    t = t,
                    dp = ::dp,
                    cornerDp = 14f,
                    fillColor = m3ChipBg(t, active = false)
                )
                setColorFilter(neutralPrimaryInk(t))
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                attachElasticPressFeedback(0.90f)
                setOnClickListener { mostrarDialogoEditar(folderName) }
            }
            folderRow.addView(imgPlaylistCover)
            folderRow.addView(textCol)
            folderRow.addView(btnEdit)
            folderWrapper.addView(folderRow)
            v.foldersContainer.addView(folderWrapper)
        }
    }

    private fun styleFolderHeaderViews(v: PlaylistsViews, t: ThemeColors) {
        val ink = neutralPrimaryInk(t)
        (v.btnCrearPlaylist as? TextView)?.apply {
            applyFrostedGlassSurface(
                view = this,
                t = t,
                dp = ::dp,
                cornerDp = 24f,
                fillColor = m3SurfaceContainer(t)
            )
            setTextColor(ink)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            compoundDrawablesRelative.firstOrNull()?.setTint(ink)
        }
        (v.txtFoldersHeader as? TextView)?.apply {
            setTextColor(ink)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
    }

    fun applyTheme(t: ThemeColors) {
        val v = views()
        val ink = neutralPrimaryInk(t)
        styleFolderHeaderViews(v, t)

        // Actualizar tarjetas de carpetas en sitio sin recrearlas
        for (i in 0 until v.foldersContainer.childCount) {
            val wrapper = v.foldersContainer.getChildAt(i) as? FrameLayout ?: continue
            if (wrapper.tag == null) continue
            applyFrostedGlassSurface(wrapper, t, ::dp, cornerDp = 24f)
            val row = wrapper.getChildAt(0) as? LinearLayout ?: continue
            val textCol = row.getChildAt(1) as? LinearLayout
            (textCol?.getChildAt(0) as? TextView)?.apply {
                setTextColor(ink)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            val countPillFill = m3ChipBg(t, active = false)
            (textCol?.getChildAt(1) as? TextView)?.apply {
                applyFrostedGlassSurface(
                    view = this,
                    t = t,
                    dp = ::dp,
                    cornerDp = 10f,
                    fillColor = countPillFill
                )
                setTextColor(ink)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            (row.getChildAt(2) as? ImageButton)?.apply {
                applyFrostedGlassSurface(
                    view = this,
                    t = t,
                    dp = ::dp,
                    cornerDp = 14f,
                    fillColor = m3ChipBg(t, active = false)
                )
                setColorFilter(ink)
            }
        }

        // Actualizar cabecera y barra de selección de carpeta abierta
        v.txtFolderTitle.setTextColor(ink)
        v.txtFolderTitle.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        v.btnPlaylistFavorite.apply {
            themeColors = t
            isToolbarPillMode = true
            lockLikedOnTap = true
            applyFrostedGlassSurface(
                view = this,
                t = t,
                dp = ::dp,
                cornerDp = 18f,
                fillColor = m3SurfaceContainer(t)
            )
        }
        (v.btnBackFolder as? TextView)?.apply {
            applyFrostedGlassSurface(
                view = this,
                t = t,
                dp = ::dp,
                cornerDp = 20f,
                fillColor = m3SurfaceContainer(t)
            )
            setTextColor(ink)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            compoundDrawablesRelative.firstOrNull()?.setTint(ink)
        }
        v.btnSelectMode.apply {
            applyFrostedGlassSurface(
                view = this,
                t = t,
                dp = ::dp,
                cornerDp = 20f,
                fillColor = if (folderSelectionMode) neutralInvertedBg(t) else m3SurfaceContainer(t)
            )
            setTextColor(if (folderSelectionMode) neutralInvertedInk(t) else ink)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        listOf(v.btnSelectAll, v.btnAddSelectedToPlaylist, v.btnRenameSelected).forEach { chip ->
            (chip as? TextView)?.apply {
                applyFrostedGlassSurface(
                    view = this,
                    t = t,
                    dp = ::dp,
                    cornerDp = 18f,
                    fillColor = m3SurfaceContainer(t)
                )
                setTextColor(ink)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
        }
        (v.btnDeleteSelected as? ImageButton)?.apply {
            applyFrostedGlassSurface(
                view = this,
                t = t,
                dp = ::dp,
                cornerDp = 18f,
                fillColor = m3SurfaceContainer(t)
            )
            setColorFilter(ink)
        }

        refreshSongRowsTheme(t)
    }

    fun refreshSongRowsTheme(t: ThemeColors = theme()) {
        val v = views()
        val ink = neutralPrimaryInk(t)
        val count = v.songsListVerticalContainer.childCount
        val currentPlaying = getPlaylistActual().getOrNull(getCurrentIndex())
        for (i in 0 until count) {
            val row = v.songsListVerticalContainer.getChildAt(i) as? LinearLayout ?: continue
            val songPath = row.tag as? String ?: continue
            val isPlaying = currentPlaying != null && songPath == currentPlaying
            applyM3SegmentedBackground(row, i, count, t, ::dp, isActive = isPlaying, outerDp = 22, innerDp = 8)

            val textCol = row.getChildAt(1) as? LinearLayout
            val titleTv = (textCol?.getChildAt(0) as? TextView) ?: (row.getChildAt(1) as? TextView)
            titleTv?.apply {
                setTextColor(ink)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                typeface = if (isPlaying) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            val subBadge = textCol?.getChildAt(1) as? TextView
            subBadge?.apply {
                visibility = if (isPlaying) View.VISIBLE else View.GONE
                setTextColor(neutralInvertedInk(t))
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                val badgeBg = (background as? GradientDrawable) ?: GradientDrawable().also { background = it }
                badgeBg.cornerRadius = dp(8).toFloat()
                badgeBg.setColor(neutralInvertedBg(t))
            }

            val trailingBtn = row.getChildAt(2) as? ImageButton
            trailingBtn?.apply {
                applyFrostedGlassSurface(
                    view = this,
                    t = t,
                    dp = ::dp,
                    cornerDp = 17f,
                    fillColor = m3ChipBg(t, active = isPlaying)
                )
                setColorFilter(if (isPlaying) neutralInvertedInk(t) else ink)
            }

            val dot = row.getChildAt(3)
            if (dot != null && folderSelectionMode) {
                val isSelected = folderSelectedSongs.contains(songPath)
                (dot.background as? GradientDrawable)?.apply {
                    setColor(if (isSelected) neutralInvertedBg(t) else Color.TRANSPARENT)
                    setStroke(dp(2), if (isSelected) neutralInvertedBg(t) else ColorUtils.setAlphaComponent(ink, 120))
                }
                dot.invalidate()
            }
        }
    }

    fun mostrarDialogoCrear() {
        val t = theme()
        val input = EditText(activity).apply {
            hint = "Nombre de la carpeta"
            styleM3DialogEditText(this, t, ::dp)
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(input)
        }
        showM3ExpressiveDialog(
            activity = activity,
            t = t,
            dp = ::dp,
            title = "Nueva Carpeta",
            contentView = box,
            positiveText = "Crear",
            onPositive = { dlg ->
                val nuevo = input.text.toString().trim()
                if (nuevo.isNotEmpty()) {
                    File(activity.getExternalFilesDir(null), "Base-Musica/$nuevo").mkdirs()
                    loadLocalMusic()
                    Toast.makeText(activity, "Carpeta '$nuevo' creada", Toast.LENGTH_SHORT).show()
                }
                dlg.dismiss()
            },
            negativeText = "Cancelar"
        )
    }

    fun mostrarDialogoEditar(folderName: String) {
        val t = theme()
        val input = EditText(activity).apply {
            setText(folderName)
            setSelection(text.length)
            styleM3DialogEditText(this, t, ::dp)
        }
        val folderDir = File(getBaseMusicDirectory(), folderName)
        val customCoverFile = File(folderDir, ".playlist_cover.jpg")
        var editDialog: AlertDialog? = null

        val btnCambiarPortada = createM3DialogActionButton(
            activity,
            "Cambiar portada de carpeta",
            t,
            ::dp,
            isPrimary = false
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, 0) }
            setOnClickListener {
                editDialog?.dismiss()
                coverArtManager().pendingEditRequest = CoverArtManager.EditRequest(
                    type = CoverArtManager.TargetType.PLAYLIST,
                    key = folderDir.absolutePath
                ) {
                    activity.runOnUiThread {
                        renderizarListaDeCarpetas()
                        refreshHomePlaylistsOnly()
                        Toast.makeText(activity, "Portada de '$folderName' actualizada", Toast.LENGTH_SHORT).show()
                    }
                }
                launchCoverPicker()
            }
        }

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(input)
            addView(btnCambiarPortada)
            if (customCoverFile.exists()) {
                val btnRestaurarPortada = createM3DialogActionButton(
                    activity,
                    "Usar portada de la 1ª canción",
                    t,
                    ::dp,
                    isPrimary = false
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(8), 0, 0) }
                    setOnClickListener {
                        coverArtManager().resetCustomCover(CoverArtManager.TargetType.PLAYLIST, folderDir.absolutePath)
                        editDialog?.dismiss()
                        renderizarListaDeCarpetas()
                        refreshHomePlaylistsOnly()
                        Toast.makeText(activity, "Portada restaurada", Toast.LENGTH_SHORT).show()
                    }
                }
                addView(btnRestaurarPortada)
            }
        }

        editDialog = showM3ExpressiveDialog(
            activity = activity,
            t = t,
            dp = ::dp,
            title = "Editar: $folderName",
            contentView = container,
            positiveText = "Renombrar",
            onPositive = { dlg ->
                val nuevo = input.text.toString().trim()
                if (nuevo.isNotEmpty() && nuevo != folderName) {
                    val old = File(getBaseMusicDirectory(), folderName)
                    val new = File(getBaseMusicDirectory(), nuevo)
                    if (old.exists()) {
                        old.renameTo(new)
                        MusicRepository.handlePlaylistRenamed(activity, folderName, nuevo)
                        loadLocalMusic()
                        if (getCurrentPlaylistName() == folderName) {
                            onCurrentPlaylistRenamed(folderName, nuevo)
                        }
                        onDefaultFavoritesChanged()
                    }
                }
                dlg.dismiss()
            },
            negativeText = "Borrar",
            onNegative = { dlg ->
                val f = File(getBaseMusicDirectory(), folderName)
                if (f.exists()) {
                    f.listFiles()?.forEach { audioFile ->
                        if (audioFile.isFile) {
                            File(activity.getExternalFilesDir(null), "Base-Videos/${audioFile.nameWithoutExtension}.mp4").delete()
                            File(activity.getExternalFilesDir(null), "Base-Videos/${audioFile.nameWithoutExtension}.vcolors").delete()
                            LrcManager.deleteSidecarLrc(audioFile)
                        }
                    }
                    f.deleteRecursively()
                    MusicRepository.handlePlaylistDeleted(activity, folderName)
                    loadLocalMusic()
                    onFolderDeleted(folderName)
                    onDefaultFavoritesChanged()
                }
                dlg.dismiss()
            },
            neutralText = "Cancelar",
            destructiveNegative = true
        )
    }

    fun deleteAssociatedVideosForSong(audioFile: File): Int {
        var deletedCount = 0
        val baseName = audioFile.nameWithoutExtension
        val videoExts = setOf("mp4", "mkv", "mov", "3gp", "webm")
        val videosDir = File(activity.getExternalFilesDir(null), "Base-Videos")

        if (videosDir.exists()) {
            videosDir.listFiles()?.forEach { f ->
                if (f.isFile && f.nameWithoutExtension.equals(baseName, ignoreCase = true) && f.extension.lowercase() in videoExts) {
                    if (f.delete()) deletedCount++
                }
            }
        }
        audioFile.parentFile?.listFiles()?.forEach { f ->
            if (f.isFile &&
                f.absolutePath != audioFile.absolutePath &&
                f.nameWithoutExtension.equals(baseName, ignoreCase = true) &&
                f.extension.lowercase() in videoExts
            ) {
                if (f.delete()) deletedCount++
            }
        }
        return deletedCount
    }

    fun abrirCarpetaPlaylist(folderName: String) {
        val v = views()
        val lista = getMapPlaylists()[folderName] ?: return
        activeOpenFolderName = folderName
        folderSelectionMode = false
        folderSelectedSongs.clear()

        v.txtFolderTitle.text = folderName
        v.btnPlaylistFavorite.apply {
            visibility = View.VISIBLE
            val tHeader = theme()
            themeColors = tHeader
            isToolbarPillMode = true
            lockLikedOnTap = true
            applyFrostedGlassSurface(
                view = this,
                t = tHeader,
                dp = ::dp,
                cornerDp = 18f,
                fillColor = m3SurfaceContainer(tHeader)
            )
            setLikedState(MusicRepository.isDefaultFavoritesPlaylist(activity, folderName), animate = false)
            onClickAction = {
                MusicRepository.setDefaultFavoritesPlaylist(activity, folderName)
                onDefaultFavoritesChanged()
                Toast.makeText(
                    activity,
                    "Playlist de favoritos predeterminada: $folderName",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        v.songsListVerticalContainer.markSkipMonoTree()
        v.songsListVerticalContainer.removeAllViews()
        v.btnSelectMode.visibility = if (lista.isEmpty()) View.GONE else View.VISIBLE

        fun renameSingleSong(songPath: String) {
            val t = theme()
            val oldFile = File(songPath)
            if (!oldFile.exists()) {
                Toast.makeText(activity, "No se encontró el archivo original", Toast.LENGTH_SHORT).show()
                return
            }

            val currentDisplayName = oldFile.nameWithoutExtension.replace("_", " ")
            val inputName = EditText(activity).apply {
                setText(currentDisplayName)
                setSelection(text.length)
                hint = "Nuevo nombre de la canción"
                styleM3DialogEditText(this, t, ::dp)
            }
            val dialogContainer = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(inputName)
            }

            showM3ExpressiveDialog(
                activity = activity,
                t = t,
                dp = ::dp,
                title = "Editar nombre de canción",
                contentView = dialogContainer,
                positiveText = "Guardar",
                onPositive = { dlg ->
                    val cleanName = inputName.text.toString()
                        .replace(Regex("[\\/:*?\"<>|]"), "")
                        .trim()

                    if (cleanName.isEmpty()) {
                        Toast.makeText(activity, "El nombre no puede estar vacío", Toast.LENGTH_SHORT).show()
                        return@showM3ExpressiveDialog
                    }

                    val newFile = File(oldFile.parentFile, "$cleanName.${oldFile.extension}")
                    if (newFile.absolutePath == oldFile.absolutePath) {
                        folderSelectionMode = false
                        folderSelectedSongs.clear()
                        dlg.dismiss()
                        abrirCarpetaPlaylist(folderName)
                        return@showM3ExpressiveDialog
                    }

                    if (newFile.exists()) {
                        Toast.makeText(activity, "Ya existe una canción con ese nombre", Toast.LENGTH_SHORT).show()
                        return@showM3ExpressiveDialog
                    }

                    val oldBaseName = oldFile.nameWithoutExtension
                    if (oldFile.renameTo(newFile)) {
                        LrcManager.recordOriginalTitle(
                            activity,
                            newFile.absolutePath,
                            oldBaseName.replace("_", " ").trim()
                        )
                        oldFile.parentFile?.listFiles()?.forEach { f ->
                            if (f.isFile && f.nameWithoutExtension.equals(oldBaseName, ignoreCase = true) &&
                                f.extension.lowercase() in CoverArtManager.SIDECAR_EXTENSIONS
                            ) {
                                f.renameTo(File(f.parentFile, "$cleanName.${f.extension.lowercase()}"))
                            }
                        }
                        LrcManager.renameSidecarLrc(oldFile, cleanName)
                        val videosDir = File(activity.getExternalFilesDir(null), "Base-Videos")
                        if (videosDir.exists()) {
                            videosDir.listFiles()?.forEach { vf ->
                                if (vf.isFile && vf.nameWithoutExtension.equals(oldBaseName, ignoreCase = true)) {
                                    vf.renameTo(File(videosDir, "$cleanName.${vf.extension}"))
                                }
                            }
                        }

                        val queue = getPlaylistActual()
                        val qIdx = queue.indexOf(songPath)
                        if (qIdx >= 0) {
                            queue[qIdx] = newFile.absolutePath
                            if (qIdx == getCurrentIndex()) {
                                setNowPlayingTitle(cleanName)
                            }
                            notifyQueueItemChanged(qIdx)
                        }
                        renameInServiceQueue(songPath, newFile.absolutePath)

                        loadLocalMusic()
                        reloadMapPlaylists()
                        refreshHomeSections()
                        Toast.makeText(activity, "Canción renombrada", Toast.LENGTH_SHORT).show()
                        dlg.dismiss()
                        abrirCarpetaPlaylist(folderName)
                    } else {
                        Toast.makeText(activity, "No se pudo renombrar el archivo", Toast.LENGTH_SHORT).show()
                    }
                },
                negativeText = "Cancelar"
            )
        }

        fun updateSelectionUI() {
            val t = theme()
            v.btnSelectMode.text = if (folderSelectionMode) "CANCELAR" else "SELECCIONAR"
            v.selectionActionsScroll.visibility = if (folderSelectionMode && lista.isNotEmpty()) View.VISIBLE else View.GONE

            val allSelected = lista.isNotEmpty() && folderSelectedSongs.size == lista.size
            v.btnSelectAll.text = if (allSelected) "Quitar sel." else "Sel. todo"
            v.btnAddSelectedToPlaylist.visibility = if (folderSelectionMode && folderSelectedSongs.isNotEmpty()) View.VISIBLE else View.GONE
            v.btnRenameSelected.visibility = if (folderSelectionMode && folderSelectedSongs.size == 1) View.VISIBLE else View.GONE
            v.btnDeleteSelected.visibility = if (folderSelectionMode && folderSelectedSongs.isNotEmpty()) View.VISIBLE else View.GONE

            for (i in 0 until v.songsListVerticalContainer.childCount) {
                val row = v.songsListVerticalContainer.getChildAt(i) as? LinearLayout ?: continue
                val songPath = row.tag as? String ?: continue
                val optionsChip = row.getChildAt(2)
                val dot = row.getChildAt(3)
                if (folderSelectionMode) {
                    optionsChip?.visibility = View.GONE
                    dot?.visibility = View.VISIBLE
                } else {
                    optionsChip?.visibility = View.VISIBLE
                    dot?.visibility = View.GONE
                }
            }
            applyTheme(t)
        }

        fun deleteSongsFlow(targetSongs: Set<String>) {
            val t = theme()
            val count = targetSongs.size
            val opciones = listOf(
                "Borrar solo video(s)",
                "Borrar canción(es) y video(s)"
            )
            showM3ExpressiveItemsDialog(
                activity = activity,
                t = t,
                dp = ::dp,
                title = "Opciones de borrado ($count seleccionada(s))",
                items = opciones
            ) { which ->
                val soloVideo = (which == 0)
                val tituloConfirm = if (soloVideo) "Confirmar borrado de video" else "Confirmar borrado de canción"
                val mensajeConfirm = if (soloVideo) {
                    "¿Seguro que deseas eliminar únicamente los videoclips asociados a las $count canción(es) seleccionada(s)? El audio se conservará."
                } else {
                    "¿Seguro que deseas eliminar permanentemente las $count canción(es) seleccionada(s) y sus videoclips asociados?"
                }

                showM3ExpressiveDialog(
                    activity = activity,
                    t = theme(),
                    dp = ::dp,
                    title = tituloConfirm,
                    message = mensajeConfirm,
                    positiveText = "Confirmar",
                    onPositive = { dlg ->
                        if (soloVideo) {
                            var videosEliminados = 0
                            for (song in targetSongs) {
                                videosEliminados += deleteAssociatedVideosForSong(File(song))
                            }
                            if (isTvMode()) reloadTvVideo()
                            Toast.makeText(
                                activity,
                                if (videosEliminados > 0) "Se eliminaron $videosEliminados videoclip(s)" else "No había videoclips asociados para borrar",
                                Toast.LENGTH_SHORT
                            ).show()
                            folderSelectionMode = false
                            folderSelectedSongs.clear()
                            updateSelectionUI()
                        } else {
                            for (song in targetSongs) {
                                val audioFile = File(song)
                                val baseName = audioFile.nameWithoutExtension
                                deleteAssociatedVideosForSong(audioFile)
                                audioFile.parentFile?.listFiles()?.forEach { f ->
                                    if (f.isFile && f.nameWithoutExtension.equals(baseName, ignoreCase = true) &&
                                        f.extension.lowercase() in CoverArtManager.SIDECAR_EXTENSIONS
                                    ) {
                                        f.delete()
                                    }
                                }
                                LrcManager.deleteSidecarLrc(audioFile)
                                audioFile.delete()
                            }

                            onSongsDeleted(targetSongs)
                            val queue = getPlaylistActual()
                            queue.removeAll(targetSongs)
                            updateQueue(queue)

                            loadLocalMusic()
                            reloadMapPlaylists()
                            refreshHomeSections()
                            Toast.makeText(activity, "Canción(es) y videoclip(s) eliminados", Toast.LENGTH_SHORT).show()

                            val restantes = getMapPlaylists()[folderName].orEmpty()
                            if (restantes.isEmpty()) {
                                folderSelectionMode = false
                                folderSelectedSongs.clear()
                                v.btnBackFolder.performClick()
                            } else {
                                abrirCarpetaPlaylist(folderName)
                            }
                        }
                        dlg.dismiss()
                    },
                    negativeText = "Cancelar"
                )
            }
        }

        v.btnSelectMode.setOnClickListener {
            folderSelectionMode = !folderSelectionMode
            if (!folderSelectionMode) folderSelectedSongs.clear()
            updateSelectionUI()
        }

        v.btnSelectAll.setOnClickListener {
            if (folderSelectedSongs.size == lista.size) {
                folderSelectedSongs.clear()
            } else {
                folderSelectedSongs.clear()
                folderSelectedSongs.addAll(lista)
            }
            updateSelectionUI()
        }

        v.btnAddSelectedToPlaylist.setOnClickListener {
            if (folderSelectedSongs.isEmpty()) return@setOnClickListener
            val targetPlaylists = getPlaylistNames()
                .filter { !it.startsWith(".") && !it.equals(folderName, ignoreCase = true) }
                .toMutableList()
            if (targetPlaylists.isEmpty()) {
                val defaultFavName = MusicRepository.getActiveFavoritesPlaylistName(activity)
                listOf(defaultFavName, "Para Entrenar", "Música Relax").distinct().forEach { defName ->
                    if (!defName.equals(folderName, ignoreCase = true)) targetPlaylists.add(defName)
                }
            }

            showM3ExpressiveItemsDialog(
                activity = activity,
                t = theme(),
                dp = ::dp,
                title = "Agregar ${folderSelectedSongs.size} canción(es) a...",
                items = targetPlaylists
            ) { which ->
                val destPlaylist = targetPlaylists[which]
                val activeFavName = MusicRepository.getActiveFavoritesPlaylistName(activity)
                val songsToCopy = folderSelectedSongs.toList()
                var copiedCount = 0

                songsToCopy.forEach { songPath ->
                    addSongToPlaylist(songPath, destPlaylist) { success ->
                        if (success) {
                            copiedCount++
                            if (destPlaylist.equals(activeFavName, ignoreCase = true)) {
                                onDefaultFavoritesChanged()
                            }
                        }
                        if (copiedCount == songsToCopy.size) {
                            Toast.makeText(activity, "Se agregaron $copiedCount canción(es) a '$destPlaylist'", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                folderSelectionMode = false
                folderSelectedSongs.clear()
                updateSelectionUI()
            }
        }

        v.btnRenameSelected.setOnClickListener {
            val songPath = folderSelectedSongs.singleOrNull() ?: return@setOnClickListener
            renameSingleSong(songPath)
        }

        v.btnDeleteSelected.setOnClickListener {
            if (folderSelectedSongs.isEmpty()) return@setOnClickListener
            deleteSongsFlow(folderSelectedSongs.toSet())
        }

        val t0 = theme()
        val coverSize = dp(52)
        lista.forEachIndexed { idx, songPath ->
            val songRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(3)) }
                tag = songPath
                markSkipMonoTree()
                attachElasticPressFeedback(0.98f)
            }
            val imgCover = ImageView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(coverSize, coverSize).apply { marginEnd = dp(12) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.rounded(dp(14).toFloat())
                setBackgroundColor(m3ChipBg(t0, active = false))
            }
            loadCoverListAsync(songPath, imgCover)

            val textCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            val txtName = TextView(activity).apply {
                text = songPath.substringAfterLast("/").substringBeforeLast(".").replace("_", " ")
                textSize = 14.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(neutralPrimaryInk(t0))
            }
            val txtPlayingBadge = TextView(activity).apply {
                text = "REPRODUCIENDO"
                textSize = 9.5f
                letterSpacing = 0.08f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(7), dp(2), dp(7), dp(2))
                setTextColor(neutralInvertedInk(t0))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(neutralInvertedBg(t0))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(3) }
                visibility = View.GONE
            }
            textCol.addView(txtName)
            textCol.addView(txtPlayingBadge)

            val btnRowMenu = ImageButton(activity).apply {
                contentDescription = "Opciones de pista"
                setImageResource(R.drawable.ic_m3_more)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(7), dp(7), dp(7), dp(7))
                background = FrostedGlassDrawable().apply { cornerRadius = dp(17).toFloat() }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                attachElasticPressFeedback(0.90f)
                setOnClickListener {
                    val rowTitle = txtName.text.toString()
                    showM3ExpressiveItemsDialog(
                        activity = activity,
                        t = theme(),
                        dp = ::dp,
                        title = rowTitle,
                        items = listOf("Reproducir", "Agregar a playlist", "Renombrar canción", "Borrar...")
                    ) { choice ->
                        when (choice) {
                            0 -> playLocalTrackWithQueue(folderName, lista, idx)
                            1 -> showAddToPlaylistDialog(songPath)
                            2 -> renameSingleSong(songPath)
                            3 -> deleteSongsFlow(setOf(songPath))
                        }
                    }
                }
            }

            val dotSelection = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(6) }
                background = GradientDrawable().apply {
                    cornerRadius = dp(11).toFloat()
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(2), ColorUtils.setAlphaComponent(neutralPrimaryInk(t0), 120))
                }
                visibility = View.GONE
            }

            songRow.setOnClickListener {
                if (folderSelectionMode) {
                    if (folderSelectedSongs.contains(songPath)) {
                        folderSelectedSongs.remove(songPath)
                    } else {
                        folderSelectedSongs.add(songPath)
                    }
                    updateSelectionUI()
                } else {
                    playLocalTrackWithQueue(folderName, lista, idx)
                }
            }
            songRow.addView(imgCover)
            songRow.addView(textCol)
            songRow.addView(btnRowMenu)
            songRow.addView(dotSelection)
            v.songsListVerticalContainer.addView(songRow)
        }
        updateSelectionUI()
        v.scrollFoldersView.visibility = View.GONE
        v.playlistSongsContainer.visibility = View.VISIBLE
    }

    fun showAddToPlaylistDialog(songPath: String) {
        val playlistNames = getPlaylistNames().filter { !it.startsWith(".") }.toMutableList()

        if (playlistNames.isEmpty()) {
            playlistNames.add(MusicRepository.getActiveFavoritesPlaylistName(activity))
            listOf("Para Entrenar", "Música Relax").forEach { fallback ->
                if (!playlistNames.any { it.equals(fallback, ignoreCase = true) }) {
                    playlistNames.add(fallback)
                }
            }
        }

        showM3ExpressiveItemsDialog(
            activity = activity,
            t = theme(),
            dp = ::dp,
            title = "Agregar canción a...",
            items = playlistNames
        ) { which ->
            val selectedPlaylist = playlistNames[which]
            val activeFavName = MusicRepository.getActiveFavoritesPlaylistName(activity)
            addSongToPlaylist(songPath, selectedPlaylist) { success ->
                if (success) {
                    Toast.makeText(activity, "Agregada a $selectedPlaylist", Toast.LENGTH_SHORT).show()

                    if (selectedPlaylist.equals(activeFavName, ignoreCase = true)) {
                        onDefaultFavoritesChanged()
                    }
                } else {
                    Toast.makeText(activity, "Error al agregar archivo", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ---- Cache en memoria de la biblioteca local ----
    // Se invalida solo cuando mapPlaylists cambia (nueva instancia tras descargar/borrar/renombrar)
    // o al llamar invalidateLibraryCache() (boton "Actualizar").
    private var libraryCacheSource: Map<String, List<String>>? = null
    private var audioFilesCache: List<File>? = null
    private var visibleFoldersCache: List<File>? = null

    fun invalidateLibraryCache() {
        libraryCacheSource = null
        audioFilesCache = null
        visibleFoldersCache = null
    }

    private fun ensureLibraryCacheFresh() {
        val src = getMapPlaylists()
        if (libraryCacheSource !== src) {
            libraryCacheSource = src
            audioFilesCache = null
            visibleFoldersCache = null
        }
    }

    fun getVisiblePlaylistFolders(): List<File> {
        ensureLibraryCacheFresh()
        visibleFoldersCache?.let { return it }
        val baseDir = getBaseMusicDirectory()
        val result = getMapPlaylists().keys
            .filter { !it.startsWith(".") }
            .map { File(baseDir, it) }
            .filter { it.exists() && it.isDirectory }
        visibleFoldersCache = result
        return result
    }

    fun getAllLocalAudioFiles(): List<File> {
        ensureLibraryCacheFresh()
        audioFilesCache?.let { return it }
        val seenNames = HashSet<String>()
        val result = mutableListOf<File>()
        val favPlaylistName = MusicRepository.getActiveFavoritesPlaylistName(activity)
        val orderedFolders = getMapPlaylists().entries
            .filter { !it.key.startsWith(".") }
            .sortedBy { if (it.key.equals(favPlaylistName, ignoreCase = true)) 1 else 0 }
        for ((_, paths) in orderedFolders) {
            for (path in paths) {
                if (path.startsWith("LIVE_STREAM|") || path.startsWith("PENDING_YT|")) continue
                val f = File(path)
                if (f.exists() && f.isFile && seenNames.add(f.nameWithoutExtension.lowercase())) {
                    result.add(f)
                }
            }
        }
        audioFilesCache = result
        return result
    }

}
