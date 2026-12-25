package com.whalesense.data

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.*
import android.media.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** Plays 40 chirps per band and records signed PCM. Needs RECORD_AUDIO. Call off the UI thread. */
class WhaleRecorder(private val ctx: Context) : SensorEventListener {
    var cancelled: () -> Boolean = { false }
    var progress: (Int, Int) -> Unit = { _, _ -> }
    private fun active() { if (cancelled()) throw java.util.concurrent.CancellationException("Stopped") }
    private val sr = 48000
    private val pings = 40
    private val bands = listOf(12000 to 16000, 16000 to 20000, 18000 to 21000)
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    @Volatile var yawDeg = 0f
        private set
    val dir = File(ctx.noBackupFilesDir, "whale").apply { mkdirs() }

    fun start() {
        sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)?.let {
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }
    fun stop() = sm.unregisterListener(this)
    override fun onSensorChanged(e: SensorEvent) {
        val r = FloatArray(9); val o = FloatArray(3)
        SensorManager.getRotationMatrixFromVector(r, e.values)
        SensorManager.getOrientation(r, o)
        yawDeg = Math.toDegrees(o[0].toDouble()).toFloat()
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    /** Audio source in use; -1 = not chosen yet. Calibration and scans must use the same one. */
    @Volatile var locked = -1

    private fun sources(): List<Int> {
        if (locked >= 0) return listOf(locked)
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val raw = am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        return listOfNotNull(if (raw) MediaRecorder.AudioSource.UNPROCESSED else null,
            MediaRecorder.AudioSource.MIC)
    }

    private fun chirp(f0: Int, f1: Int, count: Int): ShortArray {
        val n = sr * 4 / 1000; val dur = n.toDouble() / sr
        val c = ShortArray(n) { i ->
            val t = i.toDouble() / sr; val w = 0.5 - 0.5 * cos(2 * PI * i / (n - 1))
            (sin(2 * PI * (f0 * t + (f1 - f0) * t * t / (2 * dur))) * w * 26000).toInt().toShort()
        }
        val gap = sr / 10
        val tx = ShortArray(gap * (count + 2))
        for (k in 1..count) c.copyInto(tx, k * gap)
        return tx
    }

    @SuppressLint("MissingPermission")
    private fun attempt(source: Int, tx: ShortArray, size: Int, f0: Int): ShortArray {
        active()
        val rx = ShortArray(size)
        val min = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(source, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, size * 2))
        var play: AudioTrack? = null
        try {
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "mic did not open" }
            play = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(tx.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
            check(play.write(tx, 0, tx.size) == tx.size) { "Chirp playback unavailable" }
            active()
            rec.startRecording()
            check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "mic did not start" }
            play.play()
            var got = 0
            while (got < size) {
                active()
                val k = rec.read(rx, got, min(1440, size - got))
                check(k > 0) { "read error $k" }
                got += k
                progress(f0, got * 100 / size)
            }
        } finally {
            runCatching { play?.stop() }; play?.release()
            runCatching { rec.stop() }; rec.release()
        }
        return rx
    }

    fun peak(x: ShortArray) = x.maxOf { abs(it.toInt()) }

    /** Tries each source twice. Silence is an error, never data. */
    fun record(f0: Int, f1: Int, count: Int = pings, tail: Int = sr / 2): ShortArray {
        val tx = chirp(f0, f1, count)
        var why = "no audio source"
        for (source in sources()) repeat(2) {
            try {
                val rx = attempt(source, tx, tx.size + tail, f0)
                if (peak(rx) >= 100) {
                    check(rx.count { abs(it.toInt()) >= 32700 } < rx.size / 1000) { "recording is clipping" }
                    locked = source
                    return rx
                }
                why = "the mic returned silence"
            } catch (e: java.util.concurrent.CancellationException) { throw e }
            catch (e: Exception) { why = e.message ?: "mic error" }
            active(); Thread.sleep(300)
        }
        error("$why. Close other apps that use the mic (calls, recorder, assistant), then try again" +
            if (locked >= 0) ". If it still fails, calibrate again" else "")
    }

    /** One line per source, so a silent mic can be seen and reported. */
    fun test(): String {
        val tx = chirp(16000, 20000, 5)
        val keep = locked; locked = -1
        val all = sources(); locked = keep
        return all.joinToString("\n") { source ->
            "Source $source: " + try {
                val p = peak(attempt(source, tx, tx.size + sr / 2, 16000))
                if (p < 100) "silent (peak $p)" else "hears sound (peak $p of 32767)"
            } catch (e: java.util.concurrent.CancellationException) { throw e }
            catch (e: Exception) { e.message ?: "failed" }
        }
    }

    /** For scanning: band -> samples, nothing saved. */
    fun captureRaw(count: Int = pings): Map<Pair<Int, Int>, DoubleArray> = bands.associateWith { (f0, f1) ->
        val x = record(f0, f1, count); DoubleArray(x.size) { x[it].toDouble() }
    }

    /** For testing and training: saves one run (3 bands) and its labels. */
    fun capture(distanceCm: Int, room: String, session: String) {
        val run = System.currentTimeMillis()
        val csv = File(dir, "labels.csv")
        val rows = StringBuilder()
        for ((f0, f1) in bands) {
            val rx = record(f0, f1)
            val name = "${session}_${run}_$f0.pcm"
            val b = ByteBuffer.allocate(rx.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            b.asShortBuffer().put(rx)
            File(dir, name).writeBytes(b.array())
            rows.append("$name,$f0,$f1,$distanceCm,$room,$session,$run\n")
        }
        if (!csv.exists()) csv.writeText("file,f0,f1,distance_cm,room,session,run\n")
        csv.appendText(rows.toString())
    }
}
