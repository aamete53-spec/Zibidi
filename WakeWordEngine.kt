package com.jarvis.assistant

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.json.JSONArray
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sesini kaydederek tamamen cihaz içinde (offline) özel uyandırma kelimesi algılayan motor.
 * 16 kHz PCM ses sinyallerinden Log-Mel / Spektral özellik vektörleri çıkarır ve
 * Dynamic Time Warping (DTW) ile kayıtlı örneklerinle karşılaştırır.
 */
class WakeWordEngine(private val context: Context) {

    companion object {
        const val SAMPLE_RATE = 16000
        private const val FRAME_SIZE = 400      // 25 ms
        private const val HOP_SIZE = 160        // 10 ms
        private const val NUM_BANDS = 16
        private const val TEMPLATE_FILE = "wake_templates.json"
        private const val RECORD_SECONDS = 1.6
    }

    private val templates = mutableListOf<List<DoubleArray>>()

    init {
        loadTemplates()
    }

    fun templateCount(): Int = templates.size

    fun clearTemplates() {
        templates.clear()
        File(context.filesDir, TEMPLATE_FILE).delete()
    }

    @SuppressLint("MissingPermission")
    fun recordSampleAndSave(): Boolean {
        val totalSamples = (SAMPLE_RATE * RECORD_SECONDS).toInt()
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(minBuf, totalSamples * 2)
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) return false

        val buffer = ShortArray(totalSamples)
        recorder.startRecording()
        var offset = 0
        while (offset < totalSamples) {
            val read = recorder.read(buffer, offset, totalSamples - offset)
            if (read <= 0) break
            offset += read
        }
        recorder.stop()
        recorder.release()

        val trimmed = trimSilence(buffer.copyOf(offset))
        if (trimmed.size < SAMPLE_RATE / 4) return false

        val features = extractFeatures(trimmed)
        if (features.size < 8) return false

        templates.add(features)
        saveTemplates()
        return true
    }

    fun matchesWakeWord(pcmWindow: ShortArray, threshold: Double): Boolean {
        if (templates.isEmpty()) return false
        val trimmed = trimSilence(pcmWindow)
        if (trimmed.size < SAMPLE_RATE / 5) return false

        val candidate = extractFeatures(trimmed)
        if (candidate.size < 8) return false

        var bestDist = Double.MAX_VALUE
        for (tpl in templates) {
            val dist = dtwDistance(candidate, tpl)
            if (dist < bestDist) bestDist = dist
        }
        return bestDist <= threshold
    }

    private fun trimSilence(samples: ShortArray): ShortArray {
        val absThreshold = 450
        var start = 0
        var end = samples.size - 1
        while (start < end && abs(samples[start].toInt()) < absThreshold) start++
        while (end > start && abs(samples[end].toInt()) < absThreshold) end--
        val pad = min(SAMPLE_RATE / 15, start)
        val s = max(0, start - pad)
        val e = min(samples.size, end + pad + 1)
        return samples.copyOfRange(s, e)
    }

    private fun extractFeatures(samples: ShortArray): List<DoubleArray> {
        val frames = mutableListOf<DoubleArray>()
        var idx = 0
        while (idx + FRAME_SIZE <= samples.size) {
            val frame = DoubleArray(FRAME_SIZE)
            for (i in 0 until FRAME_SIZE) {
                val window = 0.54 - 0.46 * cos(2.0 * PI * i / (FRAME_SIZE - 1))
                frame[i] = (samples[idx + i] / 32768.0) * window
            }
            val bands = computeLogBands(frame)
            frames.add(bands)
            idx += HOP_SIZE
        }
        return normalizeFrames(frames)
    }

    private fun computeLogBands(frame: DoubleArray): DoubleArray {
        // Basit DFT tabanlı enerji bantları (16 log-frekans bandı)
        val n = frame.size
        val half = n / 2
        val mag = DoubleArray(half)
        for (k in 1 until half) {
            var re = 0.0
            var im = 0.0
            val angleStep = 2.0 * PI * k / n
            for (t in 0 until n step 2) {
                val angle = angleStep * t
                re += frame[t] * cos(angle)
                im -= frame[t] * sin(angle)
            }
            mag[k] = re * re + im * im
        }
        val bands = DoubleArray(NUM_BANDS)
        val binsPerBand = max(1, half / NUM_BANDS)
        for (b in 0 until NUM_BANDS) {
            var sum = 1e-9
            val start = b * binsPerBand
            val end = min(half, start + binsPerBand)
            for (k in start until end) sum += mag[k]
            bands[b] = log10(sum)
        }
        return bands
    }

    private fun normalizeFrames(frames: List<DoubleArray>): List<DoubleArray> {
        if (frames.isEmpty()) return frames
        val mean = DoubleArray(NUM_BANDS)
        for (f in frames) {
            for (i in 0 until NUM_BANDS) mean[i] += f[i]
        }
        for (i in 0 until NUM_BANDS) mean[i] /= frames.size

        val std = DoubleArray(NUM_BANDS)
        for (f in frames) {
            for (i in 0 until NUM_BANDS) std[i] += (f[i] - mean[i]).pow(2.0)
        }
        for (i in 0 until NUM_BANDS) std[i] = max(1e-4, sqrt(std[i] / frames.size))

        return frames.map { f ->
            DoubleArray(NUM_BANDS) { i -> (f[i] - mean[i]) / std[i] }
        }
    }

    private fun dtwDistance(a: List<DoubleArray>, b: List<DoubleArray>): Double {
        val n = a.size
        val m = b.size
        if (abs(n - m) > max(n, m) * 0.65) return Double.MAX_VALUE

        val dp = Array(n + 1) { DoubleArray(m + 1) { Double.MAX_VALUE } }
        dp[0][0] = 0.0
        for (i in 1..n) {
            for (j in 1..m) {
                val cost = euclidean(a[i - 1], b[j - 1])
                val bestPrev = min(dp[i - 1][j], min(dp[i][j - 1], dp[i - 1][j - 1]))
                dp[i][j] = cost + bestPrev
            }
        }
        return dp[n][m] / (n + m)
    }

    private fun euclidean(v1: DoubleArray, v2: DoubleArray): Double {
        var s = 0.0
        for (i in v1.indices) {
            val d = v1[i] - v2[i]
            s += d * d
        }
        return sqrt(s)
    }

    private fun saveTemplates() {
        val root = JSONArray()
        for (tpl in templates) {
            val tplArr = JSONArray()
            for (frame in tpl) {
                val fArr = JSONArray()
                frame.forEach { fArr.put(it) }
                tplArr.put(fArr)
            }
            root.put(tplArr)
        }
        File(context.filesDir, TEMPLATE_FILE).writeText(root.toString())
    }

    private fun loadTemplates() {
        val file = File(context.filesDir, TEMPLATE_FILE)
        if (!file.exists()) return
        try {
            val root = JSONArray(file.readText())
            for (t in 0 until root.length()) {
                val tplArr = root.getJSONArray(t)
                val tpl = mutableListOf<DoubleArray>()
                for (f in 0 until tplArr.length()) {
                    val fArr = tplArr.getJSONArray(f)
                    tpl.add(DoubleArray(fArr.length()) { i -> fArr.getDouble(i) })
                }
                templates.add(tpl)
            }
        } catch (_: Exception) {
        }
    }
}
