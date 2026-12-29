package com.sdm.music

import android.content.Context
import android.media.MediaMetadataRetriever
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class MusicRepository(context: Context) {
    private val appContext = context.applicationContext

    // Android obliga a guardar los archivos en una carpeta asignada a la app para no requerir permisos invasivos
    val baseFolder = File(context.getExternalFilesDir(null), "Base-Musica").apply { mkdirs() }
    val favsFolder: File
        get() = getFavsFolder(createIfMissing = false)

    companion object {
        private const val PREFS_FAVORITES = "rellyfi_favorites"
        private const val KEY_DEFAULT_FAVORITES_PLAYLIST = "default_favorites_playlist"
        const val FALLBACK_FAVORITES_PLAYLIST = "Mi favs"
        const val RECENT_PLAYLIST_NAME = "Recien agregados"
        const val DOWNLOADED_IDS_FILE_NAME = ".downloaded_ids.json"

        private val VALID_AUDIO_EXTS = setOf("mp4", "m4a", "mp3", "webm", "opus", "ogg")
        private val FORMAT_TEMP_MP4_REGEX = Regex("""\.f\d+\.mp4$""", RegexOption.IGNORE_CASE)
        private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}]+""")
        private val indexLock = Any()
        private val folderIdIndexCache = ConcurrentHashMap<String, MutableMap<String, String>>()

        fun getBaseMusicFolder(context: Context): File {
            return File(context.getExternalFilesDir(null), "Base-Musica")
        }

        fun getRecentDownloadsFolder(context: Context, createIfMissing: Boolean = false): File {
            return File(getBaseMusicFolder(context), RECENT_PLAYLIST_NAME).also { dir ->
                if (createIfMissing && !dir.exists()) {
                    dir.mkdirs()
                }
            }
        }

        fun normalizeMatchKey(raw: String): String {
            return NON_ALNUM_REGEX.replace(raw.lowercase(Locale.ROOT), " ").trim()
        }

        fun isValidAudioDiskFile(file: File): Boolean {
            if (!file.isFile || file.length() <= 0L) return false
            val name = file.name
            if (name.contains(".temp.", true) ||
                name.endsWith(".part", true) ||
                name.endsWith(".ytdl", true) ||
                FORMAT_TEMP_MP4_REGEX.containsMatchIn(name)
            ) {
                return false
            }
            return file.extension.lowercase(Locale.ROOT) in VALID_AUDIO_EXTS
        }

        private fun getOrLoadFolderIdMapLocked(destFolder: File): MutableMap<String, String> {
            val key = destFolder.absolutePath
            folderIdIndexCache[key]?.let { return it }
            val map = HashMap<String, String>()
            val idxFile = File(destFolder, DOWNLOADED_IDS_FILE_NAME)
            if (idxFile.isFile) {
                try {
                    val json = JSONObject(idxFile.readText(Charsets.UTF_8))
                    val keys = json.keys()
                    while (keys.hasNext()) {
                        val vid = keys.next()
                        val fname = json.optString(vid, "")
                        if (vid.isNotBlank() && fname.isNotBlank()) {
                            map[vid] = fname
                        }
                    }
                } catch (_: Exception) {}
            }
            folderIdIndexCache[key] = map
            return map
        }

        fun recordDownloadedTrackId(destFolder: File, videoId: String, fileName: String) {
            val cleanId = videoId.trim()
            val cleanName = fileName.trim()
            if (cleanId.isBlank() || cleanName.isBlank()) return
            synchronized(indexLock) {
                val map = getOrLoadFolderIdMapLocked(destFolder)
                if (map[cleanId] == cleanName) return
                map[cleanId] = cleanName
                try {
                    if (!destFolder.exists()) destFolder.mkdirs()
                    val json = JSONObject()
                    map.forEach { (k, v) -> json.put(k, v) }
                    File(destFolder, DOWNLOADED_IDS_FILE_NAME).writeText(json.toString(), Charsets.UTF_8)
                } catch (_: Exception) {}
            }
        }

        fun findExistingAudioInFolder(destFolder: File, videoId: String, title: String? = null): File? {
            if (!destFolder.exists() || !destFolder.isDirectory) return null
            val cleanId = videoId.trim()
            if (cleanId.isNotBlank()) {
                val mappedName = synchronized(indexLock) {
                    getOrLoadFolderIdMapLocked(destFolder)[cleanId]
                }
                if (!mappedName.isNullOrBlank()) {
                    val candidate = File(destFolder, mappedName)
                    if (isValidAudioDiskFile(candidate)) return candidate
                }
            }

            val cleanTitle = title.orEmpty().trim()
            val safeHint = if (cleanTitle.isNotEmpty() || cleanId.isNotEmpty()) {
                FastAudioDownloadEngine.sanitizeTrackFilename(cleanTitle, cleanId)
            } else ""
            val normTitle = normalizeMatchKey(cleanTitle)
            val normSafeHint = normalizeMatchKey(safeHint)
            val idFileBase = if (cleanId.isNotEmpty()) "audio_$cleanId" else ""

            val files = destFolder.listFiles() ?: return null
            for (f in files) {
                if (!isValidAudioDiskFile(f)) continue
                val base = f.nameWithoutExtension
                if ((safeHint.isNotEmpty() && base.equals(safeHint, ignoreCase = true)) ||
                    (idFileBase.isNotEmpty() && base.equals(idFileBase, ignoreCase = true)) ||
                    (cleanId.length == 11 && base.contains(cleanId))
                ) {
                    return f
                }
                val normBase = normalizeMatchKey(base)
                if (normBase.length >= 3 && (normBase == normTitle || normBase == normSafeHint)) {
                    return f
                }
            }
            return null
        }

        /**
         * Comprueba si una pista remota ya existe descargada offline:
         * primero por `videoId` en `.downloaded_ids.json` de Recientes y de cualquier carpeta en Base-Musica,
         * y como respaldo por coincidencia de archivo de audio en disco.
         */
        fun isVideoDownloadedOffline(context: Context, videoId: String, title: String? = null): Boolean {
            val cleanId = videoId.trim()
            val cleanTitle = title.orEmpty().trim()
            if (cleanId.isBlank() && cleanTitle.isBlank()) return false

            val recentFolder = getRecentDownloadsFolder(context, createIfMissing = false)
            if (findExistingAudioInFolder(recentFolder, cleanId, cleanTitle) != null) {
                return true
            }

            val baseDir = getBaseMusicFolder(context)
            if (!baseDir.exists() || !baseDir.isDirectory) return false

            val recentPath = recentFolder.absolutePath
            val entries = baseDir.listFiles() ?: return false
            for (entry in entries) {
                if (entry.isDirectory) {
                    if (entry.name.startsWith(".") || entry.absolutePath == recentPath) continue
                    if (findExistingAudioInFolder(entry, cleanId, cleanTitle) != null) {
                        return true
                    }
                } else if (isValidAudioDiskFile(entry)) {
                    val base = entry.nameWithoutExtension
                    if ((cleanId.length == 11 && base.contains(cleanId)) ||
                        (cleanTitle.isNotEmpty() && normalizeMatchKey(base).let { it.length >= 3 && it == normalizeMatchKey(cleanTitle) })
                    ) {
                        return true
                    }
                }
            }
            return false
        }

        private fun prefs(context: Context) =
            context.applicationContext.getSharedPreferences(PREFS_FAVORITES, Context.MODE_PRIVATE)

        fun getConfiguredDefaultFavoritesPlaylist(context: Context): String? {
            return prefs(context)
                .getString(KEY_DEFAULT_FAVORITES_PLAYLIST, null)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }

        fun getActiveFavoritesPlaylistName(context: Context): String {
            return getConfiguredDefaultFavoritesPlaylist(context) ?: FALLBACK_FAVORITES_PLAYLIST
        }

        fun setDefaultFavoritesPlaylist(context: Context, playlistName: String) {
            val clean = playlistName.trim()
            if (clean.isEmpty()) return
            prefs(context).edit().putString(KEY_DEFAULT_FAVORITES_PLAYLIST, clean).apply()
        }

        fun clearDefaultFavoritesPlaylist(context: Context) {
            prefs(context).edit().remove(KEY_DEFAULT_FAVORITES_PLAYLIST).apply()
        }

        fun isDefaultFavoritesPlaylist(context: Context, playlistName: String): Boolean {
            return playlistName.equals(getActiveFavoritesPlaylistName(context), ignoreCase = true)
        }

        fun handlePlaylistRenamed(context: Context, oldName: String, newName: String) {
            val saved = getConfiguredDefaultFavoritesPlaylist(context) ?: return
            if (saved.equals(oldName, ignoreCase = true)) {
                setDefaultFavoritesPlaylist(context, newName)
            }
        }

        fun handlePlaylistDeleted(context: Context, deletedName: String) {
            val saved = getConfiguredDefaultFavoritesPlaylist(context) ?: return
            if (saved.equals(deletedName, ignoreCase = true)) {
                clearDefaultFavoritesPlaylist(context)
            }
        }
    }

    fun getFavsFolder(createIfMissing: Boolean = false): File {
        val targetName = getActiveFavoritesPlaylistName(appContext)
        return File(baseFolder, targetName).also { dir ->
            if (createIfMissing && !dir.exists()) {
                dir.mkdirs()
            }
        }
    }

    fun isSongLiked(path: String): Boolean {
        val targetFavFolder = getFavsFolder(createIfMissing = false)
        if (!targetFavFolder.exists() || !targetFavFolder.isDirectory) return false
        val file = File(path)
        if (file.name.isBlank()) return false
        return File(targetFavFolder, file.name).exists()
    }

    fun getPlaylists(): Map<String, List<String>> {
        val map = mutableMapOf<String, List<String>>()
        baseFolder.listFiles()?.forEach { folder ->
            if (folder.isDirectory) {
                val songs = folder.listFiles { file ->
                    file.isFile &&
                        !file.name.contains(".temp.", true) &&
                        !Regex("""\.f\d+\.mp4$""", RegexOption.IGNORE_CASE).containsMatchIn(file.name) && (
                        file.name.endsWith(".mp4", true) ||
                        file.name.endsWith(".mp3", true) ||
                        file.name.endsWith(".m4a", true) ||
                        file.name.endsWith(".webm", true)
                    )
                }?.map { it.absolutePath }
                map[folder.name] = songs ?: emptyList() // Mostrar la carpeta aunque tenga 0 canciones
            }
        }
        val rootSongs = baseFolder.listFiles { file ->
            file.isFile &&
                !file.name.contains(".temp.", true) &&
                !Regex("""\.f\d+\.mp4$""", RegexOption.IGNORE_CASE).containsMatchIn(file.name) && (
                file.name.endsWith(".mp4", true) ||
                file.name.endsWith(".mp3", true) ||
                file.name.endsWith(".m4a", true) ||
                file.name.endsWith(".webm", true)
            )
        }?.map { it.absolutePath }
        if (!rootSongs.isNullOrEmpty()) {
            map["General"] = rootSongs
        }
        return map
    }

    fun getSongMetadata(path: String): Map<String, String> {
        val meta = mutableMapOf<String, String>()
        try {
            val mmr = MediaMetadataRetriever()
            mmr.setDataSource(path)
            meta["artist"] = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "Unknown"
            meta["genre"] = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE) ?: "Unknown"
            mmr.release()
        } catch (_: Exception) {}
        return meta
    }

    fun toggleLike(path: String): Boolean {
        val targetFavFolder = getFavsFolder(createIfMissing = false)
        val file = File(path)
        val dest = File(targetFavFolder, file.name)

        if (dest.exists()) {
            dest.delete()
            deleteAssociatedSidecars(dest)
            return false
        }

        // Busca el archivo original o una copia válida con el mismo nombre en cualquier carpeta de Base-Musica
        val existingSource = when {
            file.exists() -> file
            else -> findMatchingAudioInBase(file)
        }

        if (existingSource == null || !existingSource.exists()) {
            return false
        }

        if (!targetFavFolder.exists()) targetFavFolder.mkdirs()

        return try {
            if (existingSource.canonicalPath != dest.canonicalPath) {
                existingSource.copyTo(dest, overwrite = true)
            }
            CoverArtManager.copySidecarCover(existingSource, dest)
            LrcManager.copySidecarLrc(existingSource, dest)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun deleteAssociatedSidecars(audioFile: File) {
        val parent = audioFile.parentFile
        val baseName = audioFile.nameWithoutExtension
        if (parent != null && parent.exists() && baseName.isNotBlank()) {
            CoverArtManager.findSidecarCover(audioFile)?.delete()
            parent.listFiles()?.forEach { candidate ->
                if (candidate.isFile &&
                    candidate.nameWithoutExtension.equals(baseName, ignoreCase = true) &&
                    candidate.extension.lowercase() in CoverArtManager.SIDECAR_EXTENSIONS
                ) {
                    candidate.delete()
                }
            }
        }
        LrcManager.deleteSidecarLrc(audioFile)
    }

    private fun findMatchingAudioInBase(target: File): File? {
        val targetName = target.name
        val targetBase = target.nameWithoutExtension
        val audioExts = setOf("mp3", "m4a", "webm")

        baseFolder.listFiles()?.forEach { entry ->
            if (entry.isDirectory) {
                entry.listFiles()?.firstOrNull { candidate ->
                    candidate.isFile && (
                        candidate.name.equals(targetName, ignoreCase = true) ||
                        (candidate.nameWithoutExtension.equals(targetBase, ignoreCase = true) &&
                            candidate.extension.lowercase() in audioExts)
                    )
                }?.let { return it }
            } else if (entry.isFile) {
                if (entry.name.equals(targetName, ignoreCase = true) ||
                    (entry.nameWithoutExtension.equals(targetBase, ignoreCase = true) &&
                        entry.extension.lowercase() in audioExts)
                ) {
                    return entry
                }
            }
        }
        return null
    }
}
