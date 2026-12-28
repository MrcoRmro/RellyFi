package com.sdm.music

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class LrclibCandidate(
    val id: Long,
    val trackName: String,
    val artistName: String,
    val albumName: String,
    val durationSec: Int,
    val isSynced: Boolean,
    val syncedLyrics: String,
    val plainLyrics: String,
    val score: Int
)

object LrclibClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("User-Agent", "RellyFi/${BuildConfig.VERSION_NAME} (https://github.com/MrcoRmro/RellyFi)")
                .build()
            chain.proceed(req)
        }
        .build()

    data class LrclibResolution(
        val syncedRaw: String?,
        val plainRaw: String?,
        val trackName: String,
        val artistName: String
    )

    suspend fun fetchBestMatch(
        rawTitle: String,
        rawArtist: String,
        durationSeconds: Int
    ): LrclibResolution? = withContext(Dispatchers.IO) {
        val (cleanArtist, cleanTrack) = LrcManager.normalizeMetadata(rawTitle, rawArtist)
        if (cleanTrack.isBlank()) return@withContext null

        val wantVariant = LrcManager.hasVariantKeyword(rawTitle) || LrcManager.hasVariantKeyword(cleanTrack)

        // 1. Intento exacto via /api/get cuando hay artista, título y duración
        if (cleanArtist.isNotBlank()) {
            queryExact(cleanTrack, cleanArtist, durationSeconds)?.let { exact ->
                val durOk = durationSeconds <= 0 || exact.durationSec <= 0 ||
                    abs(exact.durationSec - durationSeconds) <= 8
                val variantBad = !wantVariant &&
                    (LrcManager.hasVariantKeyword(exact.trackName) || LrcManager.hasVariantKeyword(exact.albumName))
                if (durOk && !variantBad && exact.isSynced) {
                    return@withContext LrclibResolution(
                        syncedRaw = exact.syncedLyrics,
                        plainRaw = exact.plainLyrics.ifBlank { null },
                        trackName = exact.trackName,
                        artistName = exact.artistName
                    )
                }
            }
        }

        // 2. Búsqueda con puntuación por coincidencia exacta, ±6s duración y rechazo de remixes/slowed
        val candidates = searchCandidatesInternal(cleanTrack, cleanArtist, durationSeconds, wantVariant)
        val bestSynced = candidates.firstOrNull { it.isSynced && it.score >= 400 }
            ?: candidates.firstOrNull { it.isSynced }
        val bestPlain = candidates.firstOrNull { it.plainLyrics.isNotBlank() }

        if (bestSynced != null) {
            return@withContext LrclibResolution(
                syncedRaw = bestSynced.syncedLyrics,
                plainRaw = bestSynced.plainLyrics.ifBlank { bestPlain?.plainLyrics },
                trackName = bestSynced.trackName.ifBlank { cleanTrack },
                artistName = bestSynced.artistName.ifBlank { cleanArtist }
            )
        }

        if (bestPlain != null) {
            return@withContext LrclibResolution(
                syncedRaw = null,
                plainRaw = bestPlain.plainLyrics,
                trackName = bestPlain.trackName.ifBlank { cleanTrack },
                artistName = bestPlain.artistName.ifBlank { cleanArtist }
            )
        }
        null
    }

    suspend fun searchManualCandidates(
        trackQuery: String,
        artistQuery: String,
        durationSeconds: Int
    ): List<LrclibCandidate> = withContext(Dispatchers.IO) {
        val cleanTrack = trackQuery.trim()
        val cleanArtist = artistQuery.trim()
        if (cleanTrack.isBlank() && cleanArtist.isBlank()) return@withContext emptyList()
        val wantVariant = LrcManager.hasVariantKeyword("$cleanTrack $cleanArtist")
        searchCandidatesInternal(cleanTrack, cleanArtist, durationSeconds, wantVariant)
    }

    suspend fun fetchAndSaveLyrics(
        mediaFile: File,
        rawTitle: String,
        rawArtist: String,
        durationSeconds: Int
    ): File? = withContext(Dispatchers.IO) {
        val res = fetchBestMatch(rawTitle, rawArtist, durationSeconds) ?: return@withContext null
        val rawText = res.syncedRaw ?: res.plainRaw ?: return@withContext null
        val doc = LrcManager.parseLrcDocument(
            raw = rawText,
            titleHint = res.trackName,
            artistHint = res.artistName,
            source = LyricsSource.LRCLIB
        )
        val content = LrcManager.serializeDocument(doc.title, doc.artist, 0L, doc.lines)
        LrcManager.writeSidecarLrcAtomic(mediaFile, content)
    }

    private fun queryExact(track: String, artist: String, durationSec: Int): LrclibCandidate? {
        val url = buildString {
            append("https://lrclib.net/api/get?track_name=")
            append(encode(track))
            append("&artist_name=")
            append(encode(artist))
            if (durationSec > 0) append("&duration=").append(durationSec)
        }
        val request = Request.Builder().url(url).get().build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string() ?: return@use null
                parseCandidate(JSONObject(body), track, artist, durationSec, wantVariant = false)
            }
        }.getOrNull()
    }

    private fun searchCandidatesInternal(
        track: String,
        artist: String,
        targetDurationSec: Int,
        wantVariant: Boolean
    ): List<LrclibCandidate> {
        val urls = mutableListOf<String>()
        if (track.isNotBlank() && artist.isNotBlank()) {
            urls.add("https://lrclib.net/api/search?track_name=${encode(track)}&artist_name=${encode(artist)}")
        }
        val combinedQ = listOf(artist, track).filter { it.isNotBlank() }.joinToString(" ")
        if (combinedQ.isNotBlank()) {
            urls.add("https://lrclib.net/api/search?q=${encode(combinedQ)}")
        }

        val byId = LinkedHashMap<Long, LrclibCandidate>()
        for (url in urls) {
            val request = Request.Builder().url(url).get().build()
            val arr = runCatching {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) null else JSONArray(body)
                }
            }.getOrNull() ?: continue

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("instrumental", false)) continue
                val cand = parseCandidate(obj, track, artist, targetDurationSec, wantVariant) ?: continue
                val prev = byId[cand.id]
                if (prev == null || cand.score > prev.score) {
                    byId[cand.id] = cand
                }
            }
            if (byId.values.any { it.isSynced && it.score >= 1200 }) break
        }
        return byId.values.sortedByDescending { it.score }
    }

    private fun parseCandidate(
        obj: JSONObject,
        queryTrack: String,
        queryArtist: String,
        targetDurationSec: Int,
        wantVariant: Boolean
    ): LrclibCandidate? {
        val synced = obj.optString("syncedLyrics", "").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        val plain = obj.optString("plainLyrics", "").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        if (synced.isBlank() && plain.isBlank()) return null

        val trackName = obj.optString("trackName", "")
        val artistName = obj.optString("artistName", "")
        val albumName = obj.optString("albumName", "")
        val dur = obj.optDouble("duration", 0.0).toInt()
        val isSynced = synced.isNotBlank() && LrcManager.hasSyncedTimestamps(LrcManager.parseLrc(synced))

        var score = if (isSynced) 1000 else 150
        if (targetDurationSec > 0 && dur > 0) {
            val diff = abs(dur - targetDurationSec)
            score += when {
                diff <= 2 -> 500
                diff <= 6 -> 350
                diff <= 10 -> 40
                diff <= 20 -> -250
                else -> -600
            }
        }
        if (!wantVariant) {
            if (LrcManager.hasVariantKeyword(trackName) || LrcManager.hasVariantKeyword(albumName)) {
                score -= 700
            }
        }
        val qLowTrack = queryTrack.lowercase(Locale.ROOT)
        val cLowTrack = trackName.lowercase(Locale.ROOT)
        if (qLowTrack.isNotBlank()) {
            when {
                cLowTrack == qLowTrack -> score += 220
                cLowTrack.contains(qLowTrack) || qLowTrack.contains(cLowTrack) -> score += 110
            }
        }
        val qLowArtist = queryArtist.lowercase(Locale.ROOT)
        val cLowArtist = artistName.lowercase(Locale.ROOT)
        if (qLowArtist.isNotBlank()) {
            when {
                cLowArtist == qLowArtist -> score += 180
                cLowArtist.contains(qLowArtist) || qLowArtist.contains(cLowArtist) -> score += 90
            }
        }

        return LrclibCandidate(
            id = obj.optLong("id", (trackName + artistName + dur).hashCode().toLong()),
            trackName = trackName,
            artistName = artistName,
            albumName = albumName,
            durationSec = dur,
            isSynced = isSynced,
            syncedLyrics = synced,
            plainLyrics = plain,
            score = score
        )
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
