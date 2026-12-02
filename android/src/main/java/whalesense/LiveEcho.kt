package whalesense

class LiveEcho {
    @Volatile private var sample = Pair(0L, FloatArray(0))
    fun update(ranges: FloatArray, now: Long) {
        sample = Pair(now, ranges.filter { it.isFinite() && it in 0.25f..3.1f }.toFloatArray())
    }
    fun ranges(now: Long): FloatArray {
        val s = sample
        return if (now - s.first in 0..1000) s.second else FloatArray(0)
    }
    fun clear() { sample = Pair(0L, FloatArray(0)) }
}
