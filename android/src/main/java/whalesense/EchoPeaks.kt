package whalesense

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Yeapps code: a model score must coincide with measured correlation evidence.
object EchoPeaks {
    fun bins(scores: FloatArray, envelope: FloatArray): FloatArray {
        if (scores.size != envelope.size || scores.size < 3) return FloatArray(0)
        val sorted = envelope.sortedArray()
        val median = sorted[sorted.size/2]
        val deviations = FloatArray(envelope.size) { abs(envelope[it]-median) }.sortedArray()
        val threshold = max(median + 4f*1.4826f*deviations[deviations.size/2], 1e-7f)
        val candidates = (1 until scores.lastIndex).filter {
            scores[it].isFinite() && scores[it] > 0.5f && scores[it] >= scores[it-1] && scores[it] > scores[it+1]
        }.sortedByDescending { scores[it] }
        val picked = ArrayList<Float>()
        for (candidate in candidates) {
            if (picked.size >= 4) break
            var peak = -1
            for (i in max(1,candidate-6)..min(envelope.lastIndex-1,candidate+6)) {
                val value=envelope[i]
                if (value.isFinite() && value > threshold && value >= envelope[i-1] && value > envelope[i+1] &&
                    (peak < 0 || value > envelope[peak])) peak=i
            }
            if (peak < 0) continue
            val a=envelope[peak-1]; val b=envelope[peak]; val c=envelope[peak+1]
            val denominator=a-2*b+c
            val fraction=if(abs(denominator)>1e-9f) (0.5f*(a-c)/denominator).coerceIn(-0.5f,0.5f) else 0f
            val bin=peak+fraction
            if(picked.all {abs(it-bin)>=12}) picked.add(bin)
        }
        return picked.toFloatArray()
    }
}
