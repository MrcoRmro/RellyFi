package com.sdm.music

import android.content.Context
import android.media.MediaMetadataRetriever
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object LyricsRepository {
    private const val TAG = "RellyFiLyrics"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val memoryCache = ConcurrentHashMap<String, LyricsDocument>()
    private val inFlightPrefetches = ConcurrentHashMap.newKeySet<String>()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun invalidateCache(songPath: String) {
        memoryCache.remove(songPath)
    }

    /** Prefetch no bloqueante para descargas (single o playlist): guarda .sources.json + sidecar .lrc en paralelo. */
    fun prefetchLyricsForDownloadAsync(
        context: Context,
        targetAudioFile: File?,
        videoUrl: String?,
        titleHint: String? = null,
        artistHint: String? = null
    ) {
        val cleanUrl = videoUrl?.trim().orEmpty()
        val pathKey = targetAudioFile?.absolutePath ?: cleanUrl
        if (pathKey.isBlank() || !inFlightPrefetches.add(pathKey)) return

        val appCtx = context.applicationContext
        prefetchScope.launch {
            try {
                if (cleanUrl.isNotBlank()) {
                    val targetPath = targetAudioFile?.absolutePath ?: cleanUrl
                    LrcManager.saveVideoSourceForSong(
                        appCtx,
                        targetPath,
                        titleHint ?: targetAudioFile?.nameWithoutExtension.orEmpty(),
                        cleanUrl
                    )
                }
                if (targetAudioFile != null && targetAudioFile.exists()) {
                    if (LrcManager.findSidecarLrc(targetAudioFile) == null) {
                        resolveLyricsForTrack(
                            context = appCtx,
                            songPath = targetAudioFile.absolutePath,
                            displayTitle = titleHint?.takeIf { it.isNotBlank() } ?: targetAudioFile.nameWithoutExtension,
                            artistHint = artistHint.orEmpty(),
                            durationHintSec = 0,
                            videoIdOverride = LrcManager.extractVideoId(cleanUrl),
                            forceRefresh = false
                        )
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Prefetch omitido: ${e.message}")
            } finally {
                inFlightPrefetches.remove(pathKey)
            }
        }
    }

    /**
     * Cascada completa de búsqueda (en Dispatchers.IO, cero yt-dlp / QuickJS):
     * 0. Sidecar .lrc local (0 ms, 100% offline)
     * 1. LRCLIB (/api/get + /api/search con prioridad synced ±6s, fallback plain)
     * 2. YouTube Music InnerTube (WEB_REMIX / ANDROID_MUSIC)
     * 3. Genius HTTP liviano (letra plana limpia)
     * 4. Subtítulos de YouTube (captions / timedtext json3)
     */
    suspend fun resolveLyricsForTrack(
        context: Context,
        songPath: String,
        displayTitle: String,
        artistHint: String = "",
        durationHintSec: Int = 0,
        videoIdOverride: String? = null,
        forceRefresh: Boolean = false
    ): LyricsDocument? = withContext(Dispatchers.IO) {
        if (songPath.isBlank() && displayTitle.isBlank()) return@withContext null

        val isLocal = LrcManager.isLocalAudioPath(songPath)
        val localFile = if (isLocal) File(songPath) else null
        val savedOffset = LrcManager.getOffsetMs(context, songPath, displayTitle)

        if (!forceRefresh) {
            memoryCache[songPath]?.let { cached ->
                return@withContext cached.copy(offsetMs = savedOffset)
            }
            // Tier 0: Sidecar .lrc junto al archivo de audio o caché de streaming
            val tier0File = if (localFile != null) {
                LrcManager.findSidecarLrc(localFile)
            } else {
                LrcManager.streamCacheLrcFile(context, songPath, displayTitle).takeIf { it.exists() && it.length() > 0L }
            }
            if (tier0File != null) {
                val raw = runCatching { tier0File.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
                if (raw.isNotBlank()) {
                    val doc = LrcManager.parseLrcDocument(
                        raw = raw,
                        titleHint = displayTitle,
                        artistHint = artistHint,
                        source = LyricsSource.LOCAL_SIDECAR
                    )
                    if (doc.lines.isNotEmpty()) {
                        val resolvedOffset = if (doc.offsetMs != 0L) doc.offsetMs else savedOffset
                        val outDoc = doc.copy(offsetMs = resolvedOffset)
                        memoryCache[songPath] = outDoc
                        return@withContext outDoc
                    }
                }
            }
        }

        // Extraer metadata real del archivo local (ID3 artist/title/duración)
        var metaTitle = ""
        var metaArtist = artistHint
        var durationSec = durationHintSec
        if (localFile != null && localFile.exists()) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(localFile.absolutePath)
                metaTitle = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim()
                val tagArtist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
                if (metaArtist.isBlank() && tagArtist.isNotBlank()) metaArtist = tagArtist
                if (durationSec <= 0) {
                    val ms = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    if (ms > 0L) durationSec = (ms / 1000L).toInt()
                }
            } catch (_: Exception) {
            } finally {
                try { mmr.release() } catch (_: Exception) {}
            }
        }

        val referenceTitle = LrcManager.resolveReferenceTitle(context, songPath, displayTitle)
        val queryTitleInput = when {
            metaTitle.isNotBlank() && referenceTitle.contains(" - ") -> referenceTitle
            metaTitle.isNotBlank() -> metaTitle
            else -> referenceTitle
        }
        val (cleanArtist, cleanTrack) = LrcManager.normalizeMetadata(queryTitleInput, metaArtist)
        val resolvedVideoId = videoIdOverride
            ?: LrcManager.extractVideoId(songPath)
            ?: LrcManager.resolveVideoUrlForSong(context, songPath, displayTitle)?.let { LrcManager.extractVideoId(it) }

        var chosenDoc: LyricsDocument? = null
        var lrclibPlainBackup: LrclibClient.LrclibResolution? = null

        // Tier 1: LRCLIB
        if (cleanTrack.isNotBlank()) {
            val lrclibRes = LrclibClient.fetchBestMatch(queryTitleInput, metaArtist, durationSec)
            if (lrclibRes != null) {
                if (!lrclibRes.syncedRaw.isNullOrBlank()) {
                    val parsed = LrcManager.parseLrcDocument(
                        raw = lrclibRes.syncedRaw,
                        titleHint = lrclibRes.trackName.ifBlank { cleanTrack },
                        artistHint = lrclibRes.artistName.ifBlank { cleanArtist },
                        source = LyricsSource.LRCLIB
                    )
                    if (parsed.isSynced) chosenDoc = parsed
                }
                if (chosenDoc == null && !lrclibRes.plainRaw.isNullOrBlank()) {
                    lrclibPlainBackup = lrclibRes
                }
            }
        }

        // Tier 2: YouTube Music vía InnerTube (prioriza sincronizada si existe; también aporta plana)
        var ytmPlainBackup: LyricsDocument? = null
        if (chosenDoc == null && !resolvedVideoId.isNullOrBlank()) {
            val ytmDoc = fetchYouTubeMusicLyrics(resolvedVideoId, cleanTrack, cleanArtist)
            if (ytmDoc != null && ytmDoc.lines.isNotEmpty()) {
                if (ytmDoc.isSynced) {
                    chosenDoc = ytmDoc
                } else {
                    ytmPlainBackup = ytmDoc
                }
            }
        }

        // Fallback dentro de Tier 1: LRCLIB plain si no hubo sincronizada arriba
        val lrclibPlain = lrclibPlainBackup
        val plainRaw = lrclibPlain?.plainRaw
        if (chosenDoc == null && lrclibPlain != null && !plainRaw.isNullOrBlank()) {
            val parsed = LrcManager.parseLrcDocument(
                raw = plainRaw,
                titleHint = lrclibPlain.trackName.ifBlank { cleanTrack },
                artistHint = lrclibPlain.artistName.ifBlank { cleanArtist },
                source = LyricsSource.LRCLIB
            )
            if (parsed.lines.isNotEmpty()) chosenDoc = parsed
        }

        // Fallback dentro de Tier 2: YT Music plain
        if (chosenDoc == null && ytmPlainBackup != null) {
            chosenDoc = ytmPlainBackup
        }

        // Tier 3: Genius (HTTP liviano)
        if (chosenDoc == null && cleanTrack.isNotBlank()) {
            chosenDoc = fetchGeniusLyrics(cleanArtist, cleanTrack)
        }

        // Tier 4: Subtítulos de YouTube (captions / timedtext)
        if (chosenDoc == null && !resolvedVideoId.isNullOrBlank()) {
            chosenDoc = fetchYouTubeCaptionsLyrics(resolvedVideoId, cleanTrack, cleanArtist)
        }

        val finalDoc = chosenDoc ?: return@withContext null
        val persistedOffset = if (finalDoc.offsetMs != 0L) finalDoc.offsetMs else savedOffset
        val resultDoc = finalDoc.copy(offsetMs = persistedOffset)

        // Persistencia offline automática en formato .lrc estándar (atómica .lrc.tmp -> .lrc)
        val serialized = LrcManager.serializeDocument(
            title = resultDoc.title.ifBlank { cleanTrack },
            artist = resultDoc.artist.ifBlank { cleanArtist },
            offsetMs = persistedOffset,
            lines = resultDoc.lines
        )
        if (localFile != null && localFile.exists()) {
            LrcManager.writeSidecarLrcAtomic(localFile, serialized)
        } else {
            LrcManager.writeAtomicFile(LrcManager.streamCacheLrcFile(context, songPath, displayTitle), serialized)
        }

        memoryCache[songPath] = resultDoc
        Log.d(TAG, "Resuelta letra [${resultDoc.source.badge}, synced=${resultDoc.isSynced}, lines=${resultDoc.lines.size}] para '${cleanTrack}'")
        resultDoc
    }

    // ===================== TIER 2: YOUTUBE MUSIC INNERTUBE =====================

    private fun fetchYouTubeMusicLyrics(videoId: String, trackHint: String, artistHint: String): LyricsDocument? {
        try {
            val webRemixCtx = JSONObject().put(
                "client",
                JSONObject()
                    .put("clientName", "WEB_REMIX")
                    .put("clientVersion", "1.20250101.01.00")
                    .put("hl", "es")
                    .put("gl", "AR")
            )
            val nextBody = JSONObject()
                .put("context", webRemixCtx)
                .put("videoId", videoId)

            val nextJson = postJson(
                url = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false",
                body = nextBody,
                userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/132.0.0.0 Safari/537.36",
                origin = "https://music.youtube.com"
            ) ?: return null

            val tabs = nextJson.optJSONObject("contents")
                ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
                ?.optJSONObject("tabbedRenderer")
                ?.optJSONObject("watchNextTabbedResultsRenderer")
                ?.optJSONArray("tabs") ?: return null

            var lyricsBrowseId = ""
            for (i in 0 until tabs.length()) {
                val tr = tabs.optJSONObject(i)?.optJSONObject("tabRenderer") ?: continue
                val bid = tr.optJSONObject("endpoint")?.optJSONObject("browseEndpoint")?.optString("browseId", "").orEmpty()
                val title = tr.optString("title", "")
                if (bid.startsWith("MPLYt", ignoreCase = true) ||
                    title.contains("letra", true) ||
                    title.contains("lyric", true)
                ) {
                    if (bid.isNotBlank()) {
                        lyricsBrowseId = bid
                        break
                    }
                }
            }
            if (lyricsBrowseId.isBlank()) return null

            // 2a. ANDROID_MUSIC devuelve timedLyricsModel (sincronizada si trae cueRange, o plana)
            val androidMusicCtx = JSONObject().put(
                "client",
                JSONObject()
                    .put("clientName", "ANDROID_MUSIC")
                    .put("clientVersion", "7.27.52")
                    .put("androidSdkVersion", 34)
                    .put("hl", "es")
                    .put("gl", "AR")
            )
            val androidBrowse = postJson(
                url = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
                body = JSONObject().put("context", androidMusicCtx).put("browseId", lyricsBrowseId),
                userAgent = "com.google.android.apps.youtube.music/7.27.52 (Linux; U; Android 14)",
                origin = "https://music.youtube.com"
            )
            val timedArr = androidBrowse?.optJSONObject("contents")
                ?.optJSONObject("elementRenderer")
                ?.optJSONObject("newElement")
                ?.optJSONObject("type")
                ?.optJSONObject("componentType")
                ?.optJSONObject("model")
                ?.optJSONObject("timedLyricsModel")
                ?.optJSONObject("lyricsData")
                ?.optJSONArray("timedLyricsData")

            if (timedArr != null && timedArr.length() > 0) {
                val lrcSb = StringBuilder()
                val plainLines = mutableListOf<String>()
                var hasCues = false
                for (i in 0 until timedArr.length()) {
                    val row = timedArr.optJSONObject(i) ?: continue
                    val text = row.optString("lyricLine", "").trim()
                    val cue = row.optJSONObject("cueRange")
                    val startMs = cue?.optString("startTimeMilliseconds", "")?.toLongOrNull() ?: -1L
                    if (startMs >= 0L && text.isNotBlank()) {
                        hasCues = true
                        val mins = startMs / 60_000L
                        val secs = (startMs % 60_000L) / 1000L
                        val centis = (startMs % 1000L) / 10L
                        lrcSb.append(String.format(Locale.US, "[%02d:%02d.%02d] %s\n", mins, secs, centis, text))
                    } else if (text.isNotBlank()) {
                        plainLines.add(text)
                    }
                }
                if (hasCues) {
                    val doc = LrcManager.parseLrcDocument(lrcSb.toString(), trackHint, artistHint, LyricsSource.YOUTUBE_MUSIC)
                    if (doc.lines.isNotEmpty()) return doc
                }
                if (plainLines.size >= 3) {
                    return LrcManager.parseLrcDocument(plainLines.joinToString("\n"), trackHint, artistHint, LyricsSource.YOUTUBE_MUSIC)
                }
            }

            // 2b. Fallback WEB_REMIX musicDescriptionShelfRenderer
            val webBrowse = postJson(
                url = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
                body = JSONObject().put("context", webRemixCtx).put("browseId", lyricsBrowseId),
                userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/132.0.0.0 Safari/537.36",
                origin = "https://music.youtube.com"
            ) ?: return null

            val sections = webBrowse.optJSONObject("contents")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents") ?: return null
            for (i in 0 until sections.length()) {
                val runs = sections.optJSONObject(i)
                    ?.optJSONObject("musicDescriptionShelfRenderer")
                    ?.optJSONObject("description")
                    ?.optJSONArray("runs") ?: continue
                val text = buildString {
                    for (r in 0 until runs.length()) {
                        append(runs.optJSONObject(r)?.optString("text", "").orEmpty())
                    }
                }.trim()
                if (text.isNotBlank()) {
                    val doc = LrcManager.parseLrcDocument(text, trackHint, artistHint, LyricsSource.YOUTUBE_MUSIC)
                    if (doc.lines.size >= 2) return doc
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "YT Music error: ${e.message}")
        }
        return null
    }

    // ===================== TIER 3: GENIUS HTTP =====================

    private fun fetchGeniusLyrics(cleanArtist: String, cleanTrack: String): LyricsDocument? {
        try {
            val q = listOf(cleanArtist, cleanTrack).filter { it.isNotBlank() }.joinToString(" ")
            if (q.isBlank()) return null

            val searchRaw = httpGet(
                url = "https://genius.com/api/search/multi?q=${URLEncoder.encode(q, "UTF-8")}",
                userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/132.0.0.0 Safari/537.36"
            ) ?: return null

            val sections = JSONObject(searchRaw).optJSONObject("response")?.optJSONArray("sections") ?: return null
            var bestUrl = ""
            var bestTitle = cleanTrack
            var bestArtist = cleanArtist

            val trackTokens = tokenize(cleanTrack)
            val artistTokens = tokenize(cleanArtist)

            for (s in 0 until sections.length()) {
                val sec = sections.optJSONObject(s) ?: continue
                val type = sec.optString("type", "")
                if (type != "top_hit" && type != "song") continue
                val hits = sec.optJSONArray("hits") ?: continue
                for (h in 0 until hits.length()) {
                    val hit = hits.optJSONObject(h) ?: continue
                    if (hit.optString("type") != "song") continue
                    val res = hit.optJSONObject("result") ?: continue
                    val url = res.optString("url", "")
                    val title = res.optString("title", "")
                    val artist = res.optJSONObject("primary_artist")?.optString("name", "").orEmpty()
                    val full = res.optString("full_title", "$title $artist")
                    if (url.isBlank() || title.isBlank()) continue

                    val titleOk = trackTokens.isEmpty() || trackTokens.any { title.lowercase(Locale.ROOT).contains(it) }
                    val artistOk = artistTokens.isEmpty() || artistTokens.any {
                        artist.lowercase(Locale.ROOT).contains(it) || full.lowercase(Locale.ROOT).contains(it)
                    }
                    if (titleOk && artistOk) {
                        bestUrl = url
                        bestTitle = title
                        if (artist.isNotBlank()) bestArtist = artist
                        break
                    }
                }
                if (bestUrl.isNotBlank()) break
            }
            if (bestUrl.isBlank()) return null

            val html = httpGet(
                url = bestUrl,
                userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/132.0.0.0 Safari/537.36"
            ) ?: return null

            val rawDivs = extractBalancedDivContents(html, """data-lyrics-container="true"""")
            if (rawDivs.isEmpty()) return null

            val cleanedText = rawDivs.joinToString("\n") { block ->
                var clean = stripBalancedDivsWithMarker(block, """data-exclude-from-selection="true"""")
                clean = clean.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
                    .replace(Regex("""</?(?:p|div|li|h[1-6])[^>]*>""", RegexOption.IGNORE_CASE), "\n")
                    .replace(Regex("""<[^>]+>"""), "")
                decodeHtmlEntities(clean)
            }

            val finalLines = cleanedText.lineSequence()
                .map { it.trim() }
                .filter { line ->
                    line.isNotBlank() && !line.matches(Regex("""^.{0,80}\bLyrics$"""))
                }
                .toList()

            if (finalLines.size < 3) return null
            return LrcManager.parseLrcDocument(
                raw = finalLines.joinToString("\n"),
                titleHint = bestTitle,
                artistHint = bestArtist,
                source = LyricsSource.GENIUS
            )
        } catch (e: Exception) {
            Log.d(TAG, "Genius error: ${e.message}")
            return null
        }
    }

    // ===================== TIER 4: YOUTUBE CAPTIONS (TIMEDTEXT) =====================

    private fun fetchYouTubeCaptionsLyrics(videoId: String, trackHint: String, artistHint: String): LyricsDocument? {
        try {
            val iosCtx = JSONObject().put(
                "client",
                JSONObject()
                    .put("clientName", "IOS")
                    .put("clientVersion", "20.10.4")
                    .put("hl", "es")
                    .put("gl", "AR")
            )
            val playerJson = postJson(
                url = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                body = JSONObject().put("context", iosCtx).put("videoId", videoId),
                userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                origin = "https://www.youtube.com"
            ) ?: return null

            val captionTracks = playerJson.optJSONObject("captions")
                ?.optJSONObject("playerCaptionsTracklistRenderer")
                ?.optJSONArray("captionTracks") ?: return null
            if (captionTracks.length() == 0) return null

            var chosenUrl = ""
            var bestScore = Int.MIN_VALUE
            for (i in 0 until captionTracks.length()) {
                val tr = captionTracks.optJSONObject(i) ?: continue
                val baseUrl = tr.optString("baseUrl", "")
                if (baseUrl.isBlank()) continue
                val kind = tr.optString("kind", "")
                val lang = tr.optString("languageCode", "").lowercase(Locale.ROOT)
                var score = 0
                if (kind != "asr") score += 200 else score -= 120
                when {
                    lang.startsWith("es") -> score += 60
                    lang.startsWith("en") -> score += 45
                    else -> score += 20
                }
                if (score > bestScore) {
                    bestScore = score
                    chosenUrl = baseUrl
                }
            }
            if (chosenUrl.isBlank()) return null

            val sep = if (chosenUrl.contains("?")) "&" else "?"
            val json3Raw = httpGet(
                url = "${chosenUrl}${sep}fmt=json3",
                userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/132.0.0.0 Safari/537.36"
            ) ?: return null

            val events = JSONObject(json3Raw).optJSONArray("events") ?: return null
            val sb = StringBuilder()
            var count = 0
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val segs = ev.optJSONArray("segs") ?: continue
                val startMs = ev.optLong("tStartMs", -1L)
                if (startMs < 0L) continue

                val rawText = buildString {
                    for (s in 0 until segs.length()) {
                        append(segs.optJSONObject(s)?.optString("utf8", "").orEmpty())
                    }
                }
                val clean = rawText
                    .replace('\n', ' ')
                    .replace("♪", "")
                    .replace("♫", "")
                    .replace(Regex("""\[(?:Música|Music|Aplausos|Applause|Risas)\]""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""\s{2,}"""), " ")
                    .trim()

                if (clean.isBlank()) continue
                val mins = startMs / 60_000L
                val secs = (startMs % 60_000L) / 1000L
                val centis = (startMs % 1000L) / 10L
                sb.append(String.format(Locale.US, "[%02d:%02d.%02d] %s\n", mins, secs, centis, clean))
                count++
            }
            if (count < 3) return null
            val doc = LrcManager.parseLrcDocument(sb.toString(), trackHint, artistHint, LyricsSource.YOUTUBE_CAPTIONS)
            return if (doc.lines.isNotEmpty()) doc else null
        } catch (e: Exception) {
            Log.d(TAG, "YT Captions error: ${e.message}")
            return null
        }
    }

    // ===================== HELPERS HTTP / HTML =====================

    private fun postJson(url: String, body: JSONObject, userAgent: String, origin: String): JSONObject? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Origin", origin)
                .header("Referer", "$origin/")
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) null else JSONObject(raw)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGet(url: String, userAgent: String): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string()?.takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 2 }

    private fun extractBalancedDivContents(html: String, marker: String): List<String> {
        val out = mutableListOf<String>()
        var idx = 0
        while (idx < html.length) {
            val pos = html.indexOf(marker, idx)
            if (pos < 0) break
            val gt = html.indexOf('>', pos)
            if (gt < 0) break
            val endDiv = findMatchingDivEnd(html, gt + 1)
            if (endDiv < 0) break
            out.add(html.substring(gt + 1, endDiv))
            idx = endDiv + 6
        }
        return out
    }

    private fun stripBalancedDivsWithMarker(fragment: String, marker: String): String {
        var result = fragment
        var safety = 0
        while (safety++ < 12) {
            val pos = result.indexOf(marker)
            if (pos < 0) break
            val openDiv = result.lastIndexOf("<div", pos)
            val gt = result.indexOf('>', pos)
            if (openDiv < 0 || gt < 0 || result.substring(openDiv, pos).contains('>')) break
            val endDiv = findMatchingDivEnd(result, gt + 1)
            if (endDiv < 0) break
            val closeGt = result.indexOf('>', endDiv)
            val tailIdx = if (closeGt >= 0) closeGt + 1 else endDiv + 6
            result = result.substring(0, openDiv) + result.substring(tailIdx)
        }
        return result
    }

    private fun findMatchingDivEnd(html: String, startPos: Int): Int {
        var depth = 1
        var cur = startPos
        while (cur < html.length && depth > 0) {
            val nextOpen = html.indexOf("<div", cur, ignoreCase = true)
            val nextClose = html.indexOf("</div", cur, ignoreCase = true)
            if (nextClose < 0) return -1
            if (nextOpen >= 0 && nextOpen < nextClose) {
                depth++
                cur = nextOpen + 4
            } else {
                depth--
                if (depth == 0) return nextClose
                cur = nextClose + 5
            }
        }
        return -1
    }

    private fun decodeHtmlEntities(input: String): String {
        var s = input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#x27;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        s = Regex("""&#x([0-9a-fA-F]+);""").replace(s) { m ->
            m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
        }
        s = Regex("""&#(\d+);""").replace(s) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }
        return s
    }
}
