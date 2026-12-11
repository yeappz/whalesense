package whalesense

import kotlin.math.abs

// Yeapps code: retain a stable pulse phase; reject reference jumps rather than moving all ranges.
class DirectPathTracker(private val period: Int) {
    private var phase = -1
    private var confirmations = 0
    private var failures = 0
    fun reset() { phase = -1; confirmations = 0; failures = 0 }
    fun select(values: FloatArray, offset: Int): Int {
        var strongest = 0
        for (i in 1 until period) if (values[offset+i] > values[offset+strongest]) strongest = i
        val maximum = values[offset+strongest]
        if (!maximum.isFinite() || maximum < 1e-3f) { reset(); return -1 }
        if (phase < 0) { phase = strongest; confirmations = 1; return -1 }
        var best = phase
        for (delta in -8..8) {
            val index = (phase + delta + period) % period
            if (values[offset+index] > values[offset+best]) best = index
        }
        if (values[offset+best] < maximum * 0.1f) {
            if (++failures >= 5) reset()
            return -1
        }
        failures = 0; phase = best; confirmations++
        return if (confirmations >= 3) offset + best else -1
    }
}
