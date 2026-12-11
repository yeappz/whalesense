package whalesense

import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.ceil

// Yeapps code: retain repeatedly observed ranges; never insert an expected target distance.
class EchoRangeTracker {
    private data class Sample(val time: Long, val ranges: FloatArray)
    private val history = ArrayDeque<Sample>()
    fun reset() { history.clear() }
    fun update(ranges: FloatArray, now: Long): FloatArray {
        if (history.isNotEmpty() && now <= history.last.time) reset()
        while (history.isNotEmpty() && now-history.first.time > 800) history.removeFirst()
        val current=ranges.filter {it.isFinite() && it in 0.25f..3.1f}.toFloatArray()
        history.addLast(Sample(now,current))
        while(history.size>32) history.removeFirst()
        val result=ArrayList<Float>()
        for (candidate in current) {
            val matches=ArrayList<Float>()
            var first=now
            for (sample in history) {
                val match=sample.ranges.minByOrNull {abs(it-candidate)}
                if(match!=null && abs(match-candidate)<=0.08f) {
                    matches.add(match); first=minOf(first,sample.time)
                }
            }
            if(matches.size<3 || matches.size<ceil(history.size*0.7).toInt() || now-first<350) continue
            matches.sort()
            val median=matches[matches.size/2]
            if(result.all {abs(it-median)>0.04f}) result.add(median)
        }
        return result.sorted().toFloatArray()
    }
}
