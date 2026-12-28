package com.sdm.music

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import java.io.File

/** Vistas de Inicio (null si aún no fueron inicializadas en MainActivity). */
class HomeViews(
    val playlistsSlot: FrameLayout?,
    val recommendationsSlot: FrameLayout?,
    val artistsSlot: FrameLayout?,
    val statsSlot: FrameLayout?,
    val contentFrame: View?
)

class HomeTabController(
    private val activity: Activity,
    private val views: () -> HomeViews,
    private val homeSectionsBuilder: () -> HomeSectionsBuilder?,
    private val coverArtManager: () -> CoverArtManager,
    private val usageStatsManager: () -> UsageStatsManager,
    private val theme: () -> ThemeColors,
    private val dp: (Int) -> Int,
    // Navegación / diálogos
    private val cambiarPestana: (Int) -> Unit,
    private val abrirCarpetaPlaylist: (String) -> Unit,
    private val clearSearchInput: () -> Unit,
    private val renderizarListaDeCarpetas: () -> Unit,
    private val showCoverEditOptions: (title: String, type: CoverArtManager.TargetType, key: String, hasCustom: Boolean, onResult: (Bitmap?) -> Unit) -> Unit,
    private val openArtistChannelOverlay: (UsageStatsManager.ArtistStat) -> Unit,
    // Reproducción / pista actual
    private val playLocalTrack: (trackFile: File, queueFiles: List<File>, playlistLabel: String, expandPlayer: Boolean) -> Unit,
    private val hasCustomTrackCover: (String) -> Boolean,
    private val refreshIfCurrentTrackMatches: (String, Bitmap?) -> Unit,
    private val notifyQueueDataSetChanged: () -> Unit,
    // Datos locales
    private val getVisiblePlaylistFolders: () -> List<File>,
    private val getAllLocalAudioFiles: () -> List<File>,
    private val bindChannelAvatar: (artistName: String, avatarView: ImageView, fallbackTrack: File?, sizePx: Int) -> Unit,
    private val recommendations: () -> HomeRecommendationsManager,
    private val loadExternalImageAsync: (String, ImageView) -> Unit,
    private val playRecommendation: (videoId: String, title: String, thumbnailUrl: String) -> Unit,
    private val onOpenHomeSearch: () -> Unit = {}
) {

    fun createHomeCallbacks(): HomeSectionsBuilder.Callbacks = object : HomeSectionsBuilder.Callbacks {
        override fun onOpenPlaylist(folder: File) {
            clearSearchInput()
            abrirCarpetaPlaylist(folder.name)
            cambiarPestana(1)
        }

        override fun onEditPlaylistCover(folder: File, imageView: ImageView) {
            showCoverEditOptions(
                "Portada: ${folder.name}",
                CoverArtManager.TargetType.PLAYLIST,
                folder.absolutePath,
                File(folder, ".playlist_cover.jpg").exists()
            ) { bmp ->
                if (bmp != null) {
                    imageView.setImageBitmap(bmp)
                } else {
                    coverArtManager().bindPlaylistCover(folder, imageView, dp(58))
                }
                renderizarListaDeCarpetas()
                refreshHomePlaylistsOnly()
            }
        }

        override fun onPlayTrack(trackFile: File, queueContext: List<File>) {
            playLocalTrack(
                trackFile,
                queueContext,
                trackFile.parentFile?.name ?: "Inicio",
                false
            )
        }

        override fun onEditTrackCover(trackFile: File, imageView: ImageView) {
            showCoverEditOptions(
                "Carátula: ${trackFile.nameWithoutExtension.replace("_", " ")}",
                CoverArtManager.TargetType.TRACK,
                trackFile.absolutePath,
                hasCustomTrackCover(trackFile.absolutePath)
            ) { bmp ->
                if (bmp != null) {
                    imageView.setImageBitmap(bmp)
                } else {
                    coverArtManager().bindTrackCover(trackFile, imageView, dp(180))
                }
                refreshIfCurrentTrackMatches(trackFile.absolutePath, bmp)
                notifyQueueDataSetChanged()
                refreshHomeRecommendationsOnly(forceCovers = true)
            }
        }

        override fun onPlayRecommendation(videoId: String, title: String, thumbnailUrl: String) {
            playRecommendation(videoId, title, thumbnailUrl)
        }
        override fun onOpenArtistChannel(artist: UsageStatsManager.ArtistStat) {
            openArtistChannelOverlay(artist)
        }
    }

    fun refreshHomeSections() {
        if (homeSectionsBuilder() == null || views().playlistsSlot == null) return
        refreshHomePlaylistsOnly()
        refreshHomeRecommendationsOnly()
        refreshHomeArtistsOnly()
        refreshHomeStatsOnly()
    }

    fun refreshHomePlaylistsOnly() {
        val slot = views().playlistsSlot ?: return
        val builder = homeSectionsBuilder() ?: return
        val t = theme()
        val folders = getVisiblePlaylistFolders()
        slot.removeAllViews()
        if (folders.isNotEmpty()) {
            val grid = builder.buildPlaylistsGrid3x2(folders, neutralPrimaryInk(t), createHomeCallbacks())
            slot.addView(grid)
            applyThemeToHomeSections(t)
        } else if (getAllLocalAudioFiles().isEmpty()) {
            val emptyCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                markSkipMonoTree()
                setPadding(dp(18), dp(20), dp(18), dp(20))
                applyFrostedGlassSurface(this, t, dp, cornerDp = 24f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(4), 0, dp(14)) }
            }
            emptyCard.addView(TextView(activity).apply {
                text = "Tu biblioteca está vacía"
                textSize = 15.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(neutralPrimaryInk(t))
            })
            emptyCard.addView(TextView(activity).apply {
                text = "Busca o descarga canciones y playlists desde YouTube para ver tus grillas aquí."
                textSize = 12.5f
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(14))
                setTextColor(neutralSecondaryInk(t, 0.74f))
            })
            emptyCard.addView(Button(activity).apply {
                text = "Ir a Buscar"
                isAllCaps = false
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(neutralInvertedInk(t))
                background = GradientDrawable().apply {
                    cornerRadius = dp(22).toFloat()
                    setColor(neutralInvertedBg(t))
                }
                attachElasticPressFeedback(0.94f)
                setPadding(dp(22), dp(10), dp(22), dp(10))
                setOnClickListener { onOpenHomeSearch() }
            })
            slot.addView(emptyCard)
        }
    }

    fun refreshHomeRecommendationsOnly(forceCovers: Boolean = false) {
        val slot = views().recommendationsSlot ?: return
        val builder = homeSectionsBuilder() ?: return
        val t = theme()
        val allTracks = getAllLocalAudioFiles()
        if (allTracks.isEmpty()) {
            slot.removeAllViews()
            return
        }
        val plan = recommendations().buildPlan(allTracks, getVisiblePlaylistFolders()) { refreshHomeRecommendationsOnly() }
        val callbacks = createHomeCallbacks()
        // Si la grilla 4x2 ya esta montada: actualizar solo textos/portadas/listeners de las tarjetas
        val existing = if (slot.childCount == 1) slot.getChildAt(0) as? LinearLayout else null
        val ink = neutralPrimaryInk(t)
        val updated = existing != null && builder.updateRecommendationsGrid4x2(
            existing, plan.row1, plan.row2, ink, callbacks, loadExternalImageAsync, forceCovers
        )
        if (!updated) {
            slot.removeAllViews()
            slot.addView(builder.buildRecommendationsGrid4x2(plan.row1, plan.row2, ink, callbacks, loadExternalImageAsync))
        }
        applyThemeToHomeSections(t)
    }

    fun refreshHomeStatsOnly() {
        val slot = views().statsSlot ?: return
        val t = theme()
        val stats = usageStatsManager()
        slot.removeAllViews()
        val card = stats.buildStatsCardView(activity, neutralPrimaryInk(t), dp) { trackFile ->
            val topFiles = stats.getAllTrackStats()
                .map { File(it.path) }
                .filter { it.exists() }
                .ifEmpty { listOf(trackFile) }
            val queue = if (topFiles.any { it.absolutePath == trackFile.absolutePath }) topFiles else listOf(trackFile) + topFiles
            playLocalTrack(
                trackFile,
                queue,
                trackFile.parentFile?.name ?: "Tu Actividad",
                false
            )
        }
        slot.addView(card)
        applyThemeToHomeSections(t)
    }

    fun refreshHomeArtistsOnly() {
        val slot = views().artistsSlot ?: return
        val builder = homeSectionsBuilder() ?: return
        val t = theme()
        val allTracks = getAllLocalAudioFiles()
        slot.removeAllViews()
        val topArtists = usageStatsManager().getTopArtists(allTracks, 6)
        if (allTracks.isNotEmpty() && topArtists.isNotEmpty()) {
            val grid = builder.buildArtistsGrid2x3(
                allTracks = allTracks,
                accentColor = neutralPrimaryInk(t),
                callbacks = createHomeCallbacks(),
                onBindChannelAvatar = { artistName, avatarView, fallbackTrack ->
                    bindChannelAvatar(artistName, avatarView, fallbackTrack, dp(74))
                }
            )
            slot.addView(grid)
            applyThemeToHomeSections(t)
        }
    }

    fun applyThemeToHomeSections(t: ThemeColors) {
        val v = views()
        val primaryInk = neutralPrimaryInk(t)
        val secondaryTextColor = neutralSecondaryInk(t, 0.74f)
        val surfaceFill = m3SurfaceContainer(t)
        val badgeBg = neutralInvertedBg(t)
        val badgeFg = neutralInvertedInk(t)

        val playlistsRoot = v.playlistsSlot?.getChildAt(0) as? LinearLayout
        if (playlistsRoot != null) {
            playlistsRoot.markSkipMonoTree()
            val header = playlistsRoot.getChildAt(0) as? TextView
            if (playlistsRoot.childCount >= 3 && header != null && header.text == "Tu biblioteca está vacía") {
                applyFrostedGlassSurface(playlistsRoot, t, dp, cornerDp = 24f)
                header.setTextColor(primaryInk)
                header.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                (playlistsRoot.getChildAt(1) as? TextView)?.apply {
                    setTextColor(secondaryTextColor)
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
                (playlistsRoot.getChildAt(2) as? Button)?.apply {
                    (background as? GradientDrawable)?.setColor(badgeBg)
                    setTextColor(badgeFg)
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
            } else {
                header?.apply {
                    setTextColor(primaryInk)
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
                for (r in 1 until playlistsRoot.childCount) {
                    val row = playlistsRoot.getChildAt(r) as? LinearLayout ?: continue
                    for (c in 0 until row.childCount) {
                        val card = row.getChildAt(c) as? LinearLayout ?: continue
                        applyFrostedGlassSurface(card, t, dp, cornerDp = 18f, fillColor = surfaceFill)
                        val info = card.getChildAt(1) as? LinearLayout ?: continue
                        (info.getChildAt(0) as? TextView)?.apply {
                            setTextColor(primaryInk)
                            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                        }
                        (info.getChildAt(1) as? TextView)?.apply {
                            setTextColor(secondaryTextColor)
                            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                        }
                    }
                }
            }
        }

        val recsRoot = v.recommendationsSlot?.getChildAt(0) as? LinearLayout
        if (recsRoot != null) {
            recsRoot.markSkipMonoTree()
            (recsRoot.getChildAt(0) as? TextView)?.apply {
                setTextColor(primaryInk)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            for (r in 1 until recsRoot.childCount) {
                val row = recsRoot.getChildAt(r) as? LinearLayout ?: continue
                for (c in 0 until row.childCount) {
                    val card = row.getChildAt(c) as? FrameLayout ?: continue
                    if (card.tag == "rec_placeholder") {
                        applyFrostedGlassSurface(card, t, dp, cornerDp = 18f, fillColor = m3ChipBg(t, false))
                        (card.getChildAt(0) as? TextView)?.setTextColor(secondaryTextColor)
                        continue
                    }
                    applyFrostedGlassSurface(card, t, dp, cornerDp = 18f, fillColor = surfaceFill)
                    val badge = card.getChildAt(2) as? TextView ?: continue
                    badge.setTextColor(badgeFg)
                    badge.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    (badge.background as? GradientDrawable)?.setColor(badgeBg)
                }
            }
        }

        val artistsRoot = v.artistsSlot?.getChildAt(0) as? LinearLayout
        if (artistsRoot != null) {
            artistsRoot.markSkipMonoTree()
            (artistsRoot.getChildAt(0) as? TextView)?.apply {
                setTextColor(primaryInk)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            for (r in 1 until artistsRoot.childCount) {
                val row = artistsRoot.getChildAt(r) as? LinearLayout ?: continue
                for (c in 0 until row.childCount) {
                    val itemCol = row.getChildAt(c) as? LinearLayout ?: continue
                    (itemCol.getChildAt(1) as? TextView)?.apply {
                        setTextColor(primaryInk)
                        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    }
                    (itemCol.getChildAt(2) as? TextView)?.apply {
                        setTextColor(secondaryTextColor)
                        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    }
                }
            }
        }

        val statsCard = v.statsSlot?.getChildAt(0) as? LinearLayout
        if (statsCard != null) {
            statsCard.markSkipMonoTree()
            applyFrostedGlassSurface(statsCard, t, dp, cornerDp = 24f, fillColor = surfaceFill)

            (statsCard.getChildAt(0) as? TextView)?.apply {
                setTextColor(primaryInk)
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            val kpiRow = statsCard.getChildAt(1) as? LinearLayout
            val kpiPillFill = m3ChipBg(t, active = false)
            if (kpiRow != null) {
                for (i in 0 until kpiRow.childCount) {
                    val kpiBox = kpiRow.getChildAt(i) as? LinearLayout ?: continue
                    applyFrostedGlassSurface(kpiBox, t, dp, cornerDp = 16f, fillColor = kpiPillFill)
                    (kpiBox.getChildAt(0) as? TextView)?.apply {
                        setTextColor(primaryInk)
                        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    }
                    (kpiBox.getChildAt(1) as? TextView)?.apply {
                        setTextColor(secondaryTextColor)
                        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    }
                }
            }
            if (statsCard.childCount > 2) {
                statsCard.getChildAt(2)?.setBackgroundColor(ColorUtils.setAlphaComponent(primaryInk, 24))
            }
            val trackCount = (statsCard.childCount - 3).coerceAtLeast(0)
            for (i in 3 until statsCard.childCount) {
                val trackRow = statsCard.getChildAt(i) as? LinearLayout ?: continue
                applyM3SegmentedBackground(trackRow, i - 3, trackCount, t, dp, isActive = false, outerDp = 16, innerDp = 8, onElevatedSurface = true)
                (trackRow.getChildAt(0) as? TextView)?.apply {
                    setTextColor(primaryInk)
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
                (trackRow.getChildAt(1) as? TextView)?.apply {
                    setTextColor(primaryInk)
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
                (trackRow.getChildAt(2) as? TextView)?.apply {
                    setTextColor(secondaryTextColor)
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
            }
        }
    }
}
