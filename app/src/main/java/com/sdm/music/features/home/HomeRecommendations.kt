package com.sdm.music

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/** Una tarjeta de "Recomendado para vos". localFile != null -> pista local; si no, recomendación remota. */
data class RecItem(
    val localFile: File?,
    val videoId: String?,
    val title: String,
    val artist: String,
    val thumbnailUrl: String,
    val badge: String,
    val rawTitle: String = title
)

/** row2 == null -> cargando (placeholders); row2 vacía -> no hay Fila 2. */
class RecommendationsPlan(val row1: List<RecItem>, val row2: List<RecItem>?)

class HomeRecommendationsManager(
    private val scope: CoroutineScope,
    private val statsManager: UsageStatsManager,
    private val volatileCache: VolatileRecommendationCache,
    private val fetchRecommendations: suspend (query: String, limit: Int) -> List<Map<String, String>>
) {
    companion object {
        const val TTL_MS = 20L * 60L * 1000L
        const val RETRY_MS = 2L * 60L * 1000L
        private val AUDIO_EXTS = setOf("mp3", "m4a", "opus", "ogg", "flac", "wav")
        private val NOISE = Regex(
            """\b(live|en vivo|remix|cover|karaoke|instrumental|reaction|slowed|sped up|nightcore|compilation|full album|playlist|1 hour|tutorial|lesson)\b""",
            RegexOption.IGNORE_CASE
        )
    }

    // Columna 4 de la Fila 1 (nunca escuchada) con TTL
    private var neverPlayedPath: String? = null
    private var neverPlayedAt = 0L

    // Fila 2 en memoria con TTL
    private var row2: List<RecItem>? = null
    private var row2At = 0L
    private var row2Job: Job? = null
    private val fetchGate = Semaphore(2)

    /** Fuerza recalcular Fila 2 y la pista "nunca escuchada" en el próximo dibujado. */
    fun invalidate() {
        row2Job?.cancel()
        row2Job = null
        row2 = null
        row2At = 0L
        neverPlayedPath = null
        neverPlayedAt = 0L
    }

    /** Llamar desde el hilo principal. [onRow2Ready] se invoca (en Main) cuando termina la carga de la Fila 2. */
    fun buildPlan(allTracks: List<File>, folders: List<File>, onRow2Ready: () -> Unit): RecommendationsPlan {
        val row1 = buildRow1(allTracks)
        val now = System.currentTimeMillis()
        val cached = row2

        if (cached != null && now - row2At < TTL_MS) return RecommendationsPlan(row1, cached)
        if (row2Job?.isActive == true) return RecommendationsPlan(row1, cached)

        if (folders.none { hasSongs(it) }) {
            row2 = emptyList()
            row2At = now
            return RecommendationsPlan(row1, emptyList())
        }

        row2Job = scope.launch(Dispatchers.Default) {
            val items = try {
                YtDlpConcurrencyGuard.awaitBackgroundReady()
                loadRow2(folders, row1)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            withContext(Dispatchers.Main) {
                row2 = items
                row2At = if (items.isEmpty()) System.currentTimeMillis() - TTL_MS + RETRY_MS else System.currentTimeMillis()
                volatileCache.prefetch(items.mapNotNull { it.videoId })
                onRow2Ready()
            }
        }
        return RecommendationsPlan(row1, cached)
    }

    // ---------------- Fila 1 ----------------

    private fun buildRow1(allTracks: List<File>): List<RecItem> {
        val stats = statsManager.getAllTrackStats()
        val byPath = stats.associateBy { it.path }
        val picked = LinkedHashMap<String, RecItem>()

        // Columnas 1-3: las más reproducidas (validando que el archivo exista)
        for (st in stats) {
            if (picked.size >= 3) break
            if (st.playCount <= 0 && st.listenMs <= 0L) continue
            val f = File(st.path)
            if (f.exists()) picked[f.absolutePath] = localItem(f, "En rotación")
        }
        if (picked.size < 3) {
            for (f in allTracks.shuffled()) {
                if (picked.size >= 3) break
                picked.putIfAbsent(f.absolutePath, localItem(f, "Para vos"))
            }
        }

        // Columna 4: una nunca escuchada (playCount == 0 && listenMs == 0), cacheada 20 min
        val now = System.currentTimeMillis()
        val neverPlayed = allTracks.filter { f ->
            f.absolutePath !in picked && byPath[f.absolutePath].let { it == null || (it.playCount == 0 && it.listenMs == 0L) }
        }
        val keep = neverPlayedPath?.let { p ->
            val f = File(p)
            val stillValid = now - neverPlayedAt < TTL_MS && f.exists() && p !in picked &&
                (neverPlayed.isEmpty() || neverPlayed.any { it.absolutePath == p })
            if (stillValid) f else null
        }
        val chosen = keep
            ?: (neverPlayed.randomOrNull() ?: allTracks.filter { it.absolutePath !in picked }.randomOrNull())
                ?.also { neverPlayedPath = it.absolutePath; neverPlayedAt = now }
        if (chosen != null) picked.putIfAbsent(chosen.absolutePath, localItem(chosen, "Sin escuchar"))

        return picked.values.take(4)
    }

    private fun localItem(f: File, badge: String): RecItem {
        val (artist, title) = statsManager.resolveArtistAndTitle(f.nameWithoutExtension, null)
        return RecItem(f, null, title, artist, "", badge)
    }

    // ---------------- Fila 2 ----------------

    private fun hasSongs(dir: File): Boolean =
        dir.listFiles { f -> f.isFile && f.extension.lowercase() in AUDIO_EXTS }?.isNotEmpty() == true

    private fun pickSeeds(folders: List<File>): List<File> {
        val byFolder = folders
            .map { dir -> dir to dir.listFiles { f -> f.isFile && f.extension.lowercase() in AUDIO_EXTS }?.toList().orEmpty() }
            .filter { it.second.isNotEmpty() }
        if (byFolder.isEmpty()) return emptyList()

        val used = HashSet<String>()
        val result = mutableListOf<File>()
        fun addFrom(list: List<File>) {
            val c = list.filter { it.absolutePath !in used }.randomOrNull() ?: return
            used.add(c.absolutePath)
            result.add(c)
        }

        when {
            byFolder.size >= 4 -> byFolder.shuffled().take(4).forEach { addFrom(it.second) }
            byFolder.size == 3 -> {
                byFolder.forEach { addFrom(it.second) }
                addFrom(byFolder.flatMap { it.second })
            }
            byFolder.size == 2 -> byFolder.forEach { (_, files) -> repeat(2) { addFrom(files) } }
            else -> repeat(4) { addFrom(byFolder[0].second) }
        }
        return result
    }

    private suspend fun loadRow2(folders: List<File>, row1: List<RecItem>): List<RecItem> {
        val seeds = pickSeeds(folders)
        if (seeds.isEmpty()) return emptyList()
        val seedInfo = seeds.map { statsManager.resolveArtistAndTitle(it.nameWithoutExtension, null) }
        val excluded = (row1.map { it.title } + seedInfo.map { it.second })
            .map { norm(it) }
            .filter { it.isNotBlank() }

        // Máx. 2 búsquedas yt-dlp en paralelo (importante en equipos modestos)
        val lists = coroutineScope {
            seedInfo.map { (artist, title) -> async { YtDlpConcurrencyGuard.background { fetchForSeed(artist, title) } } }.awaitAll()
        }

        val filtered = lists.map { list ->
            list.filter { m ->
                val id = m["id"].orEmpty()
                val t = m["title"].orEmpty()
                id.length >= 6 && t.isNotBlank() && !NOISE.containsMatchIn(t) && !isExcluded(t, excluded)
            }
        }

        // 1 recomendación distinta por semilla; si faltan, siguientes sin repetir videoId ni título
        val out = mutableListOf<Map<String, String>>()
        val usedIds = HashSet<String>()
        val usedTitles = HashSet<String>()
        while (out.size < 4) {
            var progressed = false
            for (list in filtered) {
                if (out.size >= 4) break
                val item = list.firstOrNull { m ->
                    m["id"].orEmpty() !in usedIds && norm(m["title"].orEmpty()) !in usedTitles
                } ?: continue
                usedIds.add(item["id"].orEmpty())
                usedTitles.add(norm(item["title"].orEmpty()))
                out.add(item)
                progressed = true
            }
            if (!progressed) break
        }

        return out.map { m ->
            val id = m["id"].orEmpty()
            val rawTitle = m["title"].orEmpty()
            val (artist, title) = statsManager.resolveArtistAndTitle(rawTitle, null)
            RecItem(
                localFile = null,
                videoId = id,
                title = title.ifBlank { rawTitle },
                artist = artist,
                thumbnailUrl = m["thumbnail"].orEmpty().ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" },
                badge = "Descubrir",
                rawTitle = rawTitle
            )
        }
    }

    private suspend fun fetchForSeed(artist: String, title: String): List<Map<String, String>> {
        val artistOk = artist.length >= 2 && !artist.equals("Artista local", ignoreCase = true)
        val query = if (artistOk) "$artist official audio" else "$title official audio"
        return try {
            fetchRecommendations(query, 12)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun norm(s: String): String = s.lowercase()
        .replace(Regex("""\(.*?\)|\[.*?\]"""), " ")
        .replace(Regex("""[^a-z0-9áéíóúñ ]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private fun isExcluded(title: String, excluded: List<String>): Boolean {
        val n = norm(title)
        return excluded.any { it == n || (it.length >= 6 && n.contains(it)) }
    }
}
