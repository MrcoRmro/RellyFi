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
            val grid = builder.buildPlaylistsGrid3x2(folders, t.accent, createHomeCallbacks())
            slot.addView(grid)
            applyThemeToHomeSections(t)
        } else if (getAllLocalAudioFiles().isEmpty()) {
            val emptyCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(18), dp(20), dp(18), dp(20))
                background = getGlassDrawable(t.isDark)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(4), 0, dp(14)) }
            }
            emptyCard.addView(TextView(activity).apply {
                text = "Tu biblioteca está vacía"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                applyContrastingText(t.isDark)
            })
            emptyCard.addView(TextView(activity).apply {
                text = "Busca o descarga canciones y playlists desde YouTube para ver tus grillas aquí."
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(12))
                setTextColor(ColorUtils.setAlphaComponent(t.textSecondary, 185))
            })
            emptyCard.addView(Button(activity).apply {
                text = "Ir a Buscar"
                isAllCaps = false
                setTextColor(if (ColorUtils.calculateLuminance(t.accent) > 0.45) Color.BLACK else Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(t.accent)
                }
                setPadding(dp(20), dp(8), dp(20), dp(8))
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
        val updated = existing != null && builder.updateRecommendationsGrid4x2(
            existing, plan.row1, plan.row2, t.accent, callbacks, loadExternalImageAsync, forceCovers
        )
        if (!updated) {
            slot.removeAllViews()
            slot.addView(builder.buildRecommendationsGrid4x2(plan.row1, plan.row2, t.accent, callbacks, loadExternalImageAsync))
        }
        applyThemeToHomeSections(t)
    }

    fun refreshHomeStatsOnly() {
        val slot = views().statsSlot ?: return
        val t = theme()
        val stats = usageStatsManager()
        slot.removeAllViews()
        val card = stats.buildStatsCardView(activity, t.accent, dp) { trackFile ->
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
                accentColor = t.accent,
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
        val secondaryTextColor = ColorUtils.setAlphaComponent(t.textSecondary, 185)

        val playlistsRoot = v.playlistsSlot?.getChildAt(0) as? LinearLayout
        if (playlistsRoot != null) {
            (playlistsRoot.getChildAt(0) as? TextView)?.setTextColor(t.accent)
            for (r in 1 until playlistsRoot.childCount) {
                val row = playlistsRoot.getChildAt(r) as? LinearLayout ?: continue
                for (c in 0 until row.childCount) {
                    val card = row.getChildAt(c) as? LinearLayout ?: continue
                    card.background = getGlassDrawable(t.isDark)
                    val info = card.getChildAt(1) as? LinearLayout ?: continue
                    (info.getChildAt(0) as? TextView)?.applyContrastingText(t.isDark)
                    (info.getChildAt(1) as? TextView)?.apply {
                        setTextColor(secondaryTextColor)
                        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    }
                }
            }
        }

        val recsRoot = v.recommendationsSlot?.getChildAt(0) as? LinearLayout
        if (recsRoot != null) {
            (recsRoot.getChildAt(0) as? TextView)?.setTextColor(t.accent)
            val badgeTextColor = if (ColorUtils.calculateLuminance(t.accent) > 0.45) Color.BLACK else Color.WHITE
            for (r in 1 until recsRoot.childCount) {
                val row = recsRoot.getChildAt(r) as? LinearLayout ?: continue
                for (c in 0 until row.childCount) {
                    val card = row.getChildAt(c) as? FrameLayout ?: continue
                    val badge = card.getChildAt(2) as? TextView ?: continue
                    badge.setTextColor(badgeTextColor)
                    (badge.background as? GradientDrawable)?.setColor(t.accent)
                }
            }
        }

        val artistsRoot = v.artistsSlot?.getChildAt(0) as? LinearLayout
        if (artistsRoot != null) {
            (artistsRoot.getChildAt(0) as? TextView)?.setTextColor(t.accent)
            for (r in 1 until artistsRoot.childCount) {
                val row = artistsRoot.getChildAt(r) as? LinearLayout ?: continue
                for (c in 0 until row.childCount) {
                    val itemCol = row.getChildAt(c) as? LinearLayout ?: continue
                    (itemCol.getChildAt(1) as? TextView)?.applyContrastingText(t.isDark)
                    (itemCol.getChildAt(2) as? TextView)?.apply {
                        setTextColor(secondaryTextColor)
                        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    }
                }
            }
        }

        val statsCard = v.statsSlot?.getChildAt(0) as? LinearLayout
        if (statsCard != null) {
            statsCard.background = getGlassDrawable(t.isDark)
            (statsCard.getChildAt(0) as? TextView)?.setTextColor(t.accent)
            val kpiRow = statsCard.getChildAt(1) as? LinearLayout
            if (kpiRow != null) {
                for (i in 0 until kpiRow.childCount) {
                    val kpiBox = kpiRow.getChildAt(i) as? LinearLayout ?: continue
                    (kpiBox.getChildAt(0) as? TextView)?.applyContrastingText(t.isDark)
                    (kpiBox.getChildAt(1) as? TextView)?.apply {
                        setTextColor(secondaryTextColor)
                        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    }
                }
            }
            if (statsCard.childCount > 2) {
                statsCard.getChildAt(2)?.setBackgroundColor(ColorUtils.setAlphaComponent(t.textPrimary, 40))
            }
            for (i in 3 until statsCard.childCount) {
                val trackRow = statsCard.getChildAt(i) as? LinearLayout ?: continue
                (trackRow.getChildAt(0) as? TextView)?.setTextColor(t.accent)
                (trackRow.getChildAt(1) as? TextView)?.applyContrastingText(t.isDark)
                (trackRow.getChildAt(2) as? TextView)?.apply {
                    setTextColor(secondaryTextColor)
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
            }
        }

        // Igual que el original: solo si los 4 slots existen
        if (v.playlistsSlot != null && v.recommendationsSlot != null && v.artistsSlot != null && v.statsSlot != null) {
            v.contentFrame?.applyMonoTextTree(t.isDark)
        }
    }
}
