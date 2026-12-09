package com.sdm.music

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class LyricLine(val timeMs: Long, val text: String, val endTimeMs: Long = -1L)

object LrcManager {
    private val timestampRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]""")
    private val nonOfficialRegex = Regex(
        """\b(official\s*video|video\s*oficial|videoclip|music\s*video|mv|lyric\s*video|live|en\s*vivo|concert|remix|sped\s*up|nightcore|slowed|reverb|cover|karaoke|instrumental|reaction|teaser|trailer|short|shorts)\b""",
        RegexOption.IGNORE_CASE
    )

    fun formatTimestamp(ms: Long): String {
        if (ms < 0L) return "--:--"
        val totalSec = ms / 1000L
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format("%02d:%02d", mins, secs)
    }

    fun hasSyncedTimestamps(lines: List<LyricLine>): Boolean {
        return lines.count { it.timeMs >= 0L } >= 2
    }

    fun recordOriginalTitle(context: Context, songPath: String, originalTitle: String) {
        val cleanOrig = originalTitle.trim()
        if (cleanOrig.isEmpty()) return
        try {
            val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics").apply { mkdirs() }
            val f = File(lyricsDir, ".original_titles.json")
            val json = if (f.exists()) {
                try { JSONObject(f.readText(Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
            } else {
                JSONObject()
            }
            val newFile = File(songPath)
            val newBase = newFile.nameWithoutExtension.lowercase()
            val existing = json.optString(newBase).takeIf { it.isNotBlank() }
            val finalOrig = existing ?: cleanOrig
            json.put(newBase, finalOrig)
            json.put(newFile.name.lowercase(), finalOrig)
            f.writeText(json.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun resolveReferenceTitle(context: Context, songPath: String, displayTitle: String): String {
        val currentBase = if (!songPath.startsWith("LIVE_STREAM|") && !songPath.startsWith("PENDING_YT|")) {
            File(songPath).nameWithoutExtension
        } else {
            displayTitle
        }
        try {
            val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics")
            val f = File(lyricsDir, ".original_titles.json")
            if (f.exists()) {
                val json = JSONObject(f.readText(Charsets.UTF_8))
                val saved = json.optString(currentBase.lowercase()).takeIf { it.isNotBlank() }
                    ?: json.optString(displayTitle.trim().lowercase()).takeIf { it.isNotBlank() }
                if (!saved.isNullOrBlank()) {
                    return saved.replace("_", " ").trim()
                }
            }
        } catch (_: Exception) {}
        return (if (currentBase.isNotBlank()) currentBase else displayTitle).replace("_", " ").trim()
    }

    fun parseLrc(raw: String): List<LyricLine> {
        val result = mutableListOf<LyricLine>()
        val rawLines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (rawLines.isEmpty()) return emptyList()

        for (line in rawLines) {
            val matches = timestampRegex.findAll(line).toList()
            if (matches.isNotEmpty()) {
                val lyricText = line.replace(timestampRegex, "").trim()
                if (lyricText.isEmpty()) continue
                for (m in matches) {
                    val mins = m.groupValues[1].toLongOrNull() ?: 0L
                    val secs = m.groupValues[2].toLongOrNull() ?: 0L
                    val fracStr = m.groupValues[3]
                    val millis = when (fracStr.length) {
                        0 -> 0L
                        1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                        else -> fracStr.take(3).toLongOrNull() ?: 0L
                    }
                    result.add(LyricLine(mins * 60_000L + secs * 1_000L + millis, lyricText))
                }
            }
        }

        if (result.isEmpty()) return emptyList()
        val sorted = result.sortedBy { it.timeMs }
        return sorted.mapIndexed { idx, item ->
            val nextStart = sorted.getOrNull(idx + 1)?.timeMs ?: (item.timeMs + 4000L)
            item.copy(endTimeMs = nextStart.coerceAtLeast(item.timeMs + 600L))
        }
    }

    fun toLrcText(lines: List<LyricLine>): String {
        return lines.filter { it.timeMs >= 0L }.joinToString("\n") { line ->
            val mins = line.timeMs / 60_000L
            val secs = (line.timeMs % 60_000L) / 1000L
            val centis = (line.timeMs % 1000L) / 10L
            String.format("[%02d:%02d.%02d] %s", mins, secs, centis, line.text)
        }
    }

    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (!hasSyncedTimestamps(lines)) return -1
        var active = -1
        for (i in lines.indices) {
            val t = lines[i].timeMs
            if (t >= 0L && t <= positionMs + 100L) {
                active = i
            } else if (t > positionMs + 100L) {
                break
            }
        }
        return active
    }

    private fun offsetKeyFor(songPath: String, displayTitle: String): String {
        val base = if (!songPath.startsWith("LIVE_STREAM|") && !songPath.startsWith("PENDING_YT|")) {
            File(songPath).nameWithoutExtension
        } else {
            displayTitle
        }
        return base.trim().lowercase().ifEmpty { "default_track" }
    }

    fun getOffsetMs(context: Context, songPath: String, displayTitle: String): Long {
        return try {
            val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics").apply { mkdirs() }
            val f = File(lyricsDir, ".offsets.json")
            if (!f.exists()) return 0L
            val json = JSONObject(f.readText(Charsets.UTF_8))
            json.optLong(offsetKeyFor(songPath, displayTitle), 0L)
        } catch (_: Exception) {
            0L
        }
    }

    fun setOffsetMs(context: Context, songPath: String, displayTitle: String, offsetMs: Long) {
        try {
            val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics").apply { mkdirs() }
            val f = File(lyricsDir, ".offsets.json")
            val json = if (f.exists()) {
                try { JSONObject(f.readText(Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
            } else {
                JSONObject()
            }
            json.put(offsetKeyFor(songPath, displayTitle), offsetMs)
            f.writeText(json.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun saveVideoSourceForSong(context: Context, songPath: String, displayTitle: String, videoUrl: String) {
        val cleanUrl = videoUrl.trim()
        if (cleanUrl.isBlank()) return
        try {
            val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics").apply { mkdirs() }
            val mapFile = File(lyricsDir, ".sources.json")
            val json = if (mapFile.exists()) {
                try { JSONObject(mapFile.readText(Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
            } else {
                JSONObject()
            }
            if (!songPath.startsWith("LIVE_STREAM|") && !songPath.startsWith("PENDING_YT|")) {
                val f = File(songPath)
                json.put(f.name, cleanUrl)
                json.put(f.nameWithoutExtension.lowercase(), cleanUrl)
            }
            if (displayTitle.isNotBlank()) {
                json.put(displayTitle.trim().lowercase(), cleanUrl)
            }
            mapFile.writeText(json.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun resolveVideoUrlForSong(context: Context, songPath: String, displayTitle: String): String? {
        val ytIdRegex = Regex("""(?:youtube\.com/(?:watch\?v=|shorts/|embed/|v/)|youtu\.be/)([a-zA-Z0-9_-]{11})""")
        ytIdRegex.find(songPath)?.let { return "https://www.youtube.com/watch?v=${it.groupValues[1]}" }
        try {
            val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics")
            val mapFile = File(lyricsDir, ".sources.json")
            if (mapFile.exists()) {
                val json = JSONObject(mapFile.readText(Charsets.UTF_8))
                val base = if (!songPath.startsWith("LIVE_STREAM|") && !songPath.startsWith("PENDING_YT|")) {
                    File(songPath).nameWithoutExtension
                } else {
                    displayTitle
                }
                for (k in listOf(base, base.lowercase(), displayTitle.trim(), displayTitle.trim().lowercase())) {
                    val v = json.optString(k)
                    if (v.isNotBlank() && ytIdRegex.containsMatchIn(v)) return v
                }
            }
        } catch (_: Exception) {}
        return null
    }

    fun saveCustomLrcForTrack(context: Context, songPath: String, displayTitle: String, rawContent: String): List<LyricLine> {
        val ref = resolveReferenceTitle(context, songPath, displayTitle)
        if (isNonOfficialCandidate(ref)) return emptyList()
        val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics").apply { mkdirs() }
        val safeBaseName = if (songPath.startsWith("LIVE_STREAM|") || songPath.startsWith("PENDING_YT|")) {
            ref.replace(Regex("""[^a-zA-Z0-9áéíóúÁÉÍÓÚñÑ _-]"""), "").trim().ifEmpty { "stream_track" }
        } else {
            File(songPath).nameWithoutExtension
        }
        val parsed = parseLrc(rawContent)
        if (!hasSyncedTimestamps(parsed)) return emptyList()
        val outFile = File(lyricsDir, "$safeBaseName.lrc")
        outFile.writeText(toLrcText(parsed), Charsets.UTF_8)
        return parsed
    }

    fun searchSyncedLyricsByQuery(context: Context, songPath: String, displayTitle: String, customQuery: String): List<LyricLine> {
        val q = customQuery.trim()
        if (q.isEmpty() || isNonOfficialCandidate(q)) return emptyList()
        try {
            val searchUrl = "https://lrclib.net/api/search?q=" + URLEncoder.encode(q, "UTF-8")
            val searchJson = httpGet(searchUrl)
            if (searchJson != null) {
                val arr = JSONArray(searchJson)
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val cand = "${item.optString("artistName")} ${item.optString("trackName")} ${item.optString("albumName")}"
                    if (isNonOfficialCandidate(cand)) continue
                    val synced = item.optString("syncedLyrics")
                    if (synced.isNotBlank() && synced != "null") {
                        val parsed = parseLrc(synced)
                        if (hasSyncedTimestamps(parsed)) {
                            saveCustomLrcForTrack(context, songPath, displayTitle, synced)
                            return parsed
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return emptyList()
    }

    private fun isNonOfficialCandidate(text: String): Boolean {
        return nonOfficialRegex.containsMatchIn(text)
    }

    private fun cleanOfficialQueryParts(rawTitle: String): Pair<String, String> {
        val cleaned = rawTitle
            .replace(Regex("""\s*[-–_]\s*(Topic|Official\s*Audio|Audio\s*Oficial|Oficial|Official|Music|Records|Entertainment|Channel|TV|HD|4K|Audio)(\s|$)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\(.*?\)"""), "")
            .replace(Regex("""\[.*?\]"""), "")
            .replace("_", " ")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()

        val sepIdx = cleaned.indexOf(" - ")
        return if (sepIdx > 0) {
            val artist = cleaned.substring(0, sepIdx).trim()
            val track = cleaned.substring(sepIdx + 3).trim()
            Pair(artist, track)
        } else {
            Pair("", cleaned)
        }
    }

    fun fetchOrLoadLyrics(context: Context, songPath: String, displayTitle: String, forceRefresh: Boolean = false): List<LyricLine> {
        val referenceTitle = resolveReferenceTitle(context, songPath, displayTitle)
        if (isNonOfficialCandidate(referenceTitle)) {
            return emptyList()
        }

        val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics").apply { mkdirs() }
        val safeBaseName = if (songPath.startsWith("LIVE_STREAM|") || songPath.startsWith("PENDING_YT|")) {
            referenceTitle.replace(Regex("""[^a-zA-Z0-9áéíóúÁÉÍÓÚñÑ _-]"""), "").trim().ifEmpty { "stream_track" }
        } else {
            File(songPath).nameWithoutExtension
        }

        val sidecarLrc = if (!songPath.startsWith("LIVE_STREAM|") && !songPath.startsWith("PENDING_YT|")) {
            File(File(songPath).parentFile, "$safeBaseName.lrc")
        } else null
        val cachedLrc = File(lyricsDir, "$safeBaseName.lrc")

        if (!forceRefresh) {
            if (sidecarLrc != null && sidecarLrc.exists() && sidecarLrc.length() > 0L) {
                val parsed = parseLrc(sidecarLrc.readText(Charsets.UTF_8))
                if (hasSyncedTimestamps(parsed)) return parsed
            }
            if (cachedLrc.exists() && cachedLrc.length() > 0L) {
                val parsed = parseLrc(cachedLrc.readText(Charsets.UTF_8))
                if (hasSyncedTimestamps(parsed)) return parsed
            }
        }

        val (artist, track) = cleanOfficialQueryParts(referenceTitle)
        if (track.isBlank()) return emptyList()

        try {
            if (artist.isNotBlank()) {
                val directUrl = "https://lrclib.net/api/get?track_name=" +
                    URLEncoder.encode(track, "UTF-8") +
                    "&artist_name=" + URLEncoder.encode(artist, "UTF-8")
                val directJson = httpGet(directUrl)
                if (directJson != null) {
                    val obj = JSONObject(directJson)
                    val trackName = obj.optString("trackName")
                    val artistName = obj.optString("artistName")
                    val albumName = obj.optString("albumName")
                    if (!isNonOfficialCandidate("$artistName $trackName $albumName")) {
                        val synced = obj.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
                        if (!synced.isNullOrBlank()) {
                            val parsed = parseLrc(synced)
                            if (hasSyncedTimestamps(parsed)) {
                                cachedLrc.writeText(synced, Charsets.UTF_8)
                                return parsed
                            }
                        }
                    }
                }
            }

            val q = if (artist.isNotBlank()) "$artist $track" else track
            val searchUrl = "https://lrclib.net/api/search?q=" + URLEncoder.encode(q, "UTF-8")
            val searchJson = httpGet(searchUrl)
            if (searchJson != null) {
                val arr = JSONArray(searchJson)
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val candTitle = item.optString("trackName")
                    val candArtist = item.optString("artistName")
                    val candAlbum = item.optString("albumName")
                    if (isNonOfficialCandidate("$candArtist $candTitle $candAlbum")) continue

                    val synced = item.optString("syncedLyrics")
                    if (synced.isNotBlank() && synced != "null") {
                        val parsed = parseLrc(synced)
                        if (hasSyncedTimestamps(parsed)) {
                            cachedLrc.writeText(synced, Charsets.UTF_8)
                            return parsed
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        return emptyList()
    }

    private fun httpGet(urlStr: String): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6500
                readTimeout = 6500
                setRequestProperty("User-Agent", "RellyFi-Android/1.0")
                doInput = true
                connect()
            }
            val code = conn.responseCode
            val body = if (code == 200) conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } else null
            conn.disconnect()
            body
        } catch (_: Exception) {
            null
        }
    }
}

class KaraokeLineView(context: Context) : LinearLayout(context) {
    var progressRatio: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (kotlin.math.abs(field - clamped) > 0.01f) {
                field = clamped
                invalidate()
            }
        }
    var isCurrentLine: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var sweepColor: Int = Color.parseColor("#66FFFFFF")

    val txtTime: TextView
    val txtLyric: TextView

    private val basePillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val pillRect = RectF()
    private val clipRounded = Path()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(22, 14, 22, 14)
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true

        txtTime = TextView(context).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            alpha = 0.65f
            setPadding(0, 0, 18, 0)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }
        txtLyric = TextView(context).apply {
            textSize = 14.5f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        addView(txtTime)
        addView(txtLyric)
    }

    override fun onDraw(canvas: Canvas) {
        if (isCurrentLine && width > 0 && height > 0) {
            pillRect.set(2f, 2f, width - 2f, height - 2f)
            clipRounded.reset()
            clipRounded.addRoundRect(pillRect, 24f, 24f, Path.Direction.CW)

            basePillPaint.color = Color.parseColor("#2A000000")
            canvas.drawRoundRect(pillRect, 24f, 24f, basePillPaint)

            canvas.save()
            canvas.clipPath(clipRounded)
            sweepPaint.color = sweepColor
            canvas.drawRect(0f, 0f, width * progressRatio, height.toFloat(), sweepPaint)
            canvas.restore()

            borderPaint.color = Color.parseColor("#AAFFFFFF")
            canvas.drawRoundRect(pillRect, 24f, 24f, borderPaint)
        }
        super.onDraw(canvas)
    }
}
