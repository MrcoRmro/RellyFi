package com.sdm.music

import android.content.Context
import android.graphics.*
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.widget.ImageView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class CoverSavedEvent(
    val audioPath: String,
    val coverPath: String,
    val timestampMs: Long = System.currentTimeMillis()
)

object CoverArtUpdateBus {
    private val _events = MutableSharedFlow<CoverSavedEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<CoverSavedEvent> = _events

    fun notifyCoverSaved(audioPath: String, coverPath: String) {
        _events.tryEmit(CoverSavedEvent(audioPath, coverPath))
    }
}

class CoverArtManager(
    private val context: Context,
    private val baseMusicDir: File
) {
    companion object {
        val SIDECAR_EXTENSIONS = listOf("jpg", "jpeg", "png", "webp")
        private val YT_ID_REGEX = Regex("""(?:v=|youtu\.be/|shorts/|embed/)([a-zA-Z0-9_-]{11})""")

        fun findSidecarCover(audioFile: File): File? {
            val parent = audioFile.parentFile ?: return null
            if (!parent.exists()) return null
            val baseName = audioFile.nameWithoutExtension
            if (baseName.isBlank()) return null

            // Fast path exact extension match (respects priority order)
            for (ext in SIDECAR_EXTENSIONS) {
                val direct = File(parent, "$baseName.$ext")
                if (direct.isFile && direct.length() > 0L) return direct
            }

            // Fallback case-insensitive match on same base name (e.g. .JPG / .WEBP)
            return parent.listFiles()?.firstOrNull { candidate ->
                candidate.isFile &&
                    candidate.length() > 0L &&
                    candidate.extension.lowercase() in SIDECAR_EXTENSIONS &&
                    candidate.nameWithoutExtension.equals(baseName, ignoreCase = true)
            }
        }

        fun copySidecarCover(sourceAudio: File, destAudio: File) {
            try {
                val sidecar = findSidecarCover(sourceAudio) ?: return
                val destCover = File(destAudio.parentFile ?: return, "${destAudio.nameWithoutExtension}.${sidecar.extension.lowercase()}")
                if (sourceAudio.canonicalPath == destAudio.canonicalPath) return
                if (!destCover.exists() || destCover.length() == 0L) {
                    sidecar.copyTo(destCover, overwrite = true)
                }
            } catch (_: Exception) {}
        }

        fun extractYoutubeVideoId(rawUrl: String?): String {
            val url = rawUrl?.trim().orEmpty()
            if (url.isEmpty()) return ""
            return YT_ID_REGEX.find(url)?.groupValues?.getOrNull(1).orEmpty()
        }

        fun buildThumbnailCandidates(videoUrl: String?, explicitThumbnailUrl: String? = null): List<String> {
            val out = LinkedHashSet<String>()
            val hint = explicitThumbnailUrl?.trim().orEmpty()
            if (hint.startsWith("http://") || hint.startsWith("https://")) {
                out.add(hint)
            }
            val vid = extractYoutubeVideoId(videoUrl)
            if (vid.isNotEmpty()) {
                out.add("https://i.ytimg.com/vi/$vid/hqdefault.jpg")
                out.add("https://i.ytimg.com/vi/$vid/mqdefault.jpg")
            }
            return out.toList()
        }

        fun fetchThumbnailBytes(videoUrl: String?, explicitThumbnailUrl: String? = null): ByteArray? {
            val candidates = buildThumbnailCandidates(videoUrl, explicitThumbnailUrl)
            for (candidateUrl in candidates) {
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(candidateUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5_000
                        readTimeout = 7_000
                        instanceFollowRedirects = true
                        doInput = true
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                    }
                    if (conn.responseCode in 200..299) {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        if (bytes.size > 512) {
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                            if (opts.outWidth > 0 && opts.outHeight > 0) {
                                return bytes
                            }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    conn?.disconnect()
                }
            }
            return null
        }

        fun saveSidecarCoverBytes(audioFile: File, bytes: ByteArray): File? {
            if (bytes.isEmpty()) return null
            val parent = audioFile.parentFile ?: return null
            if (!parent.exists()) parent.mkdirs()
            val target = File(parent, "${audioFile.nameWithoutExtension}.jpg")
            val tmp = File(parent, "${audioFile.nameWithoutExtension}.jpg.tmp")
            return try {
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                FileOutputStream(tmp).use { out ->
                    if (bmp != null) {
                        // Normaliza cualquier webp/png/jpg descargado a un .jpg liviano y compatible
                        bmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
                        bmp.recycle()
                    } else {
                        out.write(bytes)
                    }
                    out.flush()
                }
                if (tmp.length() <= 0L) {
                    tmp.delete()
                    return null
                }
                if (target.exists()) target.delete()
                val finalFile = if (tmp.renameTo(target)) target else {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                    target
                }
                CoverArtUpdateBus.notifyCoverSaved(audioFile.absolutePath, finalFile.absolutePath)
                logRellyDl("COVER_SAVED file=${finalFile.name} bytes=${finalFile.length()} for=${audioFile.name}")
                finalFile
            } catch (e: Exception) {
                try { tmp.delete() } catch (_: Exception) {}
                logRellyDl("COVER_SAVE_ERROR for=${audioFile.name} error=${e.message}")
                null
            }
        }
    }

    enum class TargetType { PLAYLIST, TRACK, ARTIST }

    data class EditRequest(
        val type: TargetType,
        val key: String, // Ruta de carpeta, ruta de pista o nombre de artista
        val onComplete: (Bitmap?) -> Unit
    )

    private val customTrackCoversDir = File(baseMusicDir, ".custom_covers").apply { mkdirs() }
    private val customArtistCoversDir = File(baseMusicDir, ".artist_covers").apply { mkdirs() }

    // Caché LRU usando 1/8 de la memoria disponible de la VM
    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val memoryCache = object : LruCache<String, Bitmap>(maxMemoryKb / 8) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int = bitmap.byteCount / 1024
    }

    var pendingEditRequest: EditRequest? = null

    fun bindPlaylistCover(folder: File, imageView: ImageView, sizePx: Int = 300) {
        val cacheKey = "pl_${folder.absolutePath}_$sizePx"
        loadAsync(cacheKey, imageView) {
            resolvePlaylistBitmapWithRealFlag(folder, sizePx)
        }
    }

    fun bindTrackCover(
        trackFile: File,
        imageView: ImageView,
        sizePx: Int = 300,
        onLoaded: ((Bitmap) -> Unit)? = null
    ) {
        val cacheKey = "tr_${trackFile.absolutePath}_$sizePx"
        loadAsync(cacheKey, imageView, onLoaded) {
            resolveTrackBitmapWithRealFlag(trackFile, sizePx)
        }
    }

    fun bindArtistCover(
        artistName: String,
        fallbackTrack: File?,
        imageView: ImageView,
        sizePx: Int = 260
    ) {
        val cacheKey = "ar_${artistName.lowercase().trim()}_$sizePx"
        loadAsync(cacheKey, imageView) {
            val artistFile = getArtistCoverFile(artistName)
            when {
                artistFile.exists() -> {
                    val decoded = decodeSampledExifBitmap(artistFile, sizePx, sizePx)
                    when {
                        decoded != null -> decoded to true
                        fallbackTrack != null && fallbackTrack.exists() -> resolveTrackBitmapWithRealFlag(fallbackTrack, sizePx)
                        else -> generateMonogramBitmap(artistName, sizePx) to false
                    }
                }
                fallbackTrack != null && fallbackTrack.exists() -> resolveTrackBitmapWithRealFlag(fallbackTrack, sizePx)
                else -> generateMonogramBitmap(artistName, sizePx) to false
            }
        }
    }

    private fun loadAsync(
        cacheKey: String,
        imageView: ImageView,
        onLoaded: ((Bitmap) -> Unit)? = null,
        loader: () -> Pair<Bitmap, Boolean>
    ) {
        (imageView.tag as? Job)?.cancel()

        memoryCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) {
                imageView.setImageBitmap(cached)
                onLoaded?.invoke(cached)
                return
            }
        }

        val job = CoroutineScope(Dispatchers.Main + SupervisorJob()).launch {
            val (bmp, isRealArt) = withContext(Dispatchers.IO) {
                try {
                    loader().also { (loadedBmp, real) ->
                        // No cachear monogramas placeholder para que la portada real aparezca apenas se guarde.
                        if (real) memoryCache.put(cacheKey, loadedBmp)
                    }
                } catch (_: Exception) {
                    generateMonogramBitmap("♪", 256) to false
                }
            }
            if (isActive) {
                imageView.setImageBitmap(bmp)
                onLoaded?.invoke(bmp)
            }
        }
        imageView.tag = job
    }

    private fun resolvePlaylistBitmapWithRealFlag(folder: File, sizePx: Int): Pair<Bitmap, Boolean> {
        val customCover = File(folder, ".playlist_cover.jpg")
        if (customCover.exists()) {
            decodeSampledExifBitmap(customCover, sizePx, sizePx)?.let { return it to true }
        }

        val audioFiles = folder.listFiles { f ->
            f.isFile && f.extension.lowercase() in setOf("mp4", "mp3", "m4a", "opus", "ogg", "flac", "wav")
        }?.sortedBy { it.name } ?: emptyList()

        for (file in audioFiles.take(4)) {
            findSidecarCover(file)?.let { sidecar ->
                decodeSampledExifBitmap(sidecar, sizePx, sizePx)?.let { return it to true }
            }
            extractEmbeddedArt(file, sizePx)?.let { return it to true }
        }
        return generateMonogramBitmap(folder.name, sizePx) to false
    }

    fun resolvePlaylistBitmap(folder: File, sizePx: Int): Bitmap =
        resolvePlaylistBitmapWithRealFlag(folder, sizePx).first

    fun loadRealTrackBitmap(trackFile: File, sizePx: Int): Bitmap? {
        val customCover = getTrackCoverFile(trackFile.absolutePath)
        if (customCover.exists()) {
            decodeSampledExifBitmap(customCover, sizePx, sizePx)?.let { return it }
        }
        // 1. Priorizar portada sidecar (.jpg/.jpeg/.png/.webp) junto al archivo de audio.
        findSidecarCover(trackFile)?.let { sidecar ->
            decodeSampledExifBitmap(sidecar, sizePx, sizePx)?.let { return it }
        }
        // 2. Fallback: carátula incrustada o getFrameAtTime para .mp4 viejos.
        extractEmbeddedArt(trackFile, sizePx)?.let { return it }

        // 3. Fallback: portada personalizada de la carpeta.
        trackFile.parentFile?.let { parent ->
            val folderCover = File(parent, ".playlist_cover.jpg")
            if (folderCover.exists()) {
                decodeSampledExifBitmap(folderCover, sizePx, sizePx)?.let { return it }
            }
        }
        return null
    }

    private fun resolveTrackBitmapWithRealFlag(trackFile: File, sizePx: Int): Pair<Bitmap, Boolean> {
        loadRealTrackBitmap(trackFile, sizePx)?.let { return it to true }
        return generateMonogramBitmap(trackFile.nameWithoutExtension, sizePx) to false
    }

    fun resolveTrackBitmap(trackFile: File, sizePx: Int): Bitmap =
        resolveTrackBitmapWithRealFlag(trackFile, sizePx).first

    fun invalidateTrackAndPlaylist(trackFile: File) {
        invalidatePrefix("tr_${trackFile.absolutePath}")
        trackFile.parentFile?.let { parent ->
            invalidatePrefix("pl_${parent.absolutePath}")
        }
    }

    /**
     * Guarda una imagen elegida desde el selector del sistema, la recorta en cuadrado (600x600)
     * e invalida la caché para refrescar inmediatamente la interfaz.
     */
    fun applyPickedImage(uri: Uri): Boolean {
        val req = pendingEditRequest ?: return false
        pendingEditRequest = null

        val targetFile = when (req.type) {
            TargetType.PLAYLIST -> File(File(req.key), ".playlist_cover.jpg")
            TargetType.TRACK -> getTrackCoverFile(req.key)
            TargetType.ARTIST -> getArtistCoverFile(req.key)
        }

        return try {
            val tempFile = File(context.cacheDir, "tmp_cover_${System.currentTimeMillis()}.jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output) }
            } ?: return false

            val raw = decodeSampledExifBitmap(tempFile, 720, 720) ?: return false
            val cropped = centerCropSquare(raw, 600)

            targetFile.parentFile?.mkdirs()
            FileOutputStream(targetFile).use { out ->
                cropped.compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
            tempFile.delete()

            invalidatePrefix(
                when (req.type) {
                    TargetType.PLAYLIST -> "pl_${req.key}"
                    TargetType.TRACK -> "tr_${req.key}"
                    TargetType.ARTIST -> "ar_${req.key.lowercase().trim()}"
                }
            )
            req.onComplete(cropped)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun resetCustomCover(type: TargetType, key: String) {
        val file = when (type) {
            TargetType.PLAYLIST -> File(File(key), ".playlist_cover.jpg")
            TargetType.TRACK -> getTrackCoverFile(key)
            TargetType.ARTIST -> getArtistCoverFile(key)
        }
        if (file.exists()) file.delete()
        invalidatePrefix(
            when (type) {
                TargetType.PLAYLIST -> "pl_$key"
                TargetType.TRACK -> "tr_$key"
                TargetType.ARTIST -> "ar_${key.lowercase().trim()}"
            }
        )
    }

    private fun invalidatePrefix(prefix: String) {
        val snapshot = memoryCache.snapshot()
        for (k in snapshot.keys) {
            if (k.startsWith(prefix)) memoryCache.remove(k)
        }
    }

    private fun getTrackCoverFile(trackPath: String): File {
        val hash = MessageDigest.getInstance("MD5")
            .digest(trackPath.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(customTrackCoversDir, "$hash.jpg")
    }

    private fun getArtistCoverFile(artistName: String): File {
        val safe = artistName.lowercase().trim().replace(Regex("[^a-z0-9áéíóúñ_-]"), "_")
        return File(customArtistCoversDir, "$safe.jpg")
    }

    private fun extractEmbeddedArt(file: File, sizePx: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val bytes = retriever.embeddedPicture
            if (bytes == null) {
                return if (file.extension.equals("mp4", ignoreCase = true)) {
                    retriever.getFrameAtTime(2_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } else null
            }
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            opts.inSampleSize = calculateInSampleSize(opts, sizePx, sizePx)
            opts.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private fun decodeSampledExifBitmap(file: File, reqW: Int, reqH: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        opts.inSampleSize = calculateInSampleSize(opts, reqW, reqH)
        opts.inJustDecodeBounds = false
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null

        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
    }

    private fun centerCropSquare(src: Bitmap, targetSize: Int): Bitmap {
        val dim = minOf(src.width, src.height)
        val x = (src.width - dim) / 2
        val y = (src.height - dim) / 2
        val square = Bitmap.createBitmap(src, x, y, dim, dim)
        return Bitmap.createScaledBitmap(square, targetSize, targetSize, true)
    }

    private fun calculateInSampleSize(opts: BitmapFactory.Options, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        if (opts.outHeight > reqH || opts.outWidth > reqW) {
            val halfH = opts.outHeight / 2
            val halfW = opts.outWidth / 2
            while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun generateMonogramBitmap(label: String, sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val hue = (label.hashCode() and 0x7FFFFFFF) % 360
        val c1 = Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.55f, 0.28f))
        val c2 = Color.HSVToColor(floatArrayOf(((hue + 45) % 360).toFloat(), 0.65f, 0.14f))

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), c1, c2, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), paint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, 255, 255, 255)
            textSize = sizePx * 0.36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val initial = label.trim().firstOrNull()?.uppercase() ?: "♪"
        val yPos = (sizePx / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(initial, sizePx / 2f, yPos, textPaint)
        return bmp
    }
}
