package com.sdm.music

import android.content.SharedPreferences
import android.media.audiofx.Equalizer
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Bus de espectro en tiempo real (24 bandas logarítmicas + energía graves/medios)
 * sin asignaciones de memoria por frame para alimentar `AudioCavaBackgroundView` y el vinilo.
 */
object AudioSpectrumBus {
    const val BAND_COUNT = 24

    interface StateListener {
        fun onSpectrumPlaybackStateChanged(isPlaying: Boolean)
        fun onEnergyUpdate(bassNorm: Float, midNorm: Float) {}
    }

    private val lock = Any()
    private val latestBands = FloatArray(BAND_COUNT)
    private val listeners = CopyOnWriteArraySet<StateListener>()

    private var cachedFftSize = -1
    private val binStarts = IntArray(BAND_COUNT)
    private val binEnds = IntArray(BAND_COUNT)

    @Volatile var isPlaybackActive: Boolean = false
        private set
    @Volatile var latestBassEnergy: Float = 0f
        private set
    @Volatile var latestMidEnergy: Float = 0f
        private set

    fun addListener(listener: StateListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: StateListener) {
        listeners.remove(listener)
    }

    fun setPlaybackActive(active: Boolean) {
        val changed = isPlaybackActive != active
        isPlaybackActive = active
        if (!active) {
            synchronized(lock) {
                latestBands.fill(0f)
            }
            latestBassEnergy = 0f
            latestMidEnergy = 0f
        }
        if (changed) {
            listeners.forEach { it.onSpectrumPlaybackStateChanged(active) }
        }
    }

    fun publishFft(fft: ByteArray) {
        val n = fft.size
        if (n < 32) return
        val halfN = n / 2

        synchronized(lock) {
            if (cachedFftSize != n) {
                cachedFftSize = n
                val maxBin = ((halfN * 0.72f).toInt()).coerceIn(BAND_COUNT + 2, halfN - 1)
                val logMin = ln(1.0)
                val logMax = ln(maxBin.toDouble())
                var prevEnd = 1
                for (b in 0 until BAND_COUNT) {
                    val t0 = b.toDouble() / BAND_COUNT.toDouble()
                    val t1 = (b + 1).toDouble() / BAND_COUNT.toDouble()
                    var s = kotlin.math.exp(logMin + (logMax - logMin) * t0).roundToInt()
                    var e = kotlin.math.exp(logMin + (logMax - logMin) * t1).roundToInt()
                    s = s.coerceIn(1, maxBin)
                    if (b > 0 && s <= prevEnd && prevEnd < maxBin) {
                        s = prevEnd
                    }
                    e = e.coerceIn(s, maxBin)
                    binStarts[b] = s
                    binEnds[b] = e
                    prevEnd = e
                }
            }

            var bassSum = 0f
            var midSum = 0f
            for (b in 0 until BAND_COUNT) {
                val start = binStarts[b]
                val end = binEnds[b]
                var magSum = 0.0
                var count = 0
                for (k in start..end) {
                    val idx = 2 * k
                    if (idx + 1 >= n) break
                    val re = fft[idx].toDouble()
                    val im = fft[idx + 1].toDouble()
                    magSum += hypot(re, im)
                    count++
                }
                val avgMag = if (count > 0) (magSum / count).toFloat() else 0f
                val freqCompensation = 0.85f + (b.toFloat() / (BAND_COUNT - 1).toFloat()) * 1.35f
                val normalized = ((sqrt((avgMag * freqCompensation / 68f).coerceAtLeast(0f))) * 0.92f)
                    .coerceIn(0f, 1f)
                latestBands[b] = normalized
                if (b < 6) bassSum += normalized
                else if (b < 16) midSum += normalized
            }
            latestBassEnergy = (bassSum / 6f).coerceIn(0f, 1f)
            latestMidEnergy = (midSum / 10f).coerceIn(0f, 1f)
        }
        val bNorm = latestBassEnergy
        val mNorm = latestMidEnergy
        listeners.forEach { it.onEnergyUpdate(bNorm, mNorm) }
    }

    fun readBandsInto(dest: FloatArray) {
        val count = minOf(dest.size, BAND_COUNT)
        synchronized(lock) {
            if (!isPlaybackActive) {
                for (i in 0 until count) dest[i] = 0f
                return
            }
            for (i in 0 until count) {
                dest[i] = latestBands[i]
            }
        }
    }
}

object RellyEqualizerConfig {
    const val PREF_EQ_ENABLED = "EQ_ENABLED"
    const val PREF_EQ_PRESET = "EQ_PRESET"
    const val PREF_EQ_BAND_LEVELS = "EQ_BAND_LEVELS"
    const val PREF_EQ_BASS_BOOST = "EQ_BASS_BOOST"

    const val PRESET_NORMAL = "Normal"
    const val PRESET_BASS = "Graves"
    const val PRESET_VOCALS = "Voces"
    const val PRESET_ROCK = "Rock"
    const val PRESET_ELECTRONIC = "Electrónica"
    const val PRESET_POP = "Pop"
    const val PRESET_CUSTOM = "Personalizado"

    val PRESET_NAMES = listOf(
        PRESET_NORMAL,
        PRESET_BASS,
        PRESET_VOCALS,
        PRESET_ROCK,
        PRESET_ELECTRONIC,
        PRESET_POP,
        PRESET_CUSTOM
    )

    data class BandSpec(
        val index: Int,
        val centerFreqHz: Int,
        val label: String
    )

    data class EqualizerMeta(
        val bands: List<BandSpec>,
        val minLevelMb: Short,
        val maxLevelMb: Short
    )

    private val fallbackMeta = EqualizerMeta(
        bands = listOf(
            BandSpec(0, 60, "60 Hz"),
            BandSpec(1, 230, "230 Hz"),
            BandSpec(2, 910, "910 Hz"),
            BandSpec(3, 3600, "3.6 kHz"),
            BandSpec(4, 14000, "14 kHz")
        ),
        minLevelMb = -1500,
        maxLevelMb = 1500
    )

    @Volatile private var cachedMeta: EqualizerMeta? = null

    fun formatFreqLabel(hz: Int): String {
        return if (hz >= 1000) {
            val khz = hz / 1000f
            if (khz % 1f < 0.05f) "${khz.toInt()} kHz" else String.format(java.util.Locale.US, "%.1f kHz", khz)
        } else {
            "$hz Hz"
        }
    }

    fun probeEqualizerMeta(sessionId: Int): EqualizerMeta {
        if (sessionId <= 0) {
            cachedMeta?.let { return it }
        }
        var tempEq: Equalizer? = null
        return try {
            tempEq = Equalizer(0, sessionId.coerceAtLeast(0))
            val numBands = tempEq.numberOfBands.toInt().coerceIn(1, 16)
            val range = tempEq.bandLevelRange
            val minMb = range.getOrNull(0) ?: (-1500).toShort()
            val maxMb = range.getOrNull(1) ?: 1500.toShort()
            val specs = (0 until numBands).map { b ->
                val hz = (tempEq.getCenterFreq(b.toShort()) / 1000).coerceAtLeast(20)
                BandSpec(b, hz, formatFreqLabel(hz))
            }
            EqualizerMeta(specs, minMb, maxMb).also { cachedMeta = it }
        } catch (_: Throwable) {
            cachedMeta ?: fallbackMeta
        } finally {
            try { tempEq?.release() } catch (_: Throwable) {}
        }
    }

    fun isEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(PREF_EQ_ENABLED, false)

    fun getPresetName(prefs: SharedPreferences): String =
        prefs.getString(PREF_EQ_PRESET, PRESET_NORMAL) ?: PRESET_NORMAL

    fun getBassBoostStrength(prefs: SharedPreferences): Int =
        prefs.getInt(PREF_EQ_BASS_BOOST, 0).coerceIn(0, 1000)

    fun summaryLabel(prefs: SharedPreferences): String {
        if (!isEnabled(prefs)) return "Desactivado"
        val preset = getPresetName(prefs)
        val bassPct = getBassBoostStrength(prefs) / 10
        return if (bassPct > 0) "Activo · $preset · Graves +${bassPct}%" else "Activo · $preset"
    }

    fun computePresetLevelsMb(presetName: String, meta: EqualizerMeta): ShortArray {
        val minMb = meta.minLevelMb.toInt()
        val maxMb = meta.maxLevelMb.toInt()
        return ShortArray(meta.bands.size) { i ->
            val hz = meta.bands[i].centerFreqHz
            val db = when (presetName) {
                PRESET_BASS -> when {
                    hz < 150 -> 6.5f
                    hz < 450 -> 4.0f
                    hz < 1600 -> 0.0f
                    hz < 5500 -> -0.5f
                    else -> 1.0f
                }
                PRESET_VOCALS -> when {
                    hz < 150 -> -2.5f
                    hz < 450 -> 0.5f
                    hz < 1600 -> 4.0f
                    hz < 5500 -> 5.0f
                    else -> 1.5f
                }
                PRESET_ROCK -> when {
                    hz < 150 -> 4.5f
                    hz < 450 -> 2.0f
                    hz < 1600 -> -1.5f
                    hz < 5500 -> 3.0f
                    else -> 4.5f
                }
                PRESET_ELECTRONIC -> when {
                    hz < 150 -> 6.0f
                    hz < 450 -> 3.5f
                    hz < 1600 -> -1.0f
                    hz < 5500 -> 2.5f
                    else -> 5.0f
                }
                PRESET_POP -> when {
                    hz < 150 -> 2.5f
                    hz < 450 -> 1.5f
                    hz < 1600 -> 2.0f
                    hz < 5500 -> 3.0f
                    else -> 2.0f
                }
                else -> 0.0f
            }
            (db * 100f).roundToInt().coerceIn(minMb, maxMb).toShort()
        }
    }

    fun loadBandLevelsMb(prefs: SharedPreferences, meta: EqualizerMeta): ShortArray {
        val raw = prefs.getString(PREF_EQ_BAND_LEVELS, "").orEmpty().trim()
        if (raw.isEmpty()) {
            val preset = getPresetName(prefs)
            return if (preset == PRESET_CUSTOM) {
                ShortArray(meta.bands.size) { 0 }
            } else {
                computePresetLevelsMb(preset, meta)
            }
        }
        val parts = raw.split(",")
        val minMb = meta.minLevelMb.toInt()
        val maxMb = meta.maxLevelMb.toInt()
        return ShortArray(meta.bands.size) { idx ->
            val v = parts.getOrNull(idx)?.trim()?.toIntOrNull() ?: 0
            v.coerceIn(minMb, maxMb).toShort()
        }
    }

    fun saveSettings(
        prefs: SharedPreferences,
        enabled: Boolean,
        presetName: String,
        levelsMb: ShortArray,
        bassBoostStrength: Int
    ) {
        prefs.edit()
            .putBoolean(PREF_EQ_ENABLED, enabled)
            .putString(PREF_EQ_PRESET, presetName)
            .putString(PREF_EQ_BAND_LEVELS, levelsMb.joinToString(","))
            .putInt(PREF_EQ_BASS_BOOST, bassBoostStrength.coerceIn(0, 1000))
            .apply()
    }
}
