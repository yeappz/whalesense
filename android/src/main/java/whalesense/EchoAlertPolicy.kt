package whalesense

import kotlin.math.abs

// Yeapps code: repeated echo evidence only; a mono range does not establish direction.
class EchoAlertPolicy {
    private var candidate = Float.NaN
    private var count = 0
    private var since = 0L
    private var lastAlert = -10000L
    private var lastRange = Float.NaN
    private var lastValid = 0L
    private var uncertain = false

    fun reset(now: Long) {
        candidate = Float.NaN; count = 0; since = now
        lastAlert = now - 10000; lastRange = Float.NaN
        lastValid = now; uncertain = false
    }

    fun observe(ranges: FloatArray, now: Long): Float? {
        val nearest = ranges.filter { it.isFinite() && it in 0.25f..3.1f }.minOrNull()
        if (nearest == null) {
            if (now - lastValid > 1200) { count = 0; candidate = Float.NaN }
            return null
        }
        if (now - lastValid > 1200) { count = 0; candidate = Float.NaN }
        lastValid = now; uncertain = false
        if (!candidate.isFinite() || abs(nearest - candidate) > 0.2f) {
            candidate = nearest; count = 1; since = now; return null
        }
        candidate = candidate * 0.5f + nearest * 0.5f
        count++
        if (count < 3 || now - since < 600 || now - lastAlert < 5000) return null
        if (lastRange.isFinite() && abs(candidate - lastRange) < 0.3f && now - lastAlert < 15000) return null
        lastRange = candidate; lastAlert = now
        return candidate
    }

    fun missing(now: Long): Boolean {
        if (uncertain || now - lastValid < 6000 || now - lastAlert < 5000) return false
        uncertain = true; lastAlert = now; candidate = Float.NaN; count = 0
        return true
    }
}
