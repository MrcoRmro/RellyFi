package com.sdm.music

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.text.Normalizer

class UsageStatsManager(context: Context) {

    data class TrackStat(
        val path: String,
        val title: String,
        val artist: String,
        val folderName: String,
        val playCount: Int,
        val listenMs: Long
    )

    data class PlaylistStat(
        val folderName: String,
        val playCount: Int,
        val listenMs: Long
    )

    data class ArtistStat(
        val artistName: String,
        val playCount: Int,
        val listenMs: Long,
        val tracks: List<File>
    )

    private val prefs = context.getSharedPreferences("rellyfi_usage_stats", Context.MODE_PRIVATE)

    var totalListenMs: Long
        get() = prefs.getLong("total_listen_ms", 0L)
        private set(value) = prefs.edit().putLong("total_listen_ms", value).apply()

    fun recordPlaybackTick(
        deltaMs: Long,
        trackPath: String,
        rawTitle: String,
        rawArtist: String?,
        folderName: String
    ) {
        if (deltaMs <= 0L || trackPath.isBlank()) return
        totalListenMs += deltaMs

        val (artist, cleanTitle) = resolveArtistAndTitle(rawTitle, rawArtist)
        val root = JSONObject(prefs.getString("tracks_json", "{}") ?: "{}")
        val item = root.optJSONObject(trackPath) ?: JSONObject()

        item.put("title", cleanTitle)
        item.put("artist", artist)
        item.put("folder", folderName)
        item.put("listenMs", item.optLong("listenMs", 0L) + deltaMs)
        if (!item.has("playCount")) item.put("playCount", 1)

        root.put(trackPath, item)
        prefs.edit().putString("tracks_json", root.toString()).apply(); invalidateTrackStatsSnapshot()
    }

    fun recordTrackStarted(
        trackPath: String,
        rawTitle: String,
        rawArtist: String?,
        folderName: String
    ) {
        if (trackPath.isBlank()) return
        val (artist, cleanTitle) = resolveArtistAndTitle(rawTitle, rawArtist)
        val root = JSONObject(prefs.getString("tracks_json", "{}") ?: "{}")
        val item = root.optJSONObject(trackPath) ?: JSONObject()

        item.put("title", cleanTitle)
        item.put("artist", artist)
        item.put("folder", folderName)
        item.put("playCount", item.optInt("playCount", 0) + 1)
        item.put("lastPlayed", System.currentTimeMillis())

        root.put(trackPath, item)
        prefs.edit().putString("tracks_json", root.toString()).apply(); invalidateTrackStatsSnapshot()
    }

    // ---- Snapshot en memoria de TrackStat: se invalida solo al escribir "tracks_json" ----
    @Volatile private var trackStatsSnapshot: List<TrackStat>? = null
    @Volatile private var trackStatsVersion = 0
    private val trackStatsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "tracks_json") invalidateTrackStatsSnapshot()
    }
    init { prefs.registerOnSharedPreferenceChangeListener(trackStatsListener) }

    private fun invalidateTrackStatsSnapshot() {
        trackStatsVersion++
        trackStatsSnapshot = null
    }

    fun getAllTrackStats(): List<TrackStat> {
        trackStatsSnapshot?.let { return it }
        val version = trackStatsVersion
        val fresh = loadTrackStatsFromPrefs()
        if (version == trackStatsVersion) trackStatsSnapshot = fresh
        return fresh
    }

    private fun loadTrackStatsFromPrefs(): List<TrackStat> {
        val root = JSONObject(prefs.getString("tracks_json", "{}") ?: "{}")
        val result = mutableListOf<TrackStat>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val path = keys.next()
            val obj = root.optJSONObject(path) ?: continue
            result.add(
                TrackStat(
                    path = path,
                    title = obj.optString("title", File(path).nameWithoutExtension),
                    artist = obj.optString("artist", "Artista local"),
                    folderName = obj.optString("folder", "Recien agregados"),
                    playCount = obj.optInt("playCount", 1),
                    listenMs = obj.optLong("listenMs", 0L)
                )
            )
        }
        return result.sortedWith(compareByDescending<TrackStat> { it.playCount }.thenByDescending { it.listenMs })
    }

    fun getTopPlaylists(allFolders: List<File>, limit: Int = 6): List<File> {
        val byFolder = getAllTrackStats()
            .groupBy { it.folderName }
            .mapValues { (_, list) -> list.sumOf { it.playCount * 10_000L + it.listenMs } }

        return allFolders
            .sortedByDescending { byFolder[it.name] ?: 0L }
            .take(limit)
    }

    fun getTopPlaylistStats(limit: Int = 3): List<PlaylistStat> {
        return getAllTrackStats()
            .groupBy { it.folderName }
            .map { (folder, items) ->
                PlaylistStat(
                    folderName = folder,
                    playCount = items.sumOf { it.playCount },
                    listenMs = items.sumOf { it.listenMs }
                )
            }
            .sortedByDescending { it.playCount }
            .take(limit)
    }

    fun getTopArtists(allAudioFiles: List<File>, limit: Int = 6): List<ArtistStat> {
        val statsMap = getAllTrackStats().associateBy { it.path }
        val groupedFiles = LinkedHashMap<String, LinkedHashMap<String, File>>()
        val groupedNames = LinkedHashMap<String, MutableList<String>>()

        for (file in allAudioFiles) {
            val (rawArtist, _) = resolveArtistAndTitle(file.nameWithoutExtension, statsMap[file.absolutePath]?.artist)
            val primaryArtist = extractPrimaryArtist(rawArtist)
            if (primaryArtist.equals("Artista local", ignoreCase = true) || primaryArtist.length < 2) continue

            val rawKey = normalizeArtistKey(primaryArtist)
            if (rawKey.length < 2) continue

            val canonicalKey = findMatchingCanonicalKey(rawKey, groupedFiles.keys)
            groupedFiles.getOrPut(canonicalKey) { LinkedHashMap() }[file.absolutePath] = file
            groupedNames.getOrPut(canonicalKey) { mutableListOf() }.add(primaryArtist)
        }

        return groupedFiles.map { (key, filesByPath) ->
            val files = filesByPath.values.toList()
            val bestName = chooseBestArtistDisplayName(groupedNames[key].orEmpty())
            val plays = files.sumOf { statsMap[it.absolutePath]?.playCount ?: 0 }
            val ms = files.sumOf { statsMap[it.absolutePath]?.listenMs ?: 0L }
            ArtistStat(artistName = bestName, playCount = plays, listenMs = ms, tracks = files)
        }
            .sortedWith(
                compareByDescending<ArtistStat> { it.playCount }
                    .thenByDescending { it.listenMs }
                    .thenByDescending { it.tracks.size }
            )
            .take(limit)
    }

    fun extractPrimaryArtist(rawArtist: String): String {
        var cleaned = rawArtist
            .replace(Regex("\\s*[\\(\\[](?:feat\\.?|ft\\.?|with|prod\\.?|remix|official|video|audio|lyrics).*?[\\)\\]]", RegexOption.IGNORE_CASE), "")
            .trim()
        if (cleaned.isBlank()) return rawArtist.trim()

        val collabRegex = Regex(
            "\\s*(?:,|&|;|/|\\+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bwith\\b|\\bvs\\.?\\b|\\bx\\b)\\s*",
            RegexOption.IGNORE_CASE
        )
        val firstPart = collabRegex.split(cleaned).firstOrNull()?.trim().orEmpty()
        return firstPart.ifBlank { cleaned }
    }

    fun normalizeArtistKey(artist: String): String {
        val primary = extractPrimaryArtist(artist)
        val noAccents = Normalizer.normalize(primary, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .lowercase()
        val unstyled = buildString(noAccents.length) {
            for (ch in noAccents) {
                when (ch) {
                    '$', '5' -> append('s')
                    '@', '4' -> append('a')
                    '0' -> append('o')
                    '1', '!' -> append('i')
                    '3' -> append('e')
                    '7' -> append('t')
                    else -> if (ch in 'a'..'z' || ch in '0'..'9') append(ch)
                }
            }
        }
        return unstyled
    }

    private fun findMatchingCanonicalKey(candidate: String, existingKeys: Iterable<String>): String {
        for (existing in existingKeys) {
            if (existing == candidate) return existing
        }
        if (candidate.length >= 6) {
            for (existing in existingKeys) {
                if (existing.length < 6) continue
                if (existing.first() != candidate.first()) continue
                val maxDist = if (candidate.length >= 9 && existing.length >= 9) 2 else 1
                if (kotlin.math.abs(existing.length - candidate.length) <= maxDist &&
                    levenshteinDistance(existing, candidate) <= maxDist
                ) {
                    return existing
                }
            }
        }
        return candidate
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }

    private fun chooseBestArtistDisplayName(variants: List<String>): String {
        if (variants.isEmpty()) return "Artista"
        val counts = variants.groupingBy { it }.eachCount()
        return variants.distinct().maxWithOrNull(
            compareBy<String> { name ->
                var score = 0
                if (name.any { it.isUpperCase() }) score += 3
                if (name.any { !it.isLetterOrDigit() && !it.isWhitespace() }) score += 2
                if (name != name.lowercase() && name != name.uppercase()) score += 2
                score
            }.thenBy { counts[it] ?: 0 }
                .thenBy { it.length }
        ) ?: variants.first()
    }

    fun resolveArtistAndTitle(rawTitle: String, rawArtist: String?): Pair<String, String> {
        val cleanRaw = rawTitle.replace(Regex("\\.(mp3|m4a|opus|ogg|flac|wav)$", RegexOption.IGNORE_CASE), "").trim()
        if (!rawArtist.isNullOrBlank() && !rawArtist.equals("<unknown>", true)) {
            return extractPrimaryArtist(rawArtist) to cleanRaw
        }
        val sepIndex = cleanRaw.indexOf(" - ")
        return if (sepIndex in 2..45) {
            val artist = extractPrimaryArtist(cleanRaw.substring(0, sepIndex))
            val title = cleanRaw.substring(sepIndex + 3).trim()
            artist to title
        } else {
            "Artista local" to cleanRaw
        }
    }

    fun formatDuration(ms: Long): String {
        val totalMinutes = ms / 60_000L
        val hours = totalMinutes / 60L
        val mins = totalMinutes % 60L
        return if (hours > 0) "${hours}h ${mins}m" else "${mins} min"
    }

    /**
     * Construye el bloque visual de estadísticas dentro de sectionHome.
     */
    fun buildStatsCardView(
        context: Context,
        accentColor: Int,
        dp: (Int) -> Int,
        onPlayTrack: (File) -> Unit
    ): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = FrostedGlassDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.argb(64, 0, 0, 0))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, dp(14)) }
        }

        val header = TextView(context).apply {
            text = "TU ACTIVIDAD"
            textSize = 11f
            letterSpacing = 0.12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(accentColor)
        }
        card.addView(header)

        val topTracks = getAllTrackStats().take(3)
        val topPlaylists = getTopPlaylistStats(2)

        // Fila de 3 KPIs rápidos en píldoras tonales
        val kpiRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(10))
        }

        fun createKpiBox(value: String, label: String, index: Int): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(Color.argb(26, 255, 255, 255))
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) marginStart = dp(6)
                }
                addView(TextView(context).apply {
                    text = value
                    textSize = 15.5f
                    fontFeatureSettings = "tnum"
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(TextView(context).apply {
                    text = label
                    textSize = 10.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(Color.argb(175, 255, 255, 255))
                })
            }
        }

        val favPlaylistName = topPlaylists.firstOrNull()?.folderName ?: "Sin datos"
        val totalPlays = getAllTrackStats().sumOf { it.playCount }

        kpiRow.addView(createKpiBox(formatDuration(totalListenMs), "Escuchado", 0))
        kpiRow.addView(createKpiBox("$totalPlays", "Reproducciones", 1))
        kpiRow.addView(createKpiBox(favPlaylistName, "Favorita", 2))
        card.addView(kpiRow)

        // Top 3 canciones más escuchadas como filas segmentadas M3E
        if (topTracks.isNotEmpty()) {
            val divider = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    setMargins(0, dp(2), 0, dp(8))
                }
                setBackgroundColor(Color.argb(35, 255, 255, 255))
            }
            card.addView(divider)

            topTracks.forEachIndexed { idx, stat ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (idx < topTracks.lastIndex) bottomMargin = dp(3)
                    }
                    attachElasticPressFeedback(0.98f)
                    setOnClickListener {
                        val f = File(stat.path)
                        if (f.exists()) onPlayTrack(f)
                    }
                }
                row.addView(TextView(context).apply {
                    text = "#${idx + 1}"
                    textSize = 12f
                    fontFeatureSettings = "tnum"
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(accentColor)
                    setPadding(0, 0, dp(10), 0)
                })
                row.addView(TextView(context).apply {
                    text = "${stat.title} · ${stat.artist}"
                    textSize = 13f
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(TextView(context).apply {
                    text = "${stat.playCount}x"
                    textSize = 12f
                    fontFeatureSettings = "tnum"
                    setTextColor(Color.argb(180, 255, 255, 255))
                    setPadding(dp(8), 0, 0, 0)
                })
                card.addView(row)
            }
        }

        return card
    }
}
