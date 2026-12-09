package com.sdm.music

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Indice JSON ligero en cacheDir (TTL 24 h) con las URLs de avatares de artistas ya resueltas,
 * para no re-consultar yt-dlp en cada arranque de la app.
 * Formato: { "<artistKey>": { "u": "<url>", "t": <epochMs> } }
 */
class ArtistAvatarIndex(context: Context) {
    private val file = File(context.cacheDir, "artist_avatar_index.json")
    private val tmpFile = File(context.cacheDir, "artist_avatar_index.json.tmp")
    private val ttlMs = 24L * 60L * 60L * 1000L
    private val entries = LinkedHashMap<String, Pair<String, Long>>()
    private var loaded = false
    private val writer = Executors.newSingleThreadExecutor()

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        try {
            if (!file.isFile) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val now = System.currentTimeMillis()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val o = root.optJSONObject(k) ?: continue
                val url = o.optString("u", "")
                val ts = o.optLong("t", 0L)
                if (url.isNotBlank() && now - ts < ttlMs) entries[k] = url to ts
            }
        } catch (_: Exception) {
            entries.clear()
        }
    }

    @Synchronized
    fun get(key: String): String? {
        ensureLoaded()
        val e = entries[key] ?: return null
        return if (System.currentTimeMillis() - e.second < ttlMs && e.first.isNotBlank()) e.first else null
    }

    @Synchronized
    fun put(key: String, url: String) {
        if (key.isBlank() || url.isBlank()) return
        ensureLoaded()
        entries[key] = url to System.currentTimeMillis()
        val now = System.currentTimeMillis()
        val root = JSONObject()
        for ((k, v) in entries) {
            if (now - v.second < ttlMs) {
                root.put(k, JSONObject().put("u", v.first).put("t", v.second))
            }
        }
        val payload = root.toString()
        writer.execute {
            try {
                tmpFile.writeText(payload, Charsets.UTF_8)
                if (!tmpFile.renameTo(file)) tmpFile.delete()
            } catch (_: Exception) {
                tmpFile.delete()
            }
        }
    }
}
