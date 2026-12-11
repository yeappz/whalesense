// Yeapps code
package whalesense

import com.whalesense.EchoNet022

object EchoInput {
    fun leakageTemplate(chirp: FloatArray): FloatArray {
        val energy = chirp.fold(0f) { sum, sample -> sum + sample * sample }
        return FloatArray(EchoNet022.BINS) { bin ->
            val lag = EchoNet022.FIRST_BIN + bin
            var correlation = 0f
            for (i in lag until chirp.size) correlation += chirp[i] * chirp[i - lag]
            correlation / energy
        }
    }

    fun subtractLeakage(correlation: FloatArray, directIndex: Int, leakage: FloatArray): FloatArray {
        val direct = correlation[directIndex]
        return FloatArray(EchoNet022.BINS) { bin ->
            val response = correlation[directIndex + EchoNet022.FIRST_BIN + bin]
            kotlin.math.abs(response - direct * leakage[bin])
        }
    }
}
