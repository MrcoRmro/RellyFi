package com.sdm.music

import android.content.Context
import android.media.MediaMetadataRetriever
import java.io.File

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
