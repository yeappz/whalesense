package whalesense

import java.io.File
import java.io.BufferedWriter
import org.json.JSONArray
import org.json.JSONObject

// Yeapps code: bounded app-private correlation records, never speech PCM or automatic uploads.
class EchoDiagnostics(private val directory: File) {
    private var writer: BufferedWriter? = null
    private var last = 0L
    private var lines = 0
    private var startTime = 0L
    fun start() {
        close(); directory.mkdirs()
        if ((directory.listFiles()?.sumOf { it.length() } ?: 0L) > 32L*1024*1024) return
        val file = File.createTempFile("echo_", ".jsonl", directory)
        writer = file.bufferedWriter(); last = 0; lines = 0
        startTime = android.os.SystemClock.elapsedRealtime()
    }
    private fun array(values: FloatArray) = JSONArray().apply {
        for (v in values) put(if (v.isFinite()) v.toDouble() else 0.0)
    }
    fun record(period: FloatArray, phase: Int, direct: Float, envelope: FloatArray,
               scores: FloatArray?, ranges: FloatArray, rawRanges: FloatArray = ranges) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (writer == null || now-last < 200 || lines >= 600) return
        last = now
        try {
            val row = JSONObject().put("schema",2).put("frame",lines).put("elapsed_ms",now-startTime)
                .put("sample_rate",Cfg.SR).put("min_k",Cfg.MIN_K).put("max_k",Cfg.MAX_K)
                .put("range_offset_m",0.05).put("phase",phase).put("direct_peak",direct.toDouble())
                .put("period_envelope",array(period)).put("envelope",array(envelope))
                .put("scores",array(scores ?: FloatArray(0))).put("ranges_m",array(ranges)).put("raw_ranges_m",array(rawRanges))
            writer?.apply { write(row.toString()); newLine(); flush() }; lines++
        } catch (_: Exception) { close() }
    }
    fun close() { try { writer?.close() } catch (_: Exception) {}; writer = null }
}
