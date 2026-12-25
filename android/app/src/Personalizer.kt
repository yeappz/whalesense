package com.whalesense.data

import kotlin.math.*
import kotlin.random.Random

/** A small model trained on the phone, from this phone's own open-space captures.
 *  Negatives: the false peaks it really produces. Positives: its own direct pulse added
 *  back at random distances and strengths. It corrects the fixed detector, it does not replace it. */
class Personal(private val w: DoubleArray) {
    fun probability(f: DoubleArray): Double {
        var z = w[f.size]; for (i in f.indices) z += w[i] * f[i]
        return 1 / (1 + exp(-z))
    }
}

object Personalizer {
    private const val L = WhaleCalibrator.L
    private const val FIRST = WhaleCalibrator.FIRST

    private fun score(p: Profile, c: Calibration, l: Int): Double {
        var m = 0.0
        for (i in max(FIRST, l - 6)..min(L - 1, l + 6))
            m = max(m, hypot(p.re[i] - c.refRe[i], p.im[i] - c.refIm[i]) / c.sigma[i])
        return m
    }

    /** What the model sees about one candidate distance (bin l). */
    fun features(run: List<Profile>, c: List<Calibration>, l: Int): DoubleArray {
        val s = run.indices.map { min(score(run[it], c[it], l), 30.0) }.sortedDescending()
        val steady = (0 until 4).count { t -> run.indices.map { min(score(run[it].blocks[t], c[it], l), 30.0) }.average() >= 3 }
        return doubleArrayOf(s[0] / 10, s[1] / 10, s[2] / 10, steady / 4.0, l.toDouble() / L)
    }

    private fun peaks(run: List<Profile>, c: List<Calibration>, n: Int): List<Int> {
        val m = DoubleArray(L) { l -> if (l < WhaleCalibrator.NEAR) 0.0 else run.indices.sumOf { b ->
            hypot(run[b].re[l] - c[b].refRe[l], run[b].im[l] - c[b].refIm[l]) / c[b].sigma[l] } }
        val out = ArrayList<Int>()
        for (l in (WhaleCalibrator.NEAR until L).sortedByDescending { m[it] }) {
            if (out.none { abs(it - l) < 30 }) out.add(l)
            if (out.size == n) break
        }
        return out
    }

    /** Adds an artificial echo at bin l, shaped like this phone's own direct pulse. */
    private fun inject(run: List<Profile>, c: List<Calibration>, l: Int, strength: DoubleArray, phase: DoubleArray): List<Profile> =
        run.indices.map { b ->
            fun add(p: Profile, blocks: List<Profile>): Profile {
                val re = p.re.copyOf(); val im = p.im.copyOf()
                val a = strength[b] * c[b].sigma[l]
                for (m in -30..30) {
                    val i = l + m; if (i < 0 || i >= L) continue
                    val hr = c[b].refRe[abs(m)]; val hi = if (m < 0) -c[b].refIm[-m] else c[b].refIm[m]
                    re[i] += a * (hr * cos(phase[b]) - hi * sin(phase[b]))
                    im[i] += a * (hr * sin(phase[b]) + hi * cos(phase[b]))
                }
                return Profile(re, im, blocks)
            }
            add(run[b], run[b].blocks.map { add(it, emptyList()) })
        }

    /** openRuns = open-space captures that did NOT build the calibration. */
    fun train(openRuns: List<List<Profile>>, c: List<Calibration>): Personal {
        val rng = Random(7)
        val x = ArrayList<DoubleArray>(); val y = ArrayList<Double>()
        for (run in openRuns) for (l in peaks(run, c, 6)) { x.add(features(run, c, l)); y.add(0.0) }
        val negatives = x.size
        repeat(negatives * 2) {
            val l = rng.nextInt(WhaleCalibrator.NEAR + 10, L - 40)
            val strength = DoubleArray(c.size) { rng.nextDouble(4.0, 20.0) }
            val phase = DoubleArray(c.size) { rng.nextDouble(0.0, 2 * PI) }
            val run = inject(openRuns[rng.nextInt(openRuns.size)], c, l, strength, phase)
            x.add(features(run, c, l)); y.add(1.0)
        }
        val n = x[0].size
        val w = DoubleArray(n + 1)
        repeat(1500) {                                   // logistic regression, under a second
            val g = DoubleArray(n + 1)
            for (k in x.indices) {
                val e = Personal(w).probability(x[k]) - y[k]
                val cost = if (y[k] == 0.0) 2.0 else 1.0
                for (i in 0 until n) g[i] += cost * e * x[k][i]
                g[n] += cost * e
            }
            for (i in w.indices) w[i] -= 0.5 * (g[i] / x.size + 0.001 * w[i])
        }
        return Personal(w)
    }

    /** The fixed detector decides first; the personal model can only confirm or demote it. */
    fun judge(run: List<Profile>, c: List<Calibration>, veto: List<Double>, m: Personal, r: Result): Result {
        val cm = r.distanceCm ?: return r
        val l = (cm / WhaleCalibrator.CM).roundToInt()
        val f = features(run, c, l); val p = m.probability(f)
        val state = when {
            r.state == "confirmed" && p < 0.5 -> "possible"
            r.state == "possible" && p > 0.9 && f[3] >= 0.75 && veto.none { abs(cm - it) <= 10 } -> "confirmed"
            else -> r.state
        }
        return Result(state, cm, r.moving)
    }
}
