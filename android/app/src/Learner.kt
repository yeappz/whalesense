package com.whalesense.data

import java.io.File
import kotlin.math.*

/** Learns from the user's Yes/No answers, on the phone. It is used only when, on answers it
 *  has not trained on, it is right more often than the fixed detector. */
class Learner(private val file: File) {
    private class Example(val f: DoubleArray, val cm: Double, val real: Boolean, val fixed: Boolean)
    private val examples = ArrayList<Example>()
    private var w: DoubleArray? = null

    val answers get() = examples.size
    val active get() = w != null

    init {
        if (file.exists()) try {
            file.readLines().forEach { line ->
                val v = line.split(",")
                examples.add(Example(DoubleArray(v.size - 3) { v[it + 3].toDouble() }, v[0].toDouble(), v[1] == "1", v[2] == "1"))
            }
        } catch (e: Exception) { examples.clear() }
        fit()
    }

    fun add(f: DoubleArray, cm: Double, real: Boolean, fixedSaidWall: Boolean) {
        examples.add(Example(f.copyOf(), cm, real, fixedSaidWall))
        while (examples.size > 150) examples.removeAt(0)
        save(); fit()
    }

    fun clear() { examples.clear(); w = null; file.delete() }

    private fun save() = file.writeText(examples.joinToString("\n") {
        "${it.cm},${if (it.real) 1 else 0},${if (it.fixed) 1 else 0},${it.f.joinToString(",")}" })

    /** A distance answered "No" twice or more, and never "Yes", within 8 cm. */
    fun knownFalse(cm: Double): Boolean {
        val near = examples.filter { abs(it.cm - cm) <= 8 }
        return near.count { !it.real } >= 2 && near.none { it.real }
    }

    private fun prob(w: DoubleArray, f: DoubleArray): Double {
        var z = w[f.size]; for (i in f.indices) z += w[i] * f[i]
        return 1 / (1 + exp(-z))
    }

    private fun train(data: List<Example>): DoubleArray {
        val n = data[0].f.size; val v = DoubleArray(n + 1)
        val yes = data.count { it.real }; val no = data.size - yes
        repeat(400) {
            val g = DoubleArray(n + 1)
            for (x in data) {
                val e = (prob(v, x.f) - if (x.real) 1.0 else 0.0) * data.size / (2.0 * max(1, if (x.real) yes else no))
                for (i in 0 until n) g[i] += e * x.f[i]
                g[n] += e
            }
            for (i in v.indices) v[i] -= 0.8 * (g[i] / data.size + 0.01 * v[i])
        }
        return v
    }

    private fun fit() {
        w = null
        if (examples.count { it.real } < 5 || examples.count { !it.real } < 5) return
        var learned = 0; var fixed = 0
        for (k in examples.indices) {                       // leave one answer out
            val x = examples[k]
            if ((prob(train(examples.filterIndexed { i, _ -> i != k }), x.f) >= 0.5) == x.real) learned++
            if (x.fixed == x.real) fixed++
        }
        if (learned > fixed) w = train(examples)
    }

    fun adjust(r: Result, f: DoubleArray): Result {
        val cm = r.distanceCm ?: return r
        if (knownFalse(cm)) return Result("possible", cm, r.moving)
        val m = w ?: return r
        val p = prob(m, f)
        val state = when {
            r.state == "confirmed" && p < 0.35 -> "possible"
            r.state == "possible" && p > 0.85 && f[3] >= 0.75 -> "confirmed"
            else -> r.state
        }
        return Result(state, cm, r.moving)
    }
}
