package com.whalesense.data

import kotlin.math.*

class Track(val cm: Double, val closing: Double)   // closing speed in m/s, positive = getting nearer

/** Looks at single pings, so a moving echo is not averaged away. An obstacle is reported
 *  only when its peaks lie on one straight distance-time line in 4 of 5 pings. */
object Tracker {
    private fun peaks(p: Profile, c: Calibration): List<Double> {
        val s = DoubleArray(WhaleCalibrator.L) { l ->
            if (l < WhaleCalibrator.NEAR) 0.0 else hypot(p.re[l] - c.refRe[l], p.im[l] - c.refIm[l]) / c.sigma[l] }
        val out = ArrayList<Int>()
        for (l in s.indices.filter { s[it] >= 4 }.sortedByDescending { s[it] }) {
            if (out.none { abs(it - l) < 30 }) out.add(l)
            if (out.size == 3) break
        }
        return out.map { it * WhaleCalibrator.CM }
    }

    fun track(pings: List<Profile>, c: Calibration): Track? {
        val found = pings.map { peaks(it, c) }
        var best: Track? = null; var bestCount = 3; var bestError = 1e9
        for (i in found.indices) for (j in i + 1 until found.size) for (a in found[i]) for (b in found[j]) {
            val perPing = (b - a) / (j - i)                 // cm per 100 ms
            if (abs(perPing) > 25) continue                 // faster than 2.5 m/s is not believable
            var n = 0; var error = 0.0
            for (k in found.indices) {
                val want = a + perPing * (k - i)
                val near = found[k].minByOrNull { abs(it - want) } ?: continue
                if (abs(near - want) <= 8) { n++; error += abs(near - want) }
            }
            if (n > bestCount || (n == bestCount && error < bestError)) {
                bestCount = n; bestError = error
                best = Track(a + perPing * (found.size - 1 - i), -perPing / 10)
            }
        }
        return best
    }

    /** Distance needed to react: what you cover during the delay and reaction, plus a margin. */
    fun warnCm(pace: Double) = 100 * (pace * 2.2 + 0.6)
}
