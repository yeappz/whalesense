package whalesense

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

// Yeapps code: local speech, bounded vibration, and capture gating during feedback.
class EchoFeedback(context: Context, private val gate: (Boolean) -> Unit,
                   private val unavailable: () -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    private val policy = EchoAlertPolicy()
    private var ready = false
    private var closed = false
    private var active = false
    private var busy = false
    private var generation = 0L
    private var lastSample = -1L
    @Volatile private var sample = Pair(0L, FloatArray(0))
    var voice = true
    var vibration = true
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            handler.post {
                if (!closed) {
                    val language = tts?.setLanguage(Locale.US) ?: TextToSpeech.ERROR
                    ready = status == TextToSpeech.SUCCESS && language >= 0 &&
                        tts?.voice?.isNetworkConnectionRequired == false
                    if (!ready) unavailable()
                }
            }
        }
        tts?.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { handler.post { finish(id) } }
            @Deprecated("Platform callback")
            override fun onError(id: String?) { handler.post { finish(id) } }
        })
    }

    fun offer(ranges: FloatArray, now: Long) { sample = Pair(now, ranges.copyOf()) }

    fun start() {
        stop(); active = true; policy.reset(SystemClock.elapsedRealtime())
        handler.post(tick)
    }

    fun stop() {
        active = false; generation++; handler.removeCallbacks(tick)
        tts?.stop(); vibrator.cancel(); busy = false; gate(false)
        sample = Pair(0L, FloatArray(0)); lastSample = -1
    }

    fun close() { stop(); closed = true; tts?.shutdown(); tts = null }

    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val now = SystemClock.elapsedRealtime()
            if (!busy && (voice || vibration)) {
                val s = sample
                if (s.first != lastSample && now - s.first in 0..1000) {
                    lastSample = s.first
                    policy.observe(s.second, now)?.let { range ->
                        signal(String.format(Locale.US, "Echo distance approximately %.1f meters.", range), range < 1f)
                    }
                }
                if (!busy && policy.missing(now)) signal("No reliable echo.", false)
            }
            handler.postDelayed(this, 350)
        }
    }

    private fun signal(message: String, near: Boolean) {
        if (!active || busy || (!vibration && (!voice || !ready))) return
        busy = true; gate(true)
        val id = (++generation).toString()
        if (vibration && vibrator.hasVibrator()) {
            val pattern = if (near) longArrayOf(0, 90, 100, 90) else longArrayOf(0, 100)
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        }
        if (voice && ready) {
            // Yeapps code: let the sonar loop mute and drain before speech starts.
            handler.postDelayed({
                if (active && id == generation.toString()) {
                    val status = tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, id)
                    if (status != TextToSpeech.SUCCESS) finish(id)
                }
            }, 160)
            handler.postDelayed({ finish(id) }, 8000)
        } else handler.postDelayed({ finish(id) }, 450)
    }

    private fun finish(id: String?) {
        if (!busy || id != generation.toString()) return
        generation++
        tts?.stop()
        val token = generation
        handler.postDelayed({
            if (active && token == generation) {
                busy = false; gate(false)
                sample = Pair(0L, FloatArray(0)); lastSample = -1
            }
        }, 450)
    }
}
