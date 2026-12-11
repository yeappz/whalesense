package whalesense

import com.whalesense.EchoNet022
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

object Cfg {
    const val SR = 48000
    const val F0 = 16000.0          // chirp start Hz
    const val F1 = 20000.0          // chirp end Hz
    const val CH = 192              // chirp length in samples (4 ms)
    const val P = 1920              // chirp period in samples (40 ms, 25 Hz)
    const val MIN_K = 60            // ignore first samples after direct path (~0.2 m)
    const val MAX_K = 840           // max range window (~3 m)
    const val C = 343.0
    const val STEP_M = 0.7f         // your step length in metres
    const val CELL = 0.2f           // map cell size in metres
    const val OBS_GAP_M = 0.08f     // min movement between counted observations
    const val VOTE_MIN = 7          // votes needed to show a cell
}

class Sonar(private val onFrame: (FloatArray) -> Unit) {
    private val chirp = FloatArray(Cfg.CH) { i ->
        val t = i / Cfg.SR.toDouble()
        val T = Cfg.CH / Cfg.SR.toDouble()
        val ph = 2 * PI * (Cfg.F0 * t + (Cfg.F1 - Cfg.F0) / (2 * T) * t * t)
        val w = 0.5 * (1 - cos(2 * PI * i / (Cfg.CH - 1)))
        (sin(ph) * w).toFloat()
    }
    @Volatile private var running = false
    @Volatile var net: EchoNet? = null
    @Volatile var feedbackQuiet = false
    var diagnostics: EchoDiagnostics? = null
    private val directPath = DirectPathTracker(Cfg.P)
    private val rangeTracker = EchoRangeTracker()
    val usingNet: Boolean get() = net != null
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "sonar").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.join(800)
        thread = null
    }

    private fun loop() {
        var track: AudioTrack? = null
        var rec: AudioRecord? = null
        try {
            directPath.reset(); rangeTracker.reset(); diagnostics?.start()
            val pcm = ShortArray(Cfg.P)
            for (i in chirp.indices) pcm[i] = (chirp[i] * 0.7f * 32767f).toInt().toShort()
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(Cfg.SR)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setBufferSizeInBytes(Cfg.P * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            track.setLoopPoints(0, Cfg.P, -1)

            val min = AudioRecord.getMinBufferSize(
                Cfg.SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val size = max(min, Cfg.P * 8)
            rec = AudioRecord(
                MediaRecorder.AudioSource.UNPROCESSED, Cfg.SR,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                rec = AudioRecord(
                    MediaRecorder.AudioSource.MIC, Cfg.SR,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size
                )
            }
            rec.startRecording()
            track.play()

            val buf = ShortArray(Cfg.P)
            val ring = FloatArray(3 * Cfg.P)
            var frames = 0
            var quiet = false
            while (running) {
                if (quiet != feedbackQuiet) {
                    quiet = feedbackQuiet
                    track.setVolume(if (quiet) 0f else 1f)
                    ring.fill(0f); frames = 0; directPath.reset(); rangeTracker.reset()
                }
                var got = 0
                while (got < Cfg.P && running) {
                    val n = rec.read(buf, got, Cfg.P - got)
                    if (n <= 0) break
                    got += n
                }
                if (got < Cfg.P) continue
                if (quiet || feedbackQuiet) { ring.fill(0f); frames = 0; continue }
                System.arraycopy(ring, Cfg.P, ring, 0, 2 * Cfg.P)
                for (i in 0 until Cfg.P) ring[2 * Cfg.P + i] = buf[i] / 32768f
                if (++frames < 4) continue
                onFrame(process(ring))
            }
        } catch (e: Exception) {
            running = false
        } finally {
            diagnostics?.close()
            try { track?.stop() } catch (_: Exception) {}
            track?.release()
            try { rec?.stop() } catch (_: Exception) {}
            rec?.release()
        }
    }

    private val corr = FloatArray(3 * Cfg.P)
    private val signedCorr = FloatArray(3 * Cfg.P)
    private val leakage = EchoInput.leakageTemplate(chirp)

    private fun process(ring: FloatArray): FloatArray {
        val lo = Cfg.P
        val hi = 2 * Cfg.P + Cfg.MAX_K + 2
        for (i in lo until hi) {
            var s = 0f
            for (j in 0 until Cfg.CH) s += ring[i + j] * chirp[j]
            signedCorr[i] = s
            corr[i] = abs(s)
        }
        val p = directPath.select(corr, lo)
        if (p < 0) {
            rangeTracker.update(FloatArray(0), android.os.SystemClock.elapsedRealtime())
            diagnostics?.record(corr.copyOfRange(lo, 2*Cfg.P), -1, 0f, FloatArray(0), null, FloatArray(0))
            return FloatArray(0)
        }
        val pm = corr[p]

        val n = Cfg.MAX_K - Cfg.MIN_K + 1
        val e = FloatArray(n) { corr[p + Cfg.MIN_K + it] }

        val nn = net
        if (nn != null) {
            val residual = EchoInput.subtractLeakage(signedCorr, p, leakage)
            val prob = nn.infer(FloatArray(n) { EchoNet022.normalize(residual[it].toDouble(), pm.toDouble()) })
            if (prob != null && prob.size == n) {
                val bins = EchoPeaks.bins(prob, residual)
                val raw = FloatArray(bins.size) { ((Cfg.MIN_K + bins[it]) * Cfg.C / (2 * Cfg.SR)).toFloat() }
                val result = rangeTracker.update(raw, android.os.SystemClock.elapsedRealtime())
                diagnostics?.record(corr.copyOfRange(lo, 2*Cfg.P), p-lo, pm, e, prob, result, raw)
                return result
            }
        }
        val sorted = e.sortedArray()
        val med = sorted[n / 2]
        val dev = FloatArray(n) { abs(e[it] - med) }.sortedArray()
        val mad = dev[n / 2]
        val thr = max(med + 8f * 1.4826f * mad, 0.003f * pm)

        val cand = ArrayList<Int>()
        for (i in 1 until n - 1) {
            if (e[i] > thr && e[i] >= e[i - 1] && e[i] > e[i + 1]) cand.add(i)
        }
        cand.sortByDescending { e[it] }
        val picked = ArrayList<Int>()
        for (i in cand) {
            if (picked.size >= 4) break
            if (picked.all { abs(it - i) >= 12 }) picked.add(i)
        }
        val result = FloatArray(picked.size) { idx ->
            val i = picked[idx]
            val a = e[i - 1]; val b = e[i]; val c = e[i + 1]
            val den = a - 2 * b + c
            val d = if (abs(den) > 1e-9f) 0.5f * (a - c) / den else 0f
            (((Cfg.MIN_K + i + d) * Cfg.C / Cfg.SR) / 2.0).toFloat() + 0.05f
        }
        val tracked = rangeTracker.update(result, android.os.SystemClock.elapsedRealtime())
        diagnostics?.record(corr.copyOfRange(lo, 2*Cfg.P), p-lo, pm, e, null, tracked, result)
        return tracked
    }
}
