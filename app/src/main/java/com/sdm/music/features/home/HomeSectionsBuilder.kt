package com.sdm.music

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.*
import java.io.File

class HomeSectionsBuilder(
    private val context: Context,
    private val coverArtManager: CoverArtManager,
    private val statsManager: UsageStatsManager,
    private val dp: (Int) -> Int
) {
    interface Callbacks {
        fun onOpenPlaylist(folder: File)
        fun onEditPlaylistCover(folder: File, imageView: ImageView)
        fun onPlayTrack(trackFile: File, queueContext: List<File>)
        fun onEditTrackCover(trackFile: File, imageView: ImageView)
        fun onOpenArtistChannel(artist: UsageStatsManager.ArtistStat)
        fun onPlayRecommendation(videoId: String, title: String, thumbnailUrl: String) {}
    }

    /**
     * Grilla 3x2 de Playlists (3 filas x 2 columnas = 6 tarjetas compactas tipo pill con portada).
     */
    fun buildPlaylistsGrid3x2(
        folders: List<File>,
        accentColor: Int,
        callbacks: Callbacks
    ): LinearLayout {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(14)) }
        }

        wrapper.addView(createSectionHeader("TUS PLAYLISTS", accentColor))

        val topSix = statsManager.getTopPlaylists(folders, 6)
        val rows = topSix.chunked(2)

        for (pair in rows) {
            val rowLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(4), 0, dp(4)) }
            }

            for (i in 0 until 2) {
                val folder = pair.getOrNull(i)
                if (folder == null) {
                    rowLayout.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                            if (i == 0) marginEnd = dp(6) else marginStart = dp(6)
                        }
                    })
                    continue
                }

                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = FrostedGlassDrawable().apply {
                        cornerRadius = dp(18).toFloat()
                        setColor(Color.argb(64, 0, 0, 0))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, dp(60), 1f).apply {
                        if (i == 0) marginEnd = dp(5) else marginStart = dp(5)
                    }
                    clipToOutline = true
                    outlineProvider = ViewOutlineProvider.BACKGROUND
                    attachElasticPressFeedback(0.97f)
                }

                val img = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(dp(50), dp(50)).apply {
                        marginStart = dp(5)
                    }
                    clipToOutline = true
                    outlineProvider = SharedOutlines.rounded(dp(14).toFloat())
                }
                coverArtManager.bindPlaylistCover(folder, img, dp(50))

                val info = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(4), dp(8), dp(4))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }

                val count = folder.listFiles { f ->
                    f.isFile && f.extension.lowercase() in setOf("mp4", "mp3", "m4a", "opus", "ogg", "flac", "wav")
                }?.size ?: 0

                info.addView(TextView(context).apply {
                    text = folder.name
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                info.addView(TextView(context).apply {
                    text = "$count pistas"
                    textSize = 11f
                    setTextColor(Color.argb(175, 255, 255, 255))
                    maxLines = 1
                })

                card.addView(img)
                card.addView(info)

                card.setOnClickListener { callbacks.onOpenPlaylist(folder) }
                card.setOnLongClickListener {
                    callbacks.onEditPlaylistCover(folder, img)
                    true
                }

                rowLayout.addView(card)
            }
            wrapper.addView(rowLayout)
        }
        return wrapper
    }

    private val recsGridTag = "recs_grid_4x2"
    private val tagRecCard = "rec_card"
    private val tagRecPlaceholder = "rec_placeholder"
    private val tagRecSpacer = "rec_spacer"

    /**
     * Grilla 4x2 de Recomendaciones.
     * Fila 1: 3 mas escuchadas + 1 nunca escuchada (locales). Fila 2: 4 recomendaciones remotas.
     * row2 == null -> placeholders (cargando); row2 vacia -> sin Fila 2.
     * El badge es SIEMPRE el hijo indice 2 de cada tarjeta (applyThemeToHomeSections depende de eso).
     */
    fun buildRecommendationsGrid4x2(
        row1: List<RecItem>,
        row2: List<RecItem>?,
        accentColor: Int,
        callbacks: Callbacks,
        loadRemoteImage: (String, ImageView) -> Unit
    ): LinearLayout {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tag = recsGridTag
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(16)) }
        }
        wrapper.addView(createSectionHeader("RECOMENDADO PARA VOS", accentColor))
        val localQueue = row1.mapNotNull { it.localFile }
        wrapper.addView(createRecRow(row1, false, accentColor, localQueue, callbacks, loadRemoteImage))
        if (row2 == null || row2.isNotEmpty()) {
            wrapper.addView(createRecRow(row2 ?: emptyList(), row2 == null, accentColor, localQueue, callbacks, loadRemoteImage))
        }
        return wrapper
    }

    /**
     * Actualiza EN SITIO una grilla 4x2 ya montada (textos, portadas, listeners). Devuelve false si la
     * vista no es una grilla 4x2 valida (el llamador debe reconstruirla).
     * forceCovers = true vuelve a enlazar las portadas aunque no hayan cambiado (tras editar una portada).
     */
    fun updateRecommendationsGrid4x2(
        wrapper: LinearLayout,
        row1: List<RecItem>,
        row2: List<RecItem>?,
        accentColor: Int,
        callbacks: Callbacks,
        loadRemoteImage: (String, ImageView) -> Unit,
        forceCovers: Boolean = false
    ): Boolean {
        if (wrapper.tag != recsGridTag || wrapper.childCount < 2) return false
        val rowOneView = wrapper.getChildAt(1) as? LinearLayout ?: return false
        (wrapper.getChildAt(0) as? TextView)?.setTextColor(accentColor)

        val localQueue = row1.mapNotNull { it.localFile }
        bindRecRow(rowOneView, row1, false, accentColor, localQueue, callbacks, loadRemoteImage, forceCovers)

        val wantRow2 = row2 == null || row2.isNotEmpty()
        val rowTwoView = if (wrapper.childCount > 2) wrapper.getChildAt(2) as? LinearLayout else null
        when {
            wantRow2 && rowTwoView == null ->
                wrapper.addView(createRecRow(row2 ?: emptyList(), row2 == null, accentColor, localQueue, callbacks, loadRemoteImage))
            !wantRow2 && rowTwoView != null ->
                wrapper.removeViewAt(2)
            wantRow2 && rowTwoView != null ->
                bindRecRow(rowTwoView, row2 ?: emptyList(), row2 == null, accentColor, localQueue, callbacks, loadRemoteImage, forceCovers)
        }
        return true
    }

    private fun newRecRow(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(4), 0, dp(4)) }
    }

    private fun createRecRow(
        items: List<RecItem>,
        loading: Boolean,
        accentColor: Int,
        localQueue: List<File>,
        callbacks: Callbacks,
        loadRemoteImage: (String, ImageView) -> Unit
    ): LinearLayout {
        val row = newRecRow()
        for (i in 0 until 4) {
            row.addView(createRecCell(items.getOrNull(i), loading, accentColor, localQueue, callbacks, loadRemoteImage))
        }
        return row
    }

    private fun createRecCell(
        item: RecItem?,
        loading: Boolean,
        accentColor: Int,
        localQueue: List<File>,
        callbacks: Callbacks,
        loadRemoteImage: (String, ImageView) -> Unit
    ): View = when {
        item != null -> createRecCard(item, accentColor, localQueue, callbacks, loadRemoteImage)
        loading -> createRecPlaceholder()
        else -> createRecSpacer()
    }

    private fun bindRecRow(
        row: LinearLayout,
        items: List<RecItem>,
        loading: Boolean,
        accentColor: Int,
        localQueue: List<File>,
        callbacks: Callbacks,
        loadRemoteImage: (String, ImageView) -> Unit,
        forceCovers: Boolean
    ) {
        for (i in 0 until 4) {
            val item = items.getOrNull(i)
            val current = row.getChildAt(i)
            val wantTag = when {
                item != null -> tagRecCard
                loading -> tagRecPlaceholder
                else -> tagRecSpacer
            }
            if (current != null && current.tag == wantTag) {
                if (item != null) {
                    bindRecCard(current as FrameLayout, item, accentColor, localQueue, callbacks, loadRemoteImage, forceCovers)
                }
            } else {
                val fresh = createRecCell(item, loading, accentColor, localQueue, callbacks, loadRemoteImage)
                if (current != null) row.removeViewAt(i)
                row.addView(fresh, i)
            }
        }
    }

    private fun createRecSpacer(): View = View(context).apply {
        tag = tagRecSpacer
        layoutParams = LinearLayout.LayoutParams(0, dp(124), 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
    }

    private fun createRecPlaceholder(): FrameLayout = FrameLayout(context).apply {
        tag = tagRecPlaceholder
        background = FrostedGlassDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(Color.argb(28, 255, 255, 255))
        }
        layoutParams = LinearLayout.LayoutParams(0, dp(126), 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
        addView(TextView(context).apply {
            text = "…"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.argb(180, 255, 255, 255))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        })
    }

    /** Estructura fija: hijo 0 portada, 1 scrim, 2 badge, 3 cuadro de textos (titulo, artista). */
    private fun createRecCard(
        item: RecItem,
        accentColor: Int,
        localQueue: List<File>,
        callbacks: Callbacks,
        loadRemoteImage: (String, ImageView) -> Unit
    ): FrameLayout {
        val card = FrameLayout(context).apply {
            tag = tagRecCard
            background = FrostedGlassDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.argb(40, 0, 0, 0))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(126), 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
            clipToOutline = true
            outlineProvider = SharedOutlines.rounded(dp(18).toFloat())
            attachElasticPressFeedback(0.95f)
        }

        val cover = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val scrim = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(35, 0, 0, 0), Color.argb(225, 10, 10, 14))
            )
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val badge = TextView(context).apply {
            textSize = 8f
            maxLines = 1
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(5), dp(2), dp(5), dp(2))
            background = GradientDrawable().apply { cornerRadius = dp(8).toFloat() }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(dp(6), dp(6), 0, 0) }
        }
        val titleTv = TextView(context).apply {
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val artistTv = TextView(context).apply {
            textSize = 9f
            setTextColor(Color.argb(190, 255, 255, 255))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val textBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(7), dp(4), dp(7), dp(7))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            addView(titleTv)
            addView(artistTv)
        }

        card.addView(cover)
        card.addView(scrim)
        card.addView(badge)
        card.addView(textBox)

        bindRecCard(card, item, accentColor, localQueue, callbacks, loadRemoteImage, true)
        return card
    }

    private fun bindRecCard(
        card: FrameLayout,
        item: RecItem,
        accentColor: Int,
        localQueue: List<File>,
        callbacks: Callbacks,
        loadRemoteImage: (String, ImageView) -> Unit,
        forceCover: Boolean
    ) {
        val cover = card.getChildAt(0) as ImageView
        val badge = card.getChildAt(2) as TextView
        val textBox = card.getChildAt(3) as LinearLayout
        val titleTv = textBox.getChildAt(0) as TextView
        val artistTv = textBox.getChildAt(1) as TextView

        badge.text = item.badge
        val invertedInk = bestOnColor(accentColor)
        badge.setTextColor(invertedInk)
        (badge.background as? GradientDrawable)?.setColor(accentColor)

        titleTv.text = item.title
        val showArtist = item.artist.isNotBlank() && !item.artist.equals("Artista local", ignoreCase = true)
        artistTv.text = if (showArtist) item.artist else ""
        artistTv.visibility = if (showArtist) View.VISIBLE else View.GONE

        val localFile = item.localFile
        val sourceKey = localFile?.absolutePath ?: item.thumbnailUrl
        if (forceCover || cover.tag != sourceKey) {
            cover.tag = sourceKey
            if (localFile != null) {
                cover.setBackgroundColor(Color.TRANSPARENT)
                coverArtManager.bindTrackCover(localFile, cover, dp(180))
            } else {
                cover.setImageDrawable(null)
                cover.setBackgroundColor(Color.argb(60, 255, 255, 255))
                loadRemoteImage(item.thumbnailUrl, cover)
            }
        }

        val videoId = item.videoId
        if (localFile != null) {
            card.setOnClickListener { callbacks.onPlayTrack(localFile, localQueue) }
            card.setOnLongClickListener { callbacks.onEditTrackCover(localFile, cover); true }
        } else {
            card.setOnLongClickListener(null)
            card.isLongClickable = false
            if (!videoId.isNullOrBlank()) {
                card.setOnClickListener { callbacks.onPlayRecommendation(videoId, item.rawTitle, item.thumbnailUrl) }
            } else {
                card.setOnClickListener(null)
                card.isClickable = false
            }
        }
    }






    /**
     * Grilla 2x3 de Artistas Principales (2 filas x 3 columnas = 6 canales únicos).
     */
    fun buildArtistsGrid2x3(
        allTracks: List<File>,
        accentColor: Int,
        callbacks: Callbacks,
        onBindChannelAvatar: ((artistName: String, avatarView: ImageView, fallbackTrack: File?) -> Unit)? = null
    ): LinearLayout {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(16)) }
        }

        wrapper.addView(createSectionHeader("TUS ARTISTAS PRINCIPALES", accentColor))

        val topArtists = statsManager.getTopArtists(allTracks, 6)
        val rows = topArtists.chunked(3)
        val avatarSize = dp(74)

        for (triplet in rows) {
            val rowLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(8), 0, dp(6)) }
            }

            for (colIdx in 0 until 3) {
                val artistStat = triplet.getOrNull(colIdx)
                if (artistStat == null) {
                    rowLayout.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, avatarSize, 1f).apply {
                            setMargins(dp(4), 0, dp(4), 0)
                        }
                    })
                    continue
                }

                val itemCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    attachElasticPressFeedback(0.94f)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(4), 0, dp(4), 0)
                    }
                }

                val avatar = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(avatarSize, avatarSize)
                    clipToOutline = true
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) {
                            outline.setOval(0, 0, avatarSize, avatarSize)
                        }
                    }
                }
                coverArtManager.bindArtistCover(
                    artistStat.artistName,
                    artistStat.tracks.firstOrNull(),
                    avatar,
                    avatarSize
                )
                onBindChannelAvatar?.invoke(artistStat.artistName, avatar, artistStat.tracks.firstOrNull())

                val nameTv = TextView(context).apply {
                    text = artistStat.artistName
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(6), 0, 0)
                }

                val subTv = TextView(context).apply {
                    text = "Canal YT"
                    textSize = 10f
                    setTextColor(Color.argb(170, 255, 255, 255))
                    gravity = Gravity.CENTER
                    maxLines = 1
                }

                itemCol.addView(avatar)
                itemCol.addView(nameTv)
                itemCol.addView(subTv)
                itemCol.setOnClickListener { callbacks.onOpenArtistChannel(artistStat) }

                rowLayout.addView(itemCol)
            }

            wrapper.addView(rowLayout)
        }

        return wrapper
    }

    /**
     * Vista de Canal del Artista: cabecera con portada, álbumes/carpetas y lista completa de canciones.
     */
    fun buildArtistChannelOverlay(
        artistStat: UsageStatsManager.ArtistStat,
        accentColor: Int,
        onClose: () -> Unit,
        onPlayTrack: (File, List<File>) -> Unit,
        onEditArtistCover: (ImageView) -> Unit
    ): FrameLayout {
        val overlay = FrameLayout(context).apply {
            setBackgroundColor(Color.argb(248, 12, 12, 18))
            isClickable = true
            isFocusable = true
        }

        val scroll = ScrollView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(120))
        }

        // Barra superior con botón volver
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = TextView(context).apply {
            text = "← Volver"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(accentColor)
            setPadding(dp(8), dp(8), dp(14), dp(8))
            setOnClickListener { onClose() }
        }
        topBar.addView(backBtn)
        content.addView(topBar)

        // Banner del artista
        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(10), 0, dp(16))
        }
        val heroImg = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(132), dp(132))
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, dp(132), dp(132))
                }
            }
            setOnLongClickListener {
                onEditArtistCover(this)
                true
            }
        }
        coverArtManager.bindArtistCover(artistStat.artistName, artistStat.tracks.firstOrNull(), heroImg, dp(132))

        val titleTv = TextView(context).apply {
            text = artistStat.artistName
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(12), 0, dp(2))
        }
        val statsTv = TextView(context).apply {
            text = "${artistStat.tracks.size} canciones · ${artistStat.playCount} reproducciones"
            textSize = 12f
            setTextColor(Color.argb(180, 255, 255, 255))
        }
        val playAllBtn = TextView(context).apply {
            text = "▶  REPRODUCIR TODO"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
            setPadding(dp(22), dp(10), dp(22), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(accentColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
            setOnClickListener {
                artistStat.tracks.firstOrNull()?.let { first ->
                    onPlayTrack(first, artistStat.tracks)
                }
            }
        }

        hero.addView(heroImg)
        hero.addView(titleTv)
        hero.addView(statsTv)
        hero.addView(playAllBtn)
        content.addView(hero)

        // Álbumes / Carpetas del artista
        val albumsMap = artistStat.tracks.groupBy { it.parentFile?.name ?: "Sencillos" }
        if (albumsMap.isNotEmpty()) {
            content.addView(createSectionHeader("ÁLBUMES Y CARPETAS", accentColor))
            val albumScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val albumRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, dp(14))
            }
            for ((albumName, tracksInAlbum) in albumsMap) {
                val albumCard = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(dp(118), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(10)
                    }
                    setOnClickListener {
                        tracksInAlbum.firstOrNull()?.let { onPlayTrack(it, tracksInAlbum) }
                    }
                }
                val albumCover = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(dp(118), dp(118))
                    clipToOutline = true
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) {
                            outline.setRoundRect(0, 0, dp(118), dp(118), dp(12).toFloat())
                        }
                    }
                }
                tracksInAlbum.firstOrNull()?.let { coverArtManager.bindTrackCover(it, albumCover, dp(118)) }

                albumCard.addView(albumCover)
                albumCard.addView(TextView(context).apply {
                    text = albumName
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(6), 0, 0)
                })
                albumCard.addView(TextView(context).apply {
                    text = "${tracksInAlbum.size} temas"
                    textSize = 11f
                    setTextColor(Color.argb(165, 255, 255, 255))
                })
                albumRow.addView(albumCard)
            }
            albumScroll.addView(albumRow)
            content.addView(albumScroll)
        }

        // Lista de canciones del artista
        content.addView(createSectionHeader("CANCIONES", accentColor))
        artistStat.tracks.forEachIndexed { idx, file ->
            val (_, cleanTitle) = statsManager.resolveArtistAndTitle(file.nameWithoutExtension, artistStat.artistName)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(10), dp(4), dp(10))
                setOnClickListener { onPlayTrack(file, artistStat.tracks) }
            }
            row.addView(TextView(context).apply {
                text = "${idx + 1}"
                textSize = 12f
                setTextColor(Color.argb(150, 255, 255, 255))
                setPadding(0, 0, dp(12), 0)
            })
            val thumb = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, dp(42), dp(42), dp(8).toFloat())
                    }
                }
            }
            coverArtManager.bindTrackCover(file, thumb, dp(42))
            row.addView(thumb)

            row.addView(TextView(context).apply {
                text = cleanTitle
                textSize = 14f
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(12), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            content.addView(row)
        }

        scroll.addView(content)
        overlay.addView(scroll)
        return overlay
    }


    private fun createSectionHeader(title: String, accentColor: Int): TextView {
        return TextView(context).apply {
            text = title
            textSize = 11f
            letterSpacing = 0.12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(accentColor)
            setPadding(0, dp(4), 0, dp(4))
        }
    }
}
