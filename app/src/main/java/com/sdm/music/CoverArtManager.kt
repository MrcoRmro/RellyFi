package com.sdm.music

import android.content.Context
import android.graphics.*
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.widget.ImageView
import kotlinx.coroutines.*
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

class CoverArtManager(
    private val context: Context,
    private val baseMusicDir: File
) {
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
            resolvePlaylistBitmap(folder, sizePx)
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
            resolveTrackBitmap(trackFile, sizePx)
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
                artistFile.exists() -> decodeSampledExifBitmap(artistFile, sizePx, sizePx)
                    ?: if (fallbackTrack != null && fallbackTrack.exists()) resolveTrackBitmap(fallbackTrack, sizePx)
                    else generateMonogramBitmap(artistName, sizePx)
                fallbackTrack != null && fallbackTrack.exists() -> resolveTrackBitmap(fallbackTrack, sizePx)
                else -> generateMonogramBitmap(artistName, sizePx)
            }
        }
    }

    private fun loadAsync(
        cacheKey: String,
        imageView: ImageView,
        onLoaded: ((Bitmap) -> Unit)? = null,
        loader: () -> Bitmap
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
            val bmp = withContext(Dispatchers.IO) {
                try {
                    loader().also { memoryCache.put(cacheKey, it) }
                } catch (_: Exception) {
                    generateMonogramBitmap("♪", 256)
                }
            }
            if (isActive) {
                imageView.setImageBitmap(bmp)
                onLoaded?.invoke(bmp)
            }
        }
        imageView.tag = job
    }

    fun resolvePlaylistBitmap(folder: File, sizePx: Int): Bitmap {
        val customCover = File(folder, ".playlist_cover.jpg")
        if (customCover.exists()) {
            decodeSampledExifBitmap(customCover, sizePx, sizePx)?.let { return it }
        }

        val audioFiles = folder.listFiles { f ->
            f.isFile && f.extension.lowercase() in setOf("mp4", "mp3", "m4a", "opus", "ogg", "flac", "wav")
        }?.sortedBy { it.name } ?: emptyList()

        for (file in audioFiles.take(4)) {
            extractEmbeddedArt(file, sizePx)?.let { return it }
        }
        return generateMonogramBitmap(folder.name, sizePx)
    }

    fun resolveTrackBitmap(trackFile: File, sizePx: Int): Bitmap {
        val customCover = getTrackCoverFile(trackFile.absolutePath)
        if (customCover.exists()) {
            decodeSampledExifBitmap(customCover, sizePx, sizePx)?.let { return it }
        }
        extractEmbeddedArt(trackFile, sizePx)?.let { return it }

        trackFile.parentFile?.let { parent ->
            val folderCover = File(parent, ".playlist_cover.jpg")
            if (folderCover.exists()) {
                decodeSampledExifBitmap(folderCover, sizePx, sizePx)?.let { return it }
            }
        }
        return generateMonogramBitmap(trackFile.nameWithoutExtension, sizePx)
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
