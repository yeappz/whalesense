package com.whalesense.data

import kotlin.math.*

/** noise = level before the first chirp, as a share of the direct sound. */
class Profile(val re: DoubleArray, val im: DoubleArray, val blocks: List<Profile> = emptyList(), val noise: Double = 0.0)
class Result(val state: String, val distanceCm: Double?, val moving: Boolean)
class Calibration(val refRe: DoubleArray, val refIm: DoubleArray, val sigma: DoubleArray)
class Hit(val distanceCm: Double, val score: Double)

object WhaleCalibrator {
    const val SR = 48000; const val FIRST = 60; const val BINS = 781; const val PINGS = 40
    const val GAP = 4800; const val L = FIRST + BINS
    const val CM = 34300.0 / (2 * SR)
    const val NEAR = 140            // 50 cm. Closer than this the phone's own ringing hides echoes.
    private const val TAIL = 0.3    // a change under 30 % of the own-sound level there is not evidence

    /** The noise level may never be below a share of the direct pulse's tail at that distance. */
    private fun floorTail(sig: DoubleArray, rr: DoubleArray, ri: DoubleArray) = DoubleArray(L) { l ->
        var e = 0.0
        for (i in max(0, l - 8)..min(L - 1, l + 8)) e = max(e, hypot(rr[i], ri[i]))
        max(sig[l], TAIL * e)
    }

    /** How much the phone's own sound differs from calibration. 0 = identical. */
    fun drift(p: List<Profile>, c: List<Calibration>): Double = p.indices.map { b ->
        var diff = 0.0; var base = 0.0
        for (l in 0 until NEAR) {
            diff += hypot(p[b].re[l] - c[b].refRe[l], p[b].im[l] - c[b].refIm[l])
            base += hypot(c[b].refRe[l], c[b].refIm[l])
        }
        diff / base
    }.sorted()[p.size / 2]

    private fun median(v: DoubleArray): Double {
        val s = v.sortedArray(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }
    private fun trimmed(v: DoubleArray): Double {
        val s = v.sortedArray(); val t = s.size / 5
        var sum = 0.0; for (i in t until s.size - t) sum += s[i]
        return sum / (s.size - 2 * t)
    }

    /** x = one captured band (PCM16 as doubles), f0/f1 = that band's chirp edges in Hz. */
    fun profile(x: DoubleArray, f0: Int, f1: Int, count: Int = PINGS,
                perPing: MutableList<Profile>? = null): Profile {
        val n = SR * 4 / 1000
        val ci = DoubleArray(n); val cq = DoubleArray(n)
        val dur = n.toDouble() / SR
        for (i in 0 until n) {
            val t = i.toDouble() / SR; val w = 0.5 - 0.5 * cos(2 * PI * i / (n - 1))
            val ph = 2 * PI * (f0 * t + (f1 - f0) * t * t / (2 * dur))
            ci[i] = w * sin(ph); cq[i] = w * cos(ph)
        }
        require(x.size >= n + L && count >= 4) { "Incomplete microphone buffer" }
        val len = x.size - n
        val zr = DoubleArray(len); val zi = DoubleArray(len); val m = DoubleArray(len)
        for (l in 0 until len) {
            var a = 0.0; var b = 0.0
            for (j in 0 until n) { a += x[l + j] * ci[j]; b += x[l + j] * cq[j] }
            zr[l] = a; zi[l] = b; m[l] = hypot(a, b)
        }
        val mx = m.max()
        val typical = median(DoubleArray(len / 16) { m[it * 16] })
        require(mx > 8 * typical) { "the mic did not clearly hear the ${f0 / 1000}-${f1 / 1000} kHz chirp. Unplug headphones, turn Bluetooth off and uncover the speaker and mic" }
        var first = m.indexOfFirst { it > 0.5 * mx }
        var best = first; for (i in first until min(first + 200, len)) if (m[i] > m[best]) best = i
        first = best
        val pr = ArrayList<DoubleArray>(); val pi = ArrayList<DoubleArray>()
        for (k in 0 until count) {
            val c = first + k * GAP; val lo = max(c - 100, 0); val hi = min(c + 100, len)
            if (lo >= hi) continue
            var a = lo; for (i in lo until hi) if (m[i] > m[a]) a = i
            if (a + L > len || m[a] <= 0) continue
            val dr = zr[a] / (m[a] * m[a]); val di = -zi[a] / (m[a] * m[a])   // 1 / z[a]
            val r = DoubleArray(L); val q = DoubleArray(L)
            for (l in 0 until L) { r[l] = zr[a + l] * dr - zi[a + l] * di; q[l] = zr[a + l] * di + zi[a + l] * dr }
            pr.add(r); pi.add(q)
        }
        if (perPing != null) for (i in pr.indices) perPing.add(Profile(pr[i], pi[i]))
        require(pr.size >= count * 8 / 10) { "too few pings found" }
        fun average(from: Int, to: Int, blocks: List<Profile> = emptyList()) = Profile(
            DoubleArray(L) { l -> trimmed(DoubleArray(to - from) { pr[from + it][l] }) },
            DoubleArray(L) { l -> trimmed(DoubleArray(to - from) { pi[from + it][l] }) }, blocks)
        val count = pr.size
        var start = 0
        val parts = List(4) { i ->                  // four time blocks, sized like numpy array_split
            val size = count / 4 + if (i < count % 4) 1 else 0
            average(start, start + size).also { start += size }
        }
        val quiet = median(m.copyOfRange(0, min(4000, len))) / mx
        return average(0, count, parts).let { Profile(it.re, it.im, parts, quiet) }
    }

    /** Call with 5 or more profiles recorded with nothing within 3 m. */
    fun calibrate(p: List<Profile>): Calibration {
        require(p.size >= 5) { "need at least 5 open-space captures" }
        val rr = DoubleArray(L) { l -> median(DoubleArray(p.size) { p[it].re[l] }) }
        val ri = DoubleArray(L) { l -> median(DoubleArray(p.size) { p[it].im[l] }) }
        val rms = DoubleArray(L) { l ->
            var s = 0.0; for (q in p) s += (q.re[l] - rr[l]).pow(2) + (q.im[l] - ri[l]).pow(2)
            sqrt(s / p.size * p.size / (p.size - 1))
        }
        val sig = DoubleArray(L) { l ->            // moving average, width 31
            val a = max(0, l - 15); val b = min(L - 1, l + 15)
            max(rms.slice(a..b).average(), 1e-5)
        }
        return Calibration(rr, ri, floorTail(sig, rr, ri))
    }

    /** Adds the evidence of all bands at each distance instead of voting on separate peaks.
     *  Returns distance in cm, or null. Same as combined() in sonar_core.py. */
    fun best(p: List<Profile>, c: List<Calibration>, k: Double = 6.0, support: Double = 3.0, w: Int = 6): Pair<Double, Double> {
        val s = p.indices.map { b -> DoubleArray(L) { l ->
            hypot(p[b].re[l] - c[b].refRe[l], p[b].im[l] - c[b].refIm[l]) / c[b].sigma[l] } }
        val wide = s.map { v -> DoubleArray(L) { l ->
            var m = 0.0; for (i in max(0, l - w)..min(L - 1, l + w)) m = max(m, v[i]); m } }
        val mean = DoubleArray(L) { l ->
            if (l < NEAR || wide.count { it[l] >= support } < 2) 0.0
            else wide.sumOf { min(it[l], 4 * k) } / wide.size
        }
        val peak = mean.max()
        if (peak <= 0) return 0.0 to 0.0
        val top = mean.indexOfFirst { it >= 0.9 * peak }
        var bi = max(top - w, NEAR); var bv = -1.0
        var end = top
        while (end + 1 < L && mean[end + 1] >= 0.9 * peak) end++
        for (l in bi..min(end + w, L - 1)) {
            var v = 0.0; for (x in s) v += x[l]
            if (v > bv) { bv = v; bi = l }
        }
        return bi * CM to peak
    }

    /** Distances that light up with nothing there. Use open runs NOT used to calibrate. */
    fun vetoList(openRuns: List<List<Profile>>, c: List<Calibration>): List<Double> =
        openRuns.map { best(it, c) }.filter { it.second >= 4.0 }.map { it.first }

    /** state is "confirmed", "possible" or "nothing". A confirmed object must stay in place
     *  in 3 of 4 time blocks. moving = something changed during the capture. */
    fun decide(p: List<Profile>, c: List<Calibration>, veto: List<Double>): Result {
        val moving = p.indices.any { b -> p[b].blocks.any { q ->
            (FIRST until L).any { l -> hypot(q.re[l] - p[b].re[l], q.im[l] - p[b].im[l]) / c[b].sigma[l] > 12 } } }
        val (cm, score) = best(p, c)
        if (score < 4.0) return Result("nothing", null, moving)
        val steady = (0 until 4).count { i ->
            val (v, sc) = best(p.map { it.blocks[i] }, c, support = 1.5)
            sc >= 3.0 && abs(v - cm) <= 10
        } >= 3
        val sure = score >= 6.0 && steady && veto.none { abs(cm - it) <= 10 }
        return Result(if (sure) "confirmed" else "possible", cm, moving)
    }

    /** Reference from 8 or more different views: the median ignores echoes that are not in most of them. */
    fun selfCalibrate(p: List<Profile>): Calibration {
        val rr = DoubleArray(L) { l -> median(DoubleArray(p.size) { p[it].re[l] }) }
        val ri = DoubleArray(L) { l -> median(DoubleArray(p.size) { p[it].im[l] }) }
        val dev = DoubleArray(L) { l -> 1.5 * median(DoubleArray(p.size) { hypot(p[it].re[l] - rr[l], p[it].im[l] - ri[l]) }) }
        val sig = DoubleArray(L) { l -> max(dev.slice(max(0, l - 15)..min(L - 1, l + 15)).average(), 1e-4) }
        return Calibration(rr, ri, floorTail(sig, rr, ri))
    }

    fun detect(p: Profile, c: Calibration, k: Double = 8.0): Hit? {
        var bi = FIRST; var bs = 0.0
        for (l in FIRST until L) {
            val s = hypot(p.re[l] - c.refRe[l], p.im[l] - c.refIm[l]) / c.sigma[l]
            if (s > bs) { bs = s; bi = l }
        }
        return if (bs >= k) Hit(bi * CM, bs) else null
    }
}
