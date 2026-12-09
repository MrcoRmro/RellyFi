package com.sdm.music

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.palette.graphics.Palette
import java.io.File
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap

class VideoColorCurve(
    val timesMs: IntArray,
    val primaries: IntArray,
    val secondaries: IntArray
) {
    val isEmpty: Boolean get() = timesMs.isEmpty()

    /**
     * Devuelve (primary shl 32) or (secondary and 0xFFFFFFFFL) interpolado al milisegundo exacto,
     * sin reservar objetos por frame.
     */
    fun samplePackedAt(positionMs: Int): Long {
        val n = timesMs.size
        if (n == 0) return packColors(Color.parseColor("#D50000"), Color.parseColor("#880E4F"))
        if (n == 1 || positionMs <= timesMs[0]) return packColors(primaries[0], secondaries[0])
        if (positionMs >= timesMs[n - 1]) return packColors(primaries[n - 1], secondaries[n - 1])

        val rawIdx = Arrays.binarySearch(timesMs, positionMs)
        if (rawIdx >= 0) {
            return packColors(primaries[rawIdx], secondaries[rawIdx])
        }
        val right = (-rawIdx - 1).coerceIn(1, n - 1)
        val left = right - 1
        val t0 = timesMs[left]
        val t1 = timesMs[right]
        val span = (t1 - t0).coerceAtLeast(1)
        val f = ((positionMs - t0).toFloat() / span.toFloat()).coerceIn(0f, 1f)

        val p = lerpColor(primaries[left], primaries[right], f)
        val s = lerpColor(secondaries[left], secondaries[right], f)
        return packColors(p, s)
    }

    companion object {
        fun packColors(primary: Int, secondary: Int): Long =
            (primary.toLong() shl 32) or (secondary.toLong() and 0xFFFFFFFFL)

        fun unpackPrimary(packed: Long): Int = (packed ushr 32).toInt()

        fun unpackSecondary(packed: Long): Int = packed.toInt()

        fun lerpColor(c0: Int, c1: Int, f: Float): Int {
            val a0 = (c0 ushr 24) and 0xFF
            val r0 = (c0 ushr 16) and 0xFF
            val g0 = (c0 ushr 8) and 0xFF
            val b0 = c0 and 0xFF

            val a1 = (c1 ushr 24) and 0xFF
            val r1 = (c1 ushr 16) and 0xFF
            val g1 = (c1 ushr 8) and 0xFF
            val b1 = c1 and 0xFF

            val a = (a0 + ((a1 - a0) * f)).toInt() and 0xFF
            val r = (r0 + ((r1 - r0) * f)).toInt() and 0xFF
            val g = (g0 + ((g1 - g0) * f)).toInt() and 0xFF
            val b = (b0 + ((b1 - b0) * f)).toInt() and 0xFF
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}

object VideoColorExtractor {
    private const val HEADER = "VCOLORS_V1"
    private val activeExtractions = ConcurrentHashMap.newKeySet<String>()

    fun vcolorsFileForVideo(videoFile: File): File =
        File(videoFile.parentFile, "${videoFile.nameWithoutExtension}.vcolors")

    fun loadCurve(videoFile: File): VideoColorCurve? {
        val cfg = vcolorsFileForVideo(videoFile)
        if (!cfg.exists() || cfg.length() == 0L) return null
        return try {
            val lines = cfg.readLines(Charsets.UTF_8)
            if (lines.isEmpty() || lines[0].trim() != HEADER) return null
            val times = ArrayList<Int>(lines.size)
            val prims = ArrayList<Int>(lines.size)
            val secs = ArrayList<Int>(lines.size)
            for (i in 1 until lines.size) {
                val line = lines[i].trim()
                if (line.isEmpty()) continue
                val parts = line.split(",")
                if (parts.size < 3) continue
                val ms = parts[0].toIntOrNull() ?: continue
                val p = parts[1].toLongOrNull(16)?.toInt() ?: continue
                val s = parts[2].toLongOrNull(16)?.toInt() ?: continue
                times.add(ms)
                prims.add(p)
                secs.add(s)
            }
            if (times.isEmpty()) null
            else VideoColorCurve(times.toIntArray(), prims.toIntArray(), secs.toIntArray())
        } catch (_: Exception) {
            null
        }
    }

    fun extractAndSave(videoFile: File): VideoColorCurve? {
        if (!videoFile.exists() || videoFile.length() == 0L) return null
        val existing = loadCurve(videoFile)
        if (existing != null && !existing.isEmpty) return existing

        val key = videoFile.absolutePath
        if (!activeExtractions.add(key)) return null

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoFile.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(1000L) ?: 180_000L

            // ~350ms por keyframe (entre 250ms y 550ms según duración) para transición fluida en tiempo real
            val stepMs = (durationMs / 420L).coerceIn(250L, 550L)
            val estimatedCount = ((durationMs / stepMs) + 2L).toInt().coerceAtLeast(4)
            val times = ArrayList<Int>(estimatedCount)
            val prims = ArrayList<Int>(estimatedCount)
            val secs = ArrayList<Int>(estimatedCount)

            var lastPrimary = Color.parseColor("#D50000")
            var lastSecondary = Color.parseColor("#880E4F")

            var tMs = 0L
            while (tMs <= durationMs) {
                val timeUs = tMs * 1000L
                val rawFrame: Bitmap? = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            64,
                            64
                        )
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
                            val scaled = Bitmap.createScaledBitmap(full, 64, 64, false)
                            if (scaled !== full) full.recycle()
                            scaled
                        }
                    }
                } catch (_: Exception) {
                    null
                }

                if (rawFrame != null) {
                    try {
                        val palette = Palette.from(rawFrame)
                            .maximumColorCount(8)
                            .generate()
                        val p = palette.vibrantSwatch?.rgb
                            ?: palette.dominantSwatch?.rgb
                            ?: lastPrimary
                        val s = palette.darkVibrantSwatch?.rgb
                            ?: palette.mutedSwatch?.rgb
                            ?: palette.darkMutedSwatch?.rgb
                            ?: p
                        lastPrimary = p
                        lastSecondary = s
                        times.add(tMs.toInt())
                        prims.add(p)
                        secs.add(s)
                    } finally {
                        try { rawFrame.recycle() } catch (_: Exception) {}
                    }
                }
                tMs += stepMs
            }

            if (times.isEmpty()) return null

            val targetFile = vcolorsFileForVideo(videoFile)
            val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
            tmpFile.bufferedWriter(Charsets.UTF_8).use { out ->
                out.write(HEADER)
                out.newLine()
                for (i in times.indices) {
                    val pHex = "%08X".format(prims[i])
                    val sHex = "%08X".format(secs[i])
                    out.write("${times[i]},$pHex,$sHex")
                    out.newLine()
                }
            }
            if (targetFile.exists()) targetFile.delete()
            tmpFile.renameTo(targetFile)

            VideoColorCurve(times.toIntArray(), prims.toIntArray(), secs.toIntArray())
        } catch (_: Exception) {
            null
        } finally {
            activeExtractions.remove(key)
            try { retriever.release() } catch (_: Exception) {}
        }
    }
}
