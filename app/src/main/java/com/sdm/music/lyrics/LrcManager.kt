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
import org.json.JSONObject
import java.io.File
import java.util.Locale

enum class LyricsSource(val badge: String) {
    LOCAL_SIDECAR("Sidecar .lrc"),
    LRCLIB("LRCLIB"),
    YOUTUBE_MUSIC("YT Music"),
    GENIUS("Genius"),
    YOUTUBE_CAPTIONS("Subtítulos YT"),
    MANUAL("Manual")
}

data class LyricLine(
    val timeMs: Long,
    val text: String,
    val endTimeMs: Long = -1L,
    val isInstrumental: Boolean = false
)

data class LyricsDocument(
    val title: String,
    val artist: String,
    val source: LyricsSource,
    val isSynced: Boolean,
    val offsetMs: Long,
    val lines: List<LyricLine>,
    val rawLrc: String = ""
)

object LrcManager {
    private val timestampRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]""")
    private val metaTagRegex = Regex("""^\[(ti|ar|al|au|length|by|re|ve|offset):(.*)\]$""", RegexOption.IGNORE_CASE)
    private val ytJunkBracketsRegex = Regex(
        """[\(\[]\s*(?:official\s*(?:music\s*)?video|video\s*oficial|official\s*audio|audio\s*oficial|lyric\s*video|lyrics?|letra|visualizer|official\s*visualizer|hd|4k|8k|hq|mv|m/v|remastered(?:\s*\d{4})?|explicit|clean|audio|video|sub\.?\s*español|subtitulado|full\s*audio|prod\.?[^\)\]]*|feat\.?[^\)\]]*|ft\.?[^\)\]]*|live(?:\s*[^\)\]]*)?)\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val ytTrailingJunkRegex = Regex(
        """\s*[-–|]?\s*\b(?:official\s*(?:music\s*)?video|video\s*oficial|official\s*audio|audio\s*oficial|lyric\s*video|lyrics|letra|hd|4k|mv|remastered(?:\s*\d{4})?)\b\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val featuringInlineRegex = Regex("""\s+\b(?:feat\.?|ft\.?|featuring)\b.*$""", RegexOption.IGNORE_CASE)
    private val channelSuffixRegex = Regex("""\s*(?:-\s*Topic|\bVEVO|\bOfficial|\bOficial)$""", RegexOption.IGNORE_CASE)
    private val genericArtistSet = setOf(
        "", "unknown", "<unknown>", "artista desconocido", "recien agregados",
        "descargas", "mi favs", "music", "base-musica", "queue", "cola youtube"
    )
    private val variantWordsRegex = Regex(
        """\b(remix|slowed|reverb|sped\s*up|nightcore|instrumental|karaoke|live|en\s*vivo|acoustic|acústico|cover)\b""",
        RegexOption.IGNORE_CASE
    )

    private const val INTRO_BREAK_MIN_MS = 7_000L
    private const val INTER_VERSE_GAP_MIN_MS = 10_000L
    private const val DEFAULT_PRE_BREAK_HOLD_MS = 3_500L
    private const val EXPLICIT_EMPTY_GAP_MIN_MS = 6_500L

    fun formatTimestamp(ms: Long): String {
        if (ms < 0L) return ""
        val totalSec = ms / 1000L
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    fun hasSyncedTimestamps(lines: List<LyricLine>): Boolean {
        return lines.count { it.timeMs >= 0L && !it.isInstrumental } >= 2
    }

    fun hasVariantKeyword(text: String): Boolean = variantWordsRegex.containsMatchIn(text)

    fun extractVideoId(input: String?): String? {
        if (input.isNullOrBlank()) return null
        val ytRegex = Regex("""(?:youtube\.com/(?:watch\?[^#\s]*v=|shorts/|embed/|v/)|youtu\.be/|LIVE_STREAM\|[^|]*\||PENDING_YT\|)([a-zA-Z0-9_-]{11})""")
        ytRegex.find(input)?.let { return it.groupValues[1] }
        val pipeParts = input.split("|")
        if (pipeParts.size >= 2 && pipeParts[1].length == 11) return pipeParts[1]
        return null
    }

    /** Normaliza título y artista limpiando etiquetas basura de YouTube y separando "Artista - Canción". */
    fun normalizeMetadata(rawTitle: String, rawArtist: String): Pair<String, String> {
        var artist = rawArtist.replace("_", " ").trim()
        artist = artist.replace(channelSuffixRegex, "").replace(Regex("""\s{2,}"""), " ").trim()
        if (artist.lowercase(Locale.ROOT) in genericArtistSet) artist = ""

        var title = rawTitle.replace("_", " ").trim()
        repeat(2) {
            title = title.replace(ytJunkBracketsRegex, " ")
                .replace(ytTrailingJunkRegex, " ")
                .replace(Regex("""\s{2,}"""), " ")
                .trim()
        }

        val sepMatch = Regex("""\s+[-–—]\s+""").find(title)
        if (sepMatch != null) {
            val left = title.substring(0, sepMatch.range.first).trim()
            val right = title.substring(sepMatch.range.last + 1).trim()
            if (left.isNotBlank() && right.isNotBlank()) {
                if (artist.isBlank()) {
                    artist = left.replace(channelSuffixRegex, "").trim()
                    title = right
                } else if (left.equals(artist, ignoreCase = true) ||
                    left.contains(artist, ignoreCase = true) ||
                    artist.contains(left, ignoreCase = true)
                ) {
                    if (artist.length > left.length) artist = left
                    title = right
                }
            }
        }

        artist = artist.replace(featuringInlineRegex, "").replace(Regex("""\s{2,}"""), " ").trim()
        title = title.replace(featuringInlineRegex, "").replace(Regex("""\s{2,}"""), " ").trim()
        return Pair(artist, title)
    }

    fun isLocalAudioPath(songPath: String?): Boolean {
        if (songPath.isNullOrBlank()) return false
        return !songPath.startsWith("LIVE_STREAM|") && !songPath.startsWith("PENDING_YT|")
    }

    fun findSidecarLrc(audioFile: File): File? {
        val parent = audioFile.parentFile ?: return null
        val exact = File(parent, "${audioFile.nameWithoutExtension}.lrc")
        if (exact.exists() && exact.length() > 0L) return exact
        parent.listFiles()?.forEach { cand ->
            if (cand.isFile && cand.length() > 0L &&
                cand.extension.equals("lrc", ignoreCase = true) &&
                cand.nameWithoutExtension.equals(audioFile.nameWithoutExtension, ignoreCase = true)
            ) {
                return cand
            }
        }
        return null
    }

    fun writeSidecarLrcAtomic(audioFile: File, content: String): File? {
        val parent = audioFile.parentFile ?: return null
        if (!parent.exists()) parent.mkdirs()
        val target = File(parent, "${audioFile.nameWithoutExtension}.lrc")
        val tmp = File(parent, "${audioFile.nameWithoutExtension}.lrc.tmp")
        return try {
            tmp.writeText(content, Charsets.UTF_8)
            if (target.exists() && !target.delete()) {
                // Fallback si no deja borrar previo antes de rename
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            if (target.exists() && target.length() > 0L) target else null
        } catch (_: Exception) {
            try { tmp.delete() } catch (_: Exception) {}
            null
        }
    }

    fun writeAtomicFile(target: File, content: String): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.exists()) parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        return try {
            tmp.writeText(content, Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            target.exists()
        } catch (_: Exception) {
            try { tmp.delete() } catch (_: Exception) {}
            false
        }
    }

    fun copySidecarLrc(sourceAudio: File, destAudio: File) {
        try {
            val src = findSidecarLrc(sourceAudio) ?: return
            val dest = File(destAudio.parentFile ?: return, "${destAudio.nameWithoutExtension}.lrc")
            if (src.canonicalPath != dest.canonicalPath) {
                writeAtomicFile(dest, src.readText(Charsets.UTF_8))
            }
        } catch (_: Exception) {}
    }

    fun renameSidecarLrc(oldAudio: File, cleanNewBaseName: String) {
        try {
            val src = findSidecarLrc(oldAudio) ?: return
            val parent = oldAudio.parentFile ?: return
            val target = File(parent, "$cleanNewBaseName.lrc")
            if (!src.renameTo(target)) {
                src.copyTo(target, overwrite = true)
                src.delete()
            }
        } catch (_: Exception) {}
    }

    fun deleteSidecarLrc(audioFile: File) {
        try {
            findSidecarLrc(audioFile)?.delete()
        } catch (_: Exception) {}
    }

    /** Parsea un archivo LRC o texto plano completo, soportando cabeceras estándar, múltiples timestamps e intermedios instrumentales. */
    fun parseLrcDocument(
        raw: String,
        titleHint: String = "",
        artistHint: String = "",
        source: LyricsSource = LyricsSource.LOCAL_SIDECAR
    ): LyricsDocument {
        var ti = titleHint.trim()
        var ar = artistHint.trim()
        var headerOffsetMs = 0L

        val rawLines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val timedEntries = mutableListOf<Pair<Long, String>>()
        val plainCandidateLines = mutableListOf<String>()

        for (line in rawLines) {
            val meta = metaTagRegex.matchEntire(line)
            if (meta != null) {
                val key = meta.groupValues[1].lowercase(Locale.ROOT)
                val value = meta.groupValues[2].trim()
                when (key) {
                    "ti" -> if (value.isNotBlank()) ti = value
                    "ar" -> if (value.isNotBlank()) ar = value
                    "offset" -> value.replace("+", "").trim().toLongOrNull()?.let { headerOffsetMs = it }
                }
                continue
            }
            val matches = timestampRegex.findAll(line).toList()
            if (matches.isNotEmpty()) {
                val lyricText = line.replace(timestampRegex, "").trim()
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
                    timedEntries.add((mins * 60_000L + secs * 1_000L + millis) to lyricText)
                }
            } else if (!line.startsWith("[") || !line.endsWith("]") || line.length < 40) {
                plainCandidateLines.add(line)
            }
        }

        val nonEmptyTimedCount = timedEntries.count { it.second.isNotBlank() }
        if (nonEmptyTimedCount >= 2) {
            val sorted = timedEntries.sortedBy { it.first }
            val result = mutableListOf<LyricLine>()

            val firstSungIdx = sorted.indexOfFirst { it.second.isNotBlank() }
            if (firstSungIdx >= 0 && sorted[firstSungIdx].first >= INTRO_BREAK_MIN_MS) {
                result.add(
                    LyricLine(
                        timeMs = 0L,
                        text = "• • •",
                        endTimeMs = sorted[firstSungIdx].first,
                        isInstrumental = true
                    )
                )
            }

            for (i in sorted.indices) {
                val (tMs, txt) = sorted[i]
                if (txt.isBlank()) {
                    // Marcador explícito de pausa instrumental si dura al menos EXPLICIT_EMPTY_GAP_MIN_MS
                    val nextT = sorted.drop(i + 1).firstOrNull { it.second.isNotBlank() }?.first ?: continue
                    val prevAdded = result.lastOrNull()
                    if (prevAdded != null && !prevAdded.isInstrumental && (nextT - tMs) >= EXPLICIT_EMPTY_GAP_MIN_MS) {
                        result.add(LyricLine(timeMs = tMs, text = "• • •", endTimeMs = nextT, isInstrumental = true))
                    }
                    continue
                }

                val nextNonEmpty = sorted.drop(i + 1).firstOrNull { it.second.isNotBlank() }
                val nextExplicitGap = sorted.drop(i + 1).firstOrNull()?.takeIf { it.second.isBlank() }?.first
                val nextStopMs = when {
                    nextExplicitGap != null && nextExplicitGap > tMs -> nextExplicitGap
                    nextNonEmpty != null -> nextNonEmpty.first
                    else -> tMs + 4_500L
                }

                val hasImplicitLongBreak = nextExplicitGap == null &&
                    nextNonEmpty != null &&
                    (nextNonEmpty.first - tMs) >= INTER_VERSE_GAP_MIN_MS

                val lineEnd = if (hasImplicitLongBreak) {
                    tMs + DEFAULT_PRE_BREAK_HOLD_MS
                } else {
                    nextStopMs.coerceAtLeast(tMs + 600L)
                }

                result.add(LyricLine(timeMs = tMs, text = txt, endTimeMs = lineEnd, isInstrumental = false))

                if (hasImplicitLongBreak && nextNonEmpty != null) {
                    val breakStart = tMs + DEFAULT_PRE_BREAK_HOLD_MS
                    result.add(
                        LyricLine(
                            timeMs = breakStart,
                            text = "• • •",
                            endTimeMs = nextNonEmpty.first,
                            isInstrumental = true
                        )
                    )
                }
            }

            return LyricsDocument(
                title = ti,
                artist = ar,
                source = source,
                isSynced = true,
                offsetMs = headerOffsetMs,
                lines = result,
                rawLrc = raw
            )
        }

        // Fallback letra plana limpia
        val plainLines = rawLines
            .filter { metaTagRegex.matchEntire(it) == null }
            .map { it.replace(timestampRegex, "").trim() }
            .filter { it.isNotBlank() }
            .map { LyricLine(timeMs = -1L, text = it, endTimeMs = -1L, isInstrumental = false) }

        return LyricsDocument(
            title = ti,
            artist = ar,
            source = source,
            isSynced = false,
            offsetMs = 0L,
            lines = plainLines,
            rawLrc = raw
        )
    }

    fun parseLrc(raw: String): List<LyricLine> = parseLrcDocument(raw).lines

    fun toLrcText(lines: List<LyricLine>): String {
        val synced = lines.filter { it.timeMs >= 0L && !it.isInstrumental }
        if (synced.isEmpty()) {
            return lines.filter { !it.isInstrumental }.joinToString("\n") { it.text }
        }
        return synced.joinToString("\n") { line ->
            val mins = line.timeMs / 60_000L
            val secs = (line.timeMs % 60_000L) / 1000L
            val centis = (line.timeMs % 1000L) / 10L
            String.format(Locale.US, "[%02d:%02d.%02d] %s", mins, secs, centis, line.text)
        }
    }

    fun serializeDocument(
        title: String,
        artist: String,
        offsetMs: Long,
        lines: List<LyricLine>
    ): String {
        val sb = StringBuilder()
        if (title.isNotBlank()) sb.append("[ti:").append(title.trim()).append("]\n")
        if (artist.isNotBlank()) sb.append("[ar:").append(artist.trim()).append("]\n")
        sb.append("[offset:").append(offsetMs).append("]\n")
        sb.append("[by:RellyFi]\n")
        val body = toLrcText(lines)
        if (body.isNotBlank()) sb.append(body)
        return sb.toString()
    }

    /** Búsqueda binaria O(log n) para sincronización precisa a 60 fps. */
    fun findActiveLineIndex(lines: List<LyricLine>, effectivePosMs: Long): Int {
        if (lines.isEmpty()) return -1
        if (lines.none { it.timeMs >= 0L }) return -1
        var low = 0
        var high = lines.lastIndex
        var best = -1
        val target = effectivePosMs + 80L
        while (low <= high) {
            val mid = (low + high) ushr 1
            val t = lines[mid].timeMs
            if (t >= 0L && t <= target) {
                best = mid
                low = mid + 1
            } else if (t < 0L) {
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return best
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
            val newBase = newFile.nameWithoutExtension.lowercase(Locale.ROOT)
            val existing = json.optString(newBase).takeIf { it.isNotBlank() }
            val finalOrig = existing ?: cleanOrig
            json.put(newBase, finalOrig)
            json.put(newFile.name.lowercase(Locale.ROOT), finalOrig)
            writeAtomicFile(f, json.toString())
        } catch (_: Exception) {}
    }

    fun resolveReferenceTitle(context: Context, songPath: String, displayTitle: String): String {
        val currentBase = if (isLocalAudioPath(songPath)) {
            File(songPath).nameWithoutExtension
        } else {
            displayTitle
        }
        try {
            val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics")
            val f = File(lyricsDir, ".original_titles.json")
            if (f.exists()) {
                val json = JSONObject(f.readText(Charsets.UTF_8))
                val saved = json.optString(currentBase.lowercase(Locale.ROOT)).takeIf { it.isNotBlank() }
                    ?: json.optString(displayTitle.trim().lowercase(Locale.ROOT)).takeIf { it.isNotBlank() }
                if (!saved.isNullOrBlank()) {
                    return saved.replace("_", " ").trim()
                }
            }
        } catch (_: Exception) {}
        return (if (currentBase.isNotBlank()) currentBase else displayTitle).replace("_", " ").trim()
    }

    private fun offsetKeyFor(songPath: String, displayTitle: String): String {
        val base = if (isLocalAudioPath(songPath)) {
            File(songPath).nameWithoutExtension
        } else {
            extractVideoId(songPath) ?: displayTitle
        }
        return base.trim().lowercase(Locale.ROOT).ifEmpty { "default_track" }
    }

    fun getOffsetMs(context: Context, songPath: String, displayTitle: String): Long {
        if (isLocalAudioPath(songPath)) {
            val sidecar = findSidecarLrc(File(songPath))
            if (sidecar != null) {
                return try {
                    val doc = parseLrcDocument(sidecar.readText(Charsets.UTF_8))
                    if (doc.offsetMs != 0L) doc.offsetMs else readLegacyOffsetMs(context, songPath, displayTitle)
                } catch (_: Exception) {
                    readLegacyOffsetMs(context, songPath, displayTitle)
                }
            }
        }
        return readLegacyOffsetMs(context, songPath, displayTitle)
    }

    private fun readLegacyOffsetMs(context: Context, songPath: String, displayTitle: String): Long {
        return try {
            val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics")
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
            writeAtomicFile(f, json.toString())

            // Actualizar cabecera [offset:] dentro del archivo .lrc si existe
            val targets = mutableListOf<File>()
            if (isLocalAudioPath(songPath)) {
                findSidecarLrc(File(songPath))?.let { targets.add(it) }
            }
            targets.add(streamCacheLrcFile(context, songPath, displayTitle))

            for (lrcFile in targets) {
                if (!lrcFile.exists() || lrcFile.length() == 0L) continue
                val raw = lrcFile.readText(Charsets.UTF_8)
                val updated = if (raw.contains(Regex("""\[offset:[^\]]*\]""", RegexOption.IGNORE_CASE))) {
                    raw.replace(Regex("""\[offset:[^\]]*\]""", RegexOption.IGNORE_CASE), "[offset:$offsetMs]")
                } else {
                    "[offset:$offsetMs]\n$raw"
                }
                writeAtomicFile(lrcFile, updated)
            }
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
            if (isLocalAudioPath(songPath)) {
                val f = File(songPath)
                json.put(f.name, cleanUrl)
                json.put(f.nameWithoutExtension.lowercase(Locale.ROOT), cleanUrl)
            }
            extractVideoId(cleanUrl)?.let { vid -> json.put("vid_$vid", cleanUrl) }
            if (displayTitle.isNotBlank()) {
                json.put(displayTitle.trim().lowercase(Locale.ROOT), cleanUrl)
            }
            writeAtomicFile(mapFile, json.toString())
        } catch (_: Exception) {}
    }

    fun resolveVideoUrlForSong(context: Context, songPath: String, displayTitle: String): String? {
        extractVideoId(songPath)?.let { return "https://www.youtube.com/watch?v=$it" }
        try {
            val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics")
            val mapFile = File(lyricsDir, ".sources.json")
            if (mapFile.exists()) {
                val json = JSONObject(mapFile.readText(Charsets.UTF_8))
                val base = if (isLocalAudioPath(songPath)) File(songPath).nameWithoutExtension else displayTitle
                val normTitle = normalizeMetadata(displayTitle, "").second
                for (k in listOf(base, base.lowercase(Locale.ROOT), displayTitle.trim(), displayTitle.trim().lowercase(Locale.ROOT), normTitle.lowercase(Locale.ROOT))) {
                    if (k.isBlank()) continue
                    val v = json.optString(k)
                    if (v.isNotBlank() && extractVideoId(v) != null) return v
                }
            }
        } catch (_: Exception) {}
        return null
    }

    fun streamCacheLrcFile(context: Context, songPath: String, displayTitle: String): File {
        val lyricsDir = File(context.getExternalFilesDir(null), "Base-Lyrics").apply { mkdirs() }
        val vid = extractVideoId(songPath)
        val safeName = if (vid != null) {
            "yt_$vid"
        } else {
            val ref = resolveReferenceTitle(context, songPath, displayTitle)
            ref.replace(Regex("""[^a-zA-Z0-9áéíóúÁÉÍÓÚñÑ _-]"""), "")
                .trim()
                .ifEmpty { "stream_track" }
        }
        return File(lyricsDir, "$safeName.lrc")
    }

    fun saveCustomLrcForTrack(
        context: Context,
        songPath: String,
        displayTitle: String,
        rawContent: String,
        artistHint: String = "",
        source: LyricsSource = LyricsSource.MANUAL
    ): LyricsDocument {
        val (cleanArtist, cleanTrack) = normalizeMetadata(displayTitle, artistHint)
        val titleOut = cleanTrack.ifBlank { displayTitle }
        val doc = parseLrcDocument(rawContent, titleHint = titleOut, artistHint = cleanArtist, source = source)
        val existingOffset = if (doc.offsetMs != 0L) doc.offsetMs else getOffsetMs(context, songPath, displayTitle)
        val serialized = serializeDocument(titleOut, cleanArtist, existingOffset, doc.lines)

        if (isLocalAudioPath(songPath)) {
            val audioFile = File(songPath)
            if (audioFile.exists() || audioFile.parentFile != null) {
                writeSidecarLrcAtomic(audioFile, serialized)
            }
        } else {
            writeAtomicFile(streamCacheLrcFile(context, songPath, displayTitle), serialized)
        }
        return doc.copy(offsetMs = existingOffset)
    }

    fun fetchOrLoadLyrics(context: Context, songPath: String, displayTitle: String, forceRefresh: Boolean = false): List<LyricLine> {
        return kotlinx.coroutines.runBlocking {
            LyricsRepository.resolveLyricsForTrack(
                context = context,
                songPath = songPath,
                displayTitle = displayTitle,
                durationHintSec = 0,
                forceRefresh = forceRefresh
            )?.lines.orEmpty()
        }
    }
}

class KaraokeLineView(context: Context) : LinearLayout(context) {
    var progressRatio: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (kotlin.math.abs(field - clamped) > 0.008f) {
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
    var isDarkMode: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var isInstrumentalLine: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    val txtTime: TextView
    val txtLyric: TextView

    private val basePillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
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
            fontFeatureSettings = "tnum"
            setPadding(0, 0, 18, 0)
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }
        txtLyric = TextView(context).apply {
            textSize = 14.5f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        addView(txtTime)
        addView(txtLyric)
    }

    override fun onDraw(canvas: Canvas) {
        if (isCurrentLine && width > 0 && height > 0) {
            pillRect.set(2f, 2f, width - 2f, height - 2f)
            clipRounded.reset()
            clipRounded.addRoundRect(pillRect, 22f, 22f, Path.Direction.CW)

            basePillPaint.color = if (isDarkMode) Color.argb(26, 255, 255, 255) else Color.argb(20, 0, 0, 0)
            canvas.drawRoundRect(pillRect, 22f, 22f, basePillPaint)

            canvas.save()
            canvas.clipPath(clipRounded)
            sweepPaint.color = if (isDarkMode) Color.argb(54, 255, 255, 255) else Color.argb(40, 0, 0, 0)
            canvas.drawRect(0f, 0f, width * progressRatio, height.toFloat(), sweepPaint)
            canvas.restore()
        }

        if (isInstrumentalLine && width > 0 && height > 0) {
            val baseColor = if (isDarkMode) Color.WHITE else Color.BLACK
            val cx = width * 0.5f
            val cy = height * 0.5f
            val spacing = resources.displayMetrics.density * 14f
            val baseRadius = resources.displayMetrics.density * 3.4f

            for (idx in 0..2) {
                val threshold = idx / 3f
                val pulse = if (isCurrentLine) {
                    val local = ((progressRatio - threshold) * 3f).coerceIn(0f, 1f)
                    if (local > 0f) (0.55f + 0.45f * local) else 0.35f
                } else {
                    0.35f
                }
                val r = if (isCurrentLine && progressRatio >= threshold) baseRadius * 1.22f else baseRadius
                dotPaint.color = baseColor
                dotPaint.alpha = (pulse * 255f).toInt().coerceIn(85, 255)
                canvas.drawCircle(cx + (idx - 1) * spacing, cy, r, dotPaint)
            }
            return
        }

        super.onDraw(canvas)
    }
}
