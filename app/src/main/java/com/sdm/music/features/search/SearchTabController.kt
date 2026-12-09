package com.sdm.music

import android.app.Activity
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.io.File

/** Vistas de la pestaña Buscar (MainActivity las asigna a sus propiedades lateinit). */
class SearchViews(
    val root: LinearLayout,
    val header: TextView,
    val inputYtSearch: EditText,
    val btnDoSearch: Button,
    val btnDownloadPlaylist: Button,
    val txtDownloadQueueStatus: TextView,
    val resultContainer: LinearLayout
)

class SearchTabController(
    private val activity: Activity,
    private val scope: LifecycleCoroutineScope,
    private val theme: () -> ThemeColors,
    private val contentFrame: () -> View?,
    private val playlistViews: () -> PlaylistsViews,
    private val getMapPlaylists: () -> Map<String, List<String>>,
    private val loadCoverListAsync: (String, ImageView) -> Unit,
    private val loadExternalImageAsync: (String, ImageView) -> Unit,
    private val playQueue: (label: String, queue: MutableList<String>, index: Int) -> Unit,
    private val mostrarDialogoDescargaPlaylist: (String) -> Unit,
    private val reproducirDesdeYoutube: (vid: String, vtitle: String, vthumb: String, origen: String, irAInicio: Boolean) -> Unit,
    private val loadLocalMusic: () -> Unit,
    private val downloadSingleTrack: (url: String, folder: String, onResult: (Boolean) -> Unit) -> Unit,
    private val autoDownloadMatchingVideo: (String, File) -> Unit,
    private val onOpenArtistChannel: (artistName: String, channelUrl: String, avatarUrl: String) -> Unit = { _, _, _ -> }
) {

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    /** Filtro local: se engancha al EditText de la pestaña Playlist con addTextChangedListener(...). */
    fun localSearchWatcher(): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            val v = playlistViews()
            val t = theme()
            val query = s.toString().lowercase()
            if (query.isEmpty()) {
                v.scrollFoldersView.visibility = View.VISIBLE; v.playlistSongsContainer.visibility = View.GONE
            } else {
                v.scrollFoldersView.visibility = View.GONE; v.playlistSongsContainer.visibility = View.VISIBLE; v.songsListVerticalContainer.removeAllViews(); v.txtFolderTitle.text = "Resultados"; v.btnSelectMode.visibility = View.GONE; v.btnDeleteSelected.visibility = View.GONE
                val results = mutableListOf<String>()
                for ((_, songs) in getMapPlaylists()) { for (song in songs) { if (song.lowercase().contains(query)) results.add(song) } }
                results.forEachIndexed { idx, songPath ->
                    val songRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(25, 25, 25, 25); background = getGlassDrawable(t.isDark); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 8, 0, 8) }; setOnClickListener { playQueue("Búsqueda", results, idx) } }
                    val imgCover = ImageView(activity).apply { layoutParams = LinearLayout.LayoutParams(130, 130).apply { setMargins(0, 0, 30, 0) }; scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; outlineProvider = object : ViewOutlineProvider() { override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, 20f) } }; setBackgroundColor(Color.parseColor(if (t.isDark) "#2A2A2A" else "#E0E0E0")) }
                    loadCoverListAsync(songPath, imgCover)
                    val txtName = TextView(activity).apply { text = songPath.substringAfterLast("/").substringBeforeLast(".").replace("_", " "); textSize = 15f; applyContrastingText(t.isDark); layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
                    songRow.addView(imgCover); songRow.addView(txtName); v.songsListVerticalContainer.addView(songRow)
                }
            }
        }
    }

    /** Construye el rectángulo de búsqueda desplegable: barra arriba + 2 botones abajo + canales y canciones. */
    fun buildSearchView(pageLayoutParams: ViewGroup.LayoutParams): SearchViews {
        val root = LinearLayout(activity).apply {
            layoutParams = pageLayoutParams
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val txtSearchHeader = TextView(activity).apply {
            text = "BUSCAR EN YOUTUBE"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
        }
        val resultContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(10), 0, 0) }
            visibility = View.GONE
        }
        val inputYtSearch = EditText(activity).apply {
            hint = "Canción, artista o canal..."
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            textSize = 14f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (s.toString().trim().isEmpty()) {
                        resultContainer.removeAllViews()
                        resultContainer.visibility = View.GONE
                    }
                }
            })
        }

        val buttonsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val btnDoSearch = Button(activity).apply {
            text = "Buscar"
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(10), dp(11), dp(10), dp(11))
            background = getGlassDrawable(theme().isDark)
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { marginEnd = dp(6) }
        }

        val btnDownloadPlaylist = Button(activity).apply {
            text = "Descargar playlist por enlace"
            isAllCaps = false
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(10), dp(11), dp(10), dp(11))
            background = getGlassDrawable(theme().isDark)
            setOnClickListener { mostrarDialogoDescargaPlaylist("") }
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1.45f
            ).apply { marginStart = dp(6) }
        }

        buttonsRow.addView(btnDoSearch)
        buttonsRow.addView(btnDownloadPlaylist)

        val txtDownloadQueueStatus = TextView(activity).apply {
            textSize = 12.5f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        }

        root.addView(txtSearchHeader)
        root.addView(inputYtSearch)
        root.addView(buttonsRow)
        root.addView(txtDownloadQueueStatus)
        root.addView(resultContainer)

        inputYtSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                btnDoSearch.performClick()
                true
            } else {
                false
            }
        }

        btnDoSearch.setOnClickListener {
            val q = inputYtSearch.text.toString().trim()
            if (q.isEmpty()) return@setOnClickListener

            if (q.contains("list=", ignoreCase = true) || q.contains("playlist", ignoreCase = true)) {
                mostrarDialogoDescargaPlaylist(q)
                return@setOnClickListener
            }

            btnDoSearch.text = "Buscando..."
            btnDoSearch.isEnabled = false
            scope.launch {
                val t = theme()
                val repo = YtDlpRepository(activity)
                val channelsDeferred = async { repo.searchChannels(q, 3) }
                val songsDeferred = async { repo.searchYoutube(q, 6) }
                val channels = channelsDeferred.await()
                val songs = songsDeferred.await()

                resultContainer.removeAllViews()
                if (channels.isNotEmpty() || songs.isNotEmpty()) {
                    if (channels.isNotEmpty()) {
                        val lblChannels = TextView(activity).apply {
                            text = "CANALES"
                            textSize = 11.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(dp(4), dp(2), dp(4), dp(6))
                            applyContrastingText(t.isDark)
                        }
                        resultContainer.addView(lblChannels)

                        for (ch in channels) {
                            val chTitle = ch["title"].orEmpty()
                            val chUrl = ch["url"].orEmpty()
                            val chAvatar = ch["thumbnail"].orEmpty()

                            val chRow = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(dp(12), dp(10), dp(12), dp(10))
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { setMargins(0, dp(3), 0, dp(5)) }
                                background = getGlassDrawable(t.isDark)
                            }

                            val avatarSize = dp(48)
                            val imgAvatar = ImageView(activity).apply {
                                layoutParams = LinearLayout.LayoutParams(avatarSize, avatarSize).apply {
                                    marginEnd = dp(12)
                                }
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                clipToOutline = true
                                outlineProvider = object : ViewOutlineProvider() {
                                    override fun getOutline(view: View, outline: Outline) {
                                        outline.setOval(0, 0, view.width, view.height)
                                    }
                                }
                                setBackgroundColor(Color.parseColor(if (t.isDark) "#2E2E38" else "#DCDCE4"))
                            }
                            if (chAvatar.isNotBlank()) {
                                loadExternalImageAsync(chAvatar, imgAvatar)
                            }

                            val textCol = LinearLayout(activity).apply {
                                orientation = LinearLayout.VERTICAL
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    marginEnd = dp(8)
                                }
                            }
                            val txtChName = TextView(activity).apply {
                                text = chTitle
                                textSize = 14.5f
                                typeface = Typeface.DEFAULT_BOLD
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                applyContrastingText(t.isDark)
                            }
                            val handleHint = chUrl.substringAfter("youtube.com/", "").ifBlank { "Canal de YouTube" }
                            val txtChSub = TextView(activity).apply {
                                text = "Canal • $handleHint"
                                textSize = 11.5f
                                alpha = 0.75f
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                applyContrastingText(t.isDark)
                            }
                            textCol.addView(txtChName)
                            textCol.addView(txtChSub)

                            val badgeOpen = TextView(activity).apply {
                                text = "Ver canal ›"
                                textSize = 11.5f
                                typeface = Typeface.DEFAULT_BOLD
                                setPadding(dp(10), dp(5), dp(10), dp(5))
                                background = GradientDrawable().apply {
                                    cornerRadius = dp(14).toFloat()
                                    setColor(Color.parseColor(if (t.isDark) "#26FFFFFF" else "#1A000000"))
                                }
                                applyContrastingText(t.isDark)
                            }

                            chRow.setOnClickListener {
                                onOpenArtistChannel(chTitle, chUrl, chAvatar)
                            }
                            chRow.addView(imgAvatar)
                            chRow.addView(textCol)
                            chRow.addView(badgeOpen)
                            resultContainer.addView(chRow)
                        }
                    }

                    if (songs.isNotEmpty()) {
                        val lblSongs = TextView(activity).apply {
                            text = "CANCIONES"
                            textSize = 11.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(dp(4), if (channels.isNotEmpty()) dp(10) else dp(2), dp(4), dp(6))
                            applyContrastingText(t.isDark)
                        }
                        resultContainer.addView(lblSongs)

                        for (data in songs) {
                            val row = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(dp(10), dp(10), dp(10), dp(10))
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { setMargins(0, dp(3), 0, dp(4)) }
                                background = getGlassDrawable(t.isDark)
                            }
                            val thumbSize = dp(48)
                            val img = ImageView(activity).apply {
                                layoutParams = LinearLayout.LayoutParams(thumbSize, thumbSize).apply {
                                    marginEnd = dp(12)
                                }
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                clipToOutline = true
                                outlineProvider = object : ViewOutlineProvider() {
                                    override fun getOutline(view: View, outline: Outline) {
                                        outline.setRoundRect(0, 0, view.width, view.height, 18f)
                                    }
                                }
                                setBackgroundColor(Color.parseColor(if (t.isDark) "#2A2A2A" else "#E0E0E0"))
                            }
                            val thumbUrl = data["thumbnail"] ?: ""
                            loadExternalImageAsync(thumbUrl, img)

                            val titleText = data["title"] ?: ""
                            val txt = TextView(activity).apply {
                                text = titleText
                                textSize = 14f
                                applyContrastingText(t.isDark)
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    marginEnd = dp(8)
                                }
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                            }
                            val btnDl = ImageButton(activity).apply {
                                setImageResource(android.R.drawable.stat_sys_download)
                                background = null
                                setPadding(dp(8), dp(6), dp(8), dp(6))
                                setColorFilter(if (t.isDark) Color.WHITE else Color.BLACK)
                            }

                            btnDl.setOnClickListener {
                                val ytId = data["id"] ?: ""
                                val ytUrl = "https://www.youtube.com/watch?v=$ytId"
                                Toast.makeText(activity, "Iniciando descarga...", Toast.LENGTH_SHORT).show()
                                val destFolder = File(activity.getExternalFilesDir(null), "Base-Musica/Recien agregados")
                                if (!destFolder.exists()) { destFolder.mkdirs() }
                                loadLocalMusic()
                                downloadSingleTrack(ytUrl, "Recien agregados") { success ->
                                    if (success) {
                                        autoDownloadMatchingVideo(ytUrl, destFolder)
                                        Toast.makeText(activity, "¡Descarga completa!", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(activity, "Error en descarga", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            row.setOnClickListener {
                                val ytId = data["id"] ?: ""
                                if (ytId.isNotEmpty()) {
                                    reproducirDesdeYoutube(ytId, titleText, thumbUrl, "Búsqueda YouTube", true)
                                }
                            }
                            row.addView(img)
                            row.addView(txt)
                            row.addView(btnDl)
                            resultContainer.addView(row)
                        }
                    }

                    contentFrame()?.applyMonoTextTree(t.isDark)
                    resultContainer.visibility = View.VISIBLE
                } else {
                    Toast.makeText(activity, "No se encontró nada", Toast.LENGTH_SHORT).show()
                }
                btnDoSearch.text = "Buscar"
                btnDoSearch.isEnabled = true
            }
        }

        return SearchViews(root, txtSearchHeader, inputYtSearch, btnDoSearch, btnDownloadPlaylist, txtDownloadQueueStatus, resultContainer)
    }
}
