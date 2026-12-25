package com.whalesense.data

/** Calibrates itself from ordinary use and starts over by itself when the phone's own sound
 *  changes. It only ever says "obstacle" or "don't know". It never says "clear". */
class AutoSense(var cals: List<Calibration> = listOf()) {
    class Out(val learning: Boolean, val cm: Double?, val relearned: Boolean = false, val weak: Boolean = false)
    private val pool = ArrayList<List<Profile>>()
    private var poses = ArrayList<Pair<Float, Int>>()
    private var changed = 0

    val learned get() = pool.size

    fun feed(run: List<Profile>, heading: Float, steps: Int, learn: Boolean = true): Out {
        var restarted = false
        if (cals.isNotEmpty() && WhaleCalibrator.drift(run, cals) > 0.35) {
            if (!learn) return Out(false, null)
            if (++changed < 2) return Out(false, null)
            cals = listOf(); pool.clear(); poses.clear(); changed = 0; restarted = true
        } else changed = 0
        // judge against what was learned before this capture, then learn from it
        val found = if (cals.isEmpty()) null else EchoNet.evaluate(run, cals, listOf())
        val newView = poses.none { (h, s) -> s == steps && kotlin.math.abs((heading - h + 540) % 360 - 180) < 25 }
        if (newView && learn) {
            pool.add(run); poses.add(heading to steps)
            if (pool.size > 16) { pool.removeAt(0); poses.removeAt(0) }
            if (pool.size >= 8) cals = (0..2).map { b -> WhaleCalibrator.selfCalibrate(pool.map { it[b] }) }
        }
        return Out(cals.isEmpty(), found?.distanceCm, restarted, found?.state == "possible")
    }
}

/** Two readings from the same view that agree within 15 cm make a detection certain.
 *  A weak echo is reported only when a second reading agrees with it. */
class Agree {
    class Seen(val cm: Double, val sure: Boolean)
    private var cm = 0.0; private var heading = 0f; private var steps = -1; private var has = false

    fun feed(now: Double?, h: Float, s: Int, weak: Boolean = false): Seen? {
        if (now == null) { has = false; return null }
        val sure = has && s == steps && kotlin.math.abs((h - heading + 540) % 360 - 180) < 25 && kotlin.math.abs(now - cm) <= 15
        val out = if (sure) (now + cm) / 2 else now
        cm = now; heading = h; steps = s; has = true
        return if (weak && !sure) null else Seen(out, sure)
    }
}
