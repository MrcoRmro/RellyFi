package com.sdm.music

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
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
    private val getCurrentPlayingPath: () -> String? = { null },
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

    private var ytSearchBar: M3ExpressiveSearchBar? = null
    private var rootCard: LinearLayout? = null
    private var rootCardDrawable: FrostedGlassDrawable? = null
    private var btnDoSearchRef: Button? = null
    private var btnDownloadPlaylistRef: Button? = null
    private var txtQueueStatusRef: TextView? = null
    private var resultContainerRef: LinearLayout? = null
    private var filterChipsRow: LinearLayout? = null
    private var filterChips: List<ExpressiveMorphChip> = emptyList()
    private var channelsGroup: LinearLayout? = null
    private var songsGroup: LinearLayout? = null
    private var activeFilterIndex: Int = 0 // 0=Todo, 1=Canciones, 2=Canales

    /** Filtro local: se engancha al EditText de la pestaña Playlist con addTextChangedListener(...). */
    fun localSearchWatcher(): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            val v = playlistViews()
            val t = theme()
            val query = s.toString().lowercase()
            if (query.isEmpty()) {
                v.scrollFoldersView.visibility = View.VISIBLE
                v.playlistSongsContainer.visibility = View.GONE
            } else {
                v.scrollFoldersView.visibility = View.GONE
                v.playlistSongsContainer.visibility = View.VISIBLE
                v.songsListVerticalContainer.markSkipMonoTree()
                v.songsListVerticalContainer.removeAllViews()
                v.txtFolderTitle.text = "Resultados"
                v.btnPlaylistFavorite.visibility = View.GONE
                v.btnSelectMode.visibility = View.GONE
                v.btnDeleteSelected.visibility = View.GONE

                val results = mutableListOf<String>()
                for ((_, songs) in getMapPlaylists()) {
                    for (song in songs) {
                        if (song.lowercase().contains(query)) results.add(song)
                    }
                }
                val currentPlaying = getCurrentPlayingPath()
                val coverSize = dp(50)
                results.forEachIndexed { idx, songPath ->
                    val isPlaying = currentPlaying != null && songPath == currentPlaying
                    val songRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        tag = songPath
                        markSkipMonoTree()
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, 0, 0, dp(3)) }
                        attachElasticPressFeedback(0.98f)
                        setOnClickListener { playQueue("Búsqueda", results, idx) }
                    }
                    applyM3SegmentedBackground(songRow, idx, results.size, t, ::dp, isActive = isPlaying, outerDp = 22, innerDp = 8)

                    val imgCover = ImageView(activity).apply {
                        layoutParams = LinearLayout.LayoutParams(coverSize, coverSize).apply { marginEnd = dp(12) }
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        clipToOutline = true
                        outlineProvider = SharedOutlines.rounded(dp(14).toFloat())
                        setBackgroundColor(m3ChipBg(t, active = false))
                    }
                    loadCoverListAsync(songPath, imgCover)

                    val txtName = TextView(activity).apply {
                        text = songPath.substringAfterLast("/").substringBeforeLast(".").replace("_", " ")
                        textSize = 14.5f
                        typeface = if (isPlaying) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(neutralPrimaryInk(t))
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    songRow.addView(imgCover)
                    songRow.addView(txtName)
                    v.songsListVerticalContainer.addView(songRow)
                }
            }
        }
    }

    /** Construye el contenedor desplegable de búsqueda con barra cápsula, filtros conectados y filas segmentadas. */
    fun buildSearchView(pageLayoutParams: ViewGroup.LayoutParams): SearchViews {
        val t0 = theme()
        val cardBg = FrostedGlassDrawable().apply { cornerRadius = dp(26).toFloat() }
        rootCardDrawable = cardBg

        val root = LinearLayout(activity).apply {
            layoutParams = pageLayoutParams
            orientation = LinearLayout.VERTICAL
            markSkipMonoTree()
            background = cardBg
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        rootCard = root

        val txtSearchHeader = TextView(activity).apply {
            text = "BUSCAR EN YOUTUBE"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
        }
        val resultContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            markSkipMonoTree()
            setPadding(dp(2), dp(6), dp(2), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
            visibility = View.GONE
        }
        resultContainerRef = resultContainer

        val searchBar = M3ExpressiveSearchBar(
            context = activity,
            dp = ::dp,
            hintText = "Canción, artista o canal...",
            showActionButton = true
        )
        ytSearchBar = searchBar
        val inputYtSearch = searchBar.input.apply {
            imeOptions = EditorInfo.IME_ACTION_SEARCH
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
        root.addView(txtSearchHeader)
        root.addView(searchBar.root, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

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
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat() }
            attachElasticPressFeedback(0.94f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        btnDoSearchRef = btnDoSearch

        val btnDownloadPlaylist = Button(activity).apply {
            text = "Descargar playlist por enlace"
            isAllCaps = false
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = FrostedGlassDrawable().apply { cornerRadius = dp(22).toFloat() }
            attachElasticPressFeedback(0.95f)
            setOnClickListener { mostrarDialogoDescargaPlaylist("") }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.45f).apply {
                marginStart = dp(6)
            }
        }
        btnDownloadPlaylistRef = btnDownloadPlaylist

        buttonsRow.addView(btnDoSearch)
        buttonsRow.addView(btnDownloadPlaylist)

        val txtDownloadQueueStatus = TextView(activity).apply {
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = FrostedGlassDrawable().apply { cornerRadius = dp(18).toFloat() }
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        }
        txtQueueStatusRef = txtDownloadQueueStatus

        root.addView(buttonsRow)
        root.addView(txtDownloadQueueStatus)
        root.addView(resultContainer)

        searchBar.actionBtn?.setOnClickListener { btnDoSearch.performClick() }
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
                channelsGroup = null
                songsGroup = null
                filterChips = emptyList()
                filterChipsRow = null
                activeFilterIndex = 0

                if (channels.isNotEmpty() || songs.isNotEmpty()) {
                    // Grupo conectado de filtros M3 Expressive (Todo | Canciones | Canales)
                    if (channels.isNotEmpty() && songs.isNotEmpty()) {
                        val chipRow = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(10) }
                        }
                        val labels = listOf("Todo", "Canciones", "Canales")
                        val chips = labels.mapIndexed { idx, label ->
                            ExpressiveMorphChip(
                                context = activity,
                                inactiveRadiusPx = dp(10).toFloat(),
                                activeRadiusPx = dp(22).toFloat()
                            ).apply {
                                text = label
                                textSize = 12f
                                setPadding(dp(10), dp(8), dp(10), dp(8))
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    if (idx > 0) marginStart = dp(4)
                                }
                                setSelectedState(idx == activeFilterIndex, t, animate = false)
                                setOnClickListener {
                                    activeFilterIndex = idx
                                    updateFilterState(theme())
                                }
                            }
                        }
                        chips.forEach { chipRow.addView(it) }
                        filterChipsRow = chipRow
                        filterChips = chips
                        resultContainer.addView(chipRow)
                    }

                    if (channels.isNotEmpty()) {
                        val chSection = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                        }
                        chSection.addView(TextView(activity).apply {
                            text = "CANALES"
                            textSize = 11f
                            letterSpacing = 0.10f
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(dp(4), dp(2), dp(4), dp(6))
                            setTextColor(neutralPrimaryInk(t))
                        })

                        channels.forEachIndexed { idx, ch ->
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
                                ).apply { setMargins(0, 0, 0, dp(3)) }
                                attachElasticPressFeedback(0.98f)
                            }
                            applyM3SegmentedBackground(chRow, idx, channels.size, t, ::dp, isActive = false, outerDp = 22, innerDp = 8)

                            val avatarSize = dp(46)
                            val imgAvatar = ImageView(activity).apply {
                                layoutParams = LinearLayout.LayoutParams(avatarSize, avatarSize).apply {
                                    marginEnd = dp(12)
                                }
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                clipToOutline = true
                                outlineProvider = SharedOutlines.oval
                                setBackgroundColor(m3ChipBg(t, active = false))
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
                                setTextColor(neutralPrimaryInk(t))
                            }
                            val handleHint = chUrl.substringAfter("youtube.com/", "").ifBlank { "Canal de YouTube" }
                            val txtChSub = TextView(activity).apply {
                                text = "Canal · $handleHint"
                                textSize = 11.5f
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setTextColor(neutralSecondaryInk(t, 0.74f))
                            }
                            textCol.addView(txtChName)
                            textCol.addView(txtChSub)

                            val badgeFill = m3ChipBg(t, active = false)
                            val badgeOpen = TextView(activity).apply {
                                text = "Ver canal ›"
                                textSize = 11.5f
                                typeface = Typeface.DEFAULT_BOLD
                                setPadding(dp(11), dp(6), dp(11), dp(6))
                                applyFrostedGlassSurface(
                                    view = this,
                                    t = t,
                                    dp = ::dp,
                                    cornerDp = 16f,
                                    fillColor = badgeFill
                                )
                                setTextColor(neutralPrimaryInk(t))
                            }

                            chRow.setOnClickListener {
                                onOpenArtistChannel(chTitle, chUrl, chAvatar)
                            }
                            chRow.addView(imgAvatar)
                            chRow.addView(textCol)
                            chRow.addView(badgeOpen)
                            chSection.addView(chRow)
                        }
                        channelsGroup = chSection
                        resultContainer.addView(chSection)
                    }

                    if (songs.isNotEmpty()) {
                        val sSection = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                        }
                        sSection.addView(TextView(activity).apply {
                            text = "CANCIONES"
                            textSize = 11f
                            letterSpacing = 0.10f
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(dp(4), if (channels.isNotEmpty()) dp(10) else dp(2), dp(4), dp(6))
                            setTextColor(neutralPrimaryInk(t))
                        })

                        songs.forEachIndexed { idx, data ->
                            val row = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(dp(10), dp(10), dp(10), dp(10))
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { setMargins(0, 0, 0, dp(3)) }
                                attachElasticPressFeedback(0.98f)
                            }
                            applyM3SegmentedBackground(row, idx, songs.size, t, ::dp, isActive = false, outerDp = 22, innerDp = 8)

                            val thumbSize = dp(48)
                            val img = ImageView(activity).apply {
                                layoutParams = LinearLayout.LayoutParams(thumbSize, thumbSize).apply {
                                    marginEnd = dp(12)
                                }
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                clipToOutline = true
                                outlineProvider = SharedOutlines.rounded(dp(14).toFloat())
                                setBackgroundColor(m3ChipBg(t, active = false))
                            }
                            val thumbUrl = data["thumbnail"] ?: ""
                            loadExternalImageAsync(thumbUrl, img)

                            val titleText = data["title"] ?: ""
                            val txt = TextView(activity).apply {
                                text = titleText
                                textSize = 14f
                                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                                setTextColor(neutralPrimaryInk(t))
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    marginEnd = dp(8)
                                }
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                            }
                            val btnDl = ImageButton(activity).apply {
                                contentDescription = "Descargar canción"
                                setImageResource(R.drawable.ic_m3_download)
                                scaleType = ImageView.ScaleType.CENTER_INSIDE
                                applyFrostedGlassSurface(
                                    view = this,
                                    t = t,
                                    dp = ::dp,
                                    cornerDp = 18f,
                                    fillColor = m3ChipBg(t, active = false)
                                )
                                setPadding(dp(8), dp(8), dp(8), dp(8))
                                setColorFilter(neutralPrimaryInk(t))
                                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                                attachElasticPressFeedback(0.88f)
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
                            sSection.addView(row)
                        }
                        songsGroup = sSection
                        resultContainer.addView(sSection)
                    }

                    updateFilterState(t)
                    resultContainer.visibility = View.VISIBLE
                } else {
                    Toast.makeText(activity, "No se encontró nada", Toast.LENGTH_SHORT).show()
                }
                btnDoSearch.text = "Buscar"
                btnDoSearch.isEnabled = true
            }
        }

        applyTheme(t0)
        return SearchViews(root, txtSearchHeader, inputYtSearch, btnDoSearch, btnDownloadPlaylist, txtDownloadQueueStatus, resultContainer)
    }

    private fun updateFilterState(t: ThemeColors) {
        filterChips.forEachIndexed { idx, chip ->
            chip.setSelectedState(idx == activeFilterIndex, t)
        }
        channelsGroup?.visibility = when (activeFilterIndex) {
            0, 2 -> View.VISIBLE
            else -> View.GONE
        }
        songsGroup?.visibility = when (activeFilterIndex) {
            0, 1 -> View.VISIBLE
            else -> View.GONE
        }
    }

    fun applyTheme(t: ThemeColors) {
        val primaryInk = neutralPrimaryInk(t)
        val secondaryInk = neutralSecondaryInk(t, 0.74f)

        rootCardDrawable?.apply {
            cornerRadius = dp(26).toFloat()
            setColor(m3SurfaceContainer(t))
            setStroke(0, Color.TRANSPARENT)
        }
        ytSearchBar?.applyTheme(t)

        btnDoSearchRef?.apply {
            (background as? GradientDrawable)?.setColor(neutralInvertedBg(t))
            setTextColor(neutralInvertedInk(t))
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        btnDownloadPlaylistRef?.apply {
            applyFrostedGlassSurface(
                view = this,
                t = t,
                dp = ::dp,
                cornerDp = 22f,
                fillColor = m3ChipBg(t, active = false)
            )
            setTextColor(primaryInk)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        txtQueueStatusRef?.apply {
            applyFrostedGlassSurface(
                view = this,
                t = t,
                dp = ::dp,
                cornerDp = 18f,
                fillColor = m3ChipBg(t, active = false)
            )
            setTextColor(primaryInk)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        filterChips.forEachIndexed { idx, chip ->
            chip.setSelectedState(idx == activeFilterIndex, t, animate = false)
        }

        channelsGroup?.let { group ->
            (group.getChildAt(0) as? TextView)?.apply {
                setTextColor(primaryInk)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            val count = (group.childCount - 1).coerceAtLeast(0)
            for (i in 1 until group.childCount) {
                val row = group.getChildAt(i) as? LinearLayout ?: continue
                applyM3SegmentedBackground(row, i - 1, count, t, ::dp, isActive = false, outerDp = 22, innerDp = 8)
                val textCol = row.getChildAt(1) as? LinearLayout
                (textCol?.getChildAt(0) as? TextView)?.setTextColor(primaryInk)
                (textCol?.getChildAt(1) as? TextView)?.setTextColor(secondaryInk)
                val badgeFill = m3ChipBg(t, active = false)
                (row.getChildAt(2) as? TextView)?.apply {
                    applyFrostedGlassSurface(
                        view = this,
                        t = t,
                        dp = ::dp,
                        cornerDp = 16f,
                        fillColor = badgeFill
                    )
                    setTextColor(primaryInk)
                }
            }
        }

        songsGroup?.let { group ->
            (group.getChildAt(0) as? TextView)?.apply {
                setTextColor(primaryInk)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            val count = (group.childCount - 1).coerceAtLeast(0)
            for (i in 1 until group.childCount) {
                val row = group.getChildAt(i) as? LinearLayout ?: continue
                applyM3SegmentedBackground(row, i - 1, count, t, ::dp, isActive = false, outerDp = 22, innerDp = 8)
                (row.getChildAt(1) as? TextView)?.setTextColor(primaryInk)
                (row.getChildAt(2) as? ImageButton)?.apply {
                    applyFrostedGlassSurface(
                        view = this,
                        t = t,
                        dp = ::dp,
                        cornerDp = 18f,
                        fillColor = m3ChipBg(t, active = false)
                    )
                    setColorFilter(primaryInk)
                }
            }
        }
    }
}

