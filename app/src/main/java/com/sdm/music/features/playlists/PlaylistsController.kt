package com.sdm.music

import android.app.Activity
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import java.io.File

/** Vistas que usa el controlador (se arman bajo demanda porque en MainActivity son lateinit). */
class PlaylistsViews(
    val foldersContainer: LinearLayout,
    val btnCrearPlaylist: View,
    val txtFoldersHeader: View,
    val txtFolderTitle: TextView,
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
    private val markFavButtonLiked: () -> Unit
) {

    fun renderizarListaDeCarpetas() {
        val v = views()
        val t = theme()
        v.foldersContainer.removeAllViews(); v.foldersContainer.addView(v.btnCrearPlaylist); v.foldersContainer.addView(v.txtFoldersHeader)
        val baseDir = getBaseMusicDirectory()
        getMapPlaylists().keys.filter { !it.startsWith(".") }.forEach { folderName ->
            val folderWrapper = FrameLayout(activity).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 10, 0, 10) }; background = getGlassDrawable(t.isDark); outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true; tag = folderName }
            val waveView = WaveFillView(activity).apply { themeColor = t.accent; layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT) }
            val folderRow = LinearLayout(activity).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT); orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(25, 25, 30, 25); setOnClickListener { abrirCarpetaPlaylist(folderName) } }
            val imgPlaylistCover = ImageView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(130, 130).apply { setMargins(0, 0, 28, 0) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.round20
                setBackgroundColor(Color.parseColor(if (t.isDark) "#2A2A2A" else "#E0E0E0"))
            }
            coverArtManager().bindPlaylistCover(File(baseDir, folderName), imgPlaylistCover, 130)
            val txtFolder = TextView(activity).apply { text = folderName; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; applyContrastingText(t.isDark); layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
            val btnEdit = ImageButton(activity).apply { setImageResource(android.R.drawable.ic_menu_edit); background = null; setColorFilter(if (t.isDark) Color.WHITE else Color.BLACK); setPadding(10, 10, 10, 10); setOnClickListener { mostrarDialogoEditar(folderName) } }
            folderRow.addView(imgPlaylistCover)
            folderRow.addView(txtFolder)
            folderRow.addView(btnEdit)
            folderWrapper.addView(waveView); folderWrapper.addView(folderRow); v.foldersContainer.addView(folderWrapper)
        }
    }

    fun mostrarDialogoCrear() {
        val input = EditText(activity).apply { hint = "Nombre" }
        AlertDialog.Builder(activity)
            .setTitle("Nueva Carpeta")
            .setView(LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(50, 40, 50, 40); addView(input) })
            .setPositiveButton("Crear") { _, _ ->
                val nuevo = input.text.toString().trim()
                if (nuevo.isNotEmpty()) {
                    File(activity.getExternalFilesDir(null), "Base-Musica/$nuevo").mkdirs()
                    loadLocalMusic()
                    Toast.makeText(activity, "Carpeta '$nuevo' creada", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun mostrarDialogoEditar(folderName: String) {
        val input = EditText(activity).apply { setText(folderName) }
        val folderDir = File(getBaseMusicDirectory(), folderName)
        val customCoverFile = File(folderDir, ".playlist_cover.jpg")
        var editDialog: AlertDialog? = null

        val btnCambiarPortada = Button(activity).apply {
            text = "Cambiar portada"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 24, 0, 0) }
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
            setPadding(50, 40, 50, 20)
            addView(input)
            addView(btnCambiarPortada)
            if (customCoverFile.exists()) {
                val btnRestaurarPortada = Button(activity).apply {
                    text = "Usar portada de la 1ª canción"
                    isAllCaps = false
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, 12, 0, 0) }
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

        editDialog = AlertDialog.Builder(activity)
            .setTitle("Editar: $folderName")
            .setView(container)
            .setPositiveButton("Renombrar") { _, _ ->
                val nuevo = input.text.toString().trim()
                if (nuevo.isNotEmpty() && nuevo != folderName) {
                    val old = File(getBaseMusicDirectory(), folderName)
                    val new = File(getBaseMusicDirectory(), nuevo)
                    if (old.exists()) {
                        old.renameTo(new)
                        loadLocalMusic()
                        if (getCurrentPlaylistName() == folderName) {
                            onCurrentPlaylistRenamed(folderName, nuevo)
                        }
                    }
                }
            }
            .setNegativeButton("Borrar") { _, _ ->
                val f = File(getBaseMusicDirectory(), folderName)
                if (f.exists()) {
                    f.listFiles()?.forEach { audioFile ->
                        if (audioFile.isFile) {
                            File(activity.getExternalFilesDir(null), "Base-Videos/${audioFile.nameWithoutExtension}.mp4").delete()
                            File(activity.getExternalFilesDir(null), "Base-Videos/${audioFile.nameWithoutExtension}.vcolors").delete()
                        }
                    }
                    f.deleteRecursively()
                    loadLocalMusic()
                    onFolderDeleted(folderName)
                }
            }
            .setNeutralButton("Cancelar", null)
            .create()
        editDialog?.show()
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
        v.txtFolderTitle.text = folderName
        v.songsListVerticalContainer.removeAllViews()
        v.btnSelectMode.visibility = if (lista.isEmpty()) View.GONE else View.VISIBLE

        var isSelectionMode = false
        val selectedSongs = mutableSetOf<String>()

        fun updateSelectionUI() {
            val t = theme()
            v.btnSelectMode.text = if (isSelectionMode) "CANCELAR" else "SELECCIONAR"
            v.selectionActionsScroll.visibility = if (isSelectionMode && lista.isNotEmpty()) View.VISIBLE else View.GONE

            val allSelected = lista.isNotEmpty() && selectedSongs.size == lista.size
            v.btnSelectAll.text = if (allSelected) "Quitar sel." else "Sel. todo"
            v.btnAddSelectedToPlaylist.visibility = if (isSelectionMode && selectedSongs.isNotEmpty()) View.VISIBLE else View.GONE
            v.btnRenameSelected.visibility = if (isSelectionMode && selectedSongs.size == 1) View.VISIBLE else View.GONE
            v.btnDeleteSelected.visibility = if (isSelectionMode && selectedSongs.isNotEmpty()) View.VISIBLE else View.GONE

            for (i in 0 until v.songsListVerticalContainer.childCount) {
                val row = v.songsListVerticalContainer.getChildAt(i) as? LinearLayout ?: continue
                val songPath = row.tag as? String ?: continue
                val dot = row.getChildAt(2) as? View ?: continue
                if (isSelectionMode) {
                    dot.visibility = View.VISIBLE
                    (dot.background as GradientDrawable).setColor(if (selectedSongs.contains(songPath)) t.accent else Color.TRANSPARENT)
                } else {
                    dot.visibility = View.GONE
                }
            }
        }

        v.btnSelectMode.setOnClickListener {
            isSelectionMode = !isSelectionMode
            if (!isSelectionMode) selectedSongs.clear()
            updateSelectionUI()
        }

        // 1) Seleccionar todo / Deseleccionar todo
        v.btnSelectAll.setOnClickListener {
            if (selectedSongs.size == lista.size) {
                selectedSongs.clear()
            } else {
                selectedSongs.clear()
                selectedSongs.addAll(lista)
            }
            updateSelectionUI()
        }

        // 2) Agregar seleccionadas a otra playlist
        v.btnAddSelectedToPlaylist.setOnClickListener {
            if (selectedSongs.isEmpty()) return@setOnClickListener
            val targetPlaylists = getPlaylistNames()
                .filter { !it.startsWith(".") && !it.equals(folderName, ignoreCase = true) }
                .toMutableList()
            if (targetPlaylists.isEmpty()) {
                listOf("Mi favs", "Para Entrenar", "Música Relax").forEach { defName ->
                    if (!defName.equals(folderName, ignoreCase = true)) targetPlaylists.add(defName)
                }
            }

            AlertDialog.Builder(activity)
                .setTitle("Agregar ${selectedSongs.size} canción(es) a...")
                .setItems(targetPlaylists.toTypedArray()) { _, which ->
                    val destPlaylist = targetPlaylists[which]
                    val songsToCopy = selectedSongs.toList()
                    var copiedCount = 0

                    songsToCopy.forEach { songPath ->
                        addSongToPlaylist(songPath, destPlaylist) { success ->
                            if (success) {
                                copiedCount++
                                if (destPlaylist.contains("fav", ignoreCase = true) || destPlaylist.contains("gustas", ignoreCase = true)) {
                                    if (!isSongLiked(songPath)) {
                                        toggleLike(songPath)
                                    }
                                }
                            }
                            if (copiedCount == songsToCopy.size) {
                                Toast.makeText(activity, "Se agregaron $copiedCount canción(es) a '$destPlaylist'", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    isSelectionMode = false
                    selectedSongs.clear()
                    updateSelectionUI()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        // 3) Editar el nombre si hay exactamente 1 canción seleccionada
        v.btnRenameSelected.setOnClickListener {
            val songPath = selectedSongs.singleOrNull() ?: return@setOnClickListener
            val oldFile = File(songPath)
            if (!oldFile.exists()) {
                Toast.makeText(activity, "No se encontró el archivo original", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val currentDisplayName = oldFile.nameWithoutExtension.replace("_", " ")
            val inputName = EditText(activity).apply {
                setText(currentDisplayName)
                setSelection(text.length)
                hint = "Nuevo nombre de la canción"
            }
            val dialogContainer = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(50, 30, 50, 20)
                addView(inputName)
            }

            AlertDialog.Builder(activity)
                .setTitle("Editar nombre de canción")
                .setView(dialogContainer)
                .setPositiveButton("Guardar") { _, _ ->
                    val cleanName = inputName.text.toString()
                        .replace(Regex("[\\/:*?\"<>|]"), "")
                        .trim()

                    if (cleanName.isEmpty()) {
                        Toast.makeText(activity, "El nombre no puede estar vacío", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }

                    val newFile = File(oldFile.parentFile, "$cleanName.${oldFile.extension}")
                    if (newFile.absolutePath == oldFile.absolutePath) {
                        isSelectionMode = false
                        selectedSongs.clear()
                        updateSelectionUI()
                        return@setPositiveButton
                    }

                    if (newFile.exists()) {
                        Toast.makeText(activity, "Ya existe una canción con ese nombre", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }

                    val oldBaseName = oldFile.nameWithoutExtension
                    if (oldFile.renameTo(newFile)) {
                        LrcManager.recordOriginalTitle(
                            activity,
                            newFile.absolutePath,
                            oldBaseName.replace("_", " ").trim()
                        )
                        // Renombrar carátula externa si existe
                        oldFile.parentFile?.listFiles()?.forEach { f ->
                            if (f.isFile && f.nameWithoutExtension.equals(oldBaseName, ignoreCase = true) &&
                                (f.extension.equals("jpg", true) || f.extension.equals("png", true))
                            ) {
                                f.renameTo(File(f.parentFile, "$cleanName.${f.extension}"))
                            }
                        }
                        // Renombrar videoclip asociado en Base-Videos si existe
                        val videosDir = File(activity.getExternalFilesDir(null), "Base-Videos")
                        if (videosDir.exists()) {
                            videosDir.listFiles()?.forEach { vf ->
                                if (vf.isFile && vf.nameWithoutExtension.equals(oldBaseName, ignoreCase = true)) {
                                    vf.renameTo(File(videosDir, "$cleanName.${vf.extension}"))
                                }
                            }
                        }

                        // Actualizar cola en memoria si la canción estaba cargada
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
                        abrirCarpetaPlaylist(folderName)
                    } else {
                        Toast.makeText(activity, "No se pudo renombrar el archivo", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        // 4) Borrar: 2 opciones (Solo video vs Canción y video) + Confirmación
        v.btnDeleteSelected.setOnClickListener {
            if (selectedSongs.isEmpty()) return@setOnClickListener
            val count = selectedSongs.size
            val opciones = arrayOf(
                "Borrar solo video(s)",
                "Borrar canción(es) y video(s)"
            )

            AlertDialog.Builder(activity)
                .setTitle("Opciones de borrado ($count seleccionada(s))")
                .setItems(opciones) { _, which ->
                    val soloVideo = (which == 0)
                    val tituloConfirm = if (soloVideo) "Confirmar borrado de video" else "Confirmar borrado de canción"
                    val mensajeConfirm = if (soloVideo) {
                        "¿Seguro que deseas eliminar únicamente los videoclips asociados a las $count canción(es) seleccionada(s)? El audio se conservará."
                    } else {
                        "¿Seguro que deseas eliminar permanentemente las $count canción(es) seleccionada(s) y sus videoclips asociados?"
                    }

                    AlertDialog.Builder(activity)
                        .setTitle(tituloConfirm)
                        .setMessage(mensajeConfirm)
                        .setPositiveButton("Confirmar") { _, _ ->
                            val toProcess = selectedSongs.toSet()

                            if (soloVideo) {
                                var videosEliminados = 0
                                for (song in toProcess) {
                                    videosEliminados += deleteAssociatedVideosForSong(File(song))
                                }
                                if (isTvMode()) {
                                    reloadTvVideo()
                                }
                                Toast.makeText(
                                    activity,
                                    if (videosEliminados > 0) "Se eliminaron $videosEliminados videoclip(s)" else "No había videoclips asociados para borrar",
                                    Toast.LENGTH_SHORT
                                ).show()
                                isSelectionMode = false
                                selectedSongs.clear()
                                updateSelectionUI()
                            } else {
                                for (song in toProcess) {
                                    val audioFile = File(song)
                                    val baseName = audioFile.nameWithoutExtension
                                    deleteAssociatedVideosForSong(audioFile)
                                    audioFile.parentFile?.listFiles()?.forEach { f ->
                                        if (f.isFile && f.nameWithoutExtension.equals(baseName, ignoreCase = true) &&
                                            (f.extension.equals("jpg", true) || f.extension.equals("png", true))
                                        ) {
                                            f.delete()
                                        }
                                    }
                                    audioFile.delete()
                                }

                                onSongsDeleted(toProcess)
                                val queue = getPlaylistActual()
                                queue.removeAll(toProcess)
                                updateQueue(queue)

                                loadLocalMusic()
                                reloadMapPlaylists()
                                refreshHomeSections()
                                Toast.makeText(activity, "Canción(es) y videoclip(s) eliminados", Toast.LENGTH_SHORT).show()

                                val restantes = getMapPlaylists()[folderName].orEmpty()
                                if (restantes.isEmpty()) {
                                    isSelectionMode = false
                                    selectedSongs.clear()
                                    v.btnBackFolder.performClick()
                                } else {
                                    abrirCarpetaPlaylist(folderName)
                                }
                            }
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        val t0 = theme()
        lista.forEachIndexed { idx, songPath ->
            val songRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(25, 25, 25, 25)
                background = getGlassDrawable(t0.isDark)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 8, 0, 8) }
                tag = songPath
            }
            val imgCover = ImageView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(130, 130).apply { setMargins(0, 0, 30, 0) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = SharedOutlines.round20
                setBackgroundColor(Color.parseColor(if (t0.isDark) "#2A2A2A" else "#E0E0E0"))
            }
            loadCoverListAsync(songPath, imgCover)
            val txtName = TextView(activity).apply {
                text = songPath.substringAfterLast("/").substringBeforeLast(".").replace("_", " ")
                textSize = 15f
                applyContrastingText(t0.isDark)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val dotSelection = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(40, 40).apply { setMargins(20, 0, 10, 0) }
                background = GradientDrawable().apply { cornerRadius = 20f; setColor(Color.TRANSPARENT); setStroke(4, t0.accentDark) }
                visibility = View.GONE
            }

            songRow.setOnClickListener {
                if (isSelectionMode) {
                    if (selectedSongs.contains(songPath)) selectedSongs.remove(songPath) else selectedSongs.add(songPath)
                    updateSelectionUI()
                } else {
                    playLocalTrackWithQueue(folderName, lista, idx)
                }
            }
            songRow.addView(imgCover)
            songRow.addView(txtName)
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
            playlistNames.add("Mi favs")
            playlistNames.add("Para Entrenar")
            playlistNames.add("Música Relax")
        }

        android.app.AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Agregar canción a...")
            .setItems(playlistNames.toTypedArray()) { _, which ->
                val selectedPlaylist = playlistNames[which]
                addSongToPlaylist(songPath, selectedPlaylist) { success ->
                    if (success) {
                        Toast.makeText(activity, "Agregada a $selectedPlaylist", Toast.LENGTH_SHORT).show()

                        if (selectedPlaylist.contains("fav", ignoreCase = true) || selectedPlaylist.contains("gustas", ignoreCase = true)) {
                            if (!isSongLiked(songPath)) {
                                toggleLike(songPath)
                                markFavButtonLiked()
                            }
                        }
                    } else {
                        Toast.makeText(activity, "Error al agregar archivo", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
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
        val orderedFolders = getMapPlaylists().entries
            .filter { !it.key.startsWith(".") }
            .sortedBy { if (it.key.equals("Mi favs", ignoreCase = true)) 1 else 0 }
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
