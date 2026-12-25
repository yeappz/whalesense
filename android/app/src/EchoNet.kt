package com.whalesense.data

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.roundToInt

// Yeapps Code. One CPU session serves all foreground scan modes.
internal object EchoNet {
    const val ASSET = "EchoNet-WS98.onnx"
    private const val HASH = "8e5535e871683c4d8d8d1c5768d045f8eaaed9b28ecbc303783f86285a4fa353"
    private const val BINS = 781
    private const val FIRST = 60
    private const val THRESHOLD = 0.5f
    private val shape = longArrayOf(1, 2, BINS.toLong())
    private var session: OrtSession? = null
    private var environment: OrtEnvironment? = null
    @Volatile var status = "EchoNet WS98 · Idle"
        private set
    class Unavailable(cause: Throwable) : Exception("EchoNet unavailable. Check the app build.", cause)

    private fun requireShape(info: TensorInfo, expected: LongArray) {
        check(info.type == OnnxJavaType.FLOAT && info.shape.contentEquals(expected))
    }

    @Synchronized fun prepare(load: () -> ByteArray) {
        if (session != null) return
        try {
            val model = load()
            val digest = MessageDigest.getInstance("SHA-256").digest(model)
            check(digest.indices.all { (digest[it].toInt() and 255) == HASH.substring(2*it, 2*it+2).toInt(16) })
            val env = OrtEnvironment.getEnvironment()
            val candidate = OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(2)
                options.setInterOpNumThreads(1)
                env.createSession(model, options)
            }
            try {
                check(candidate.inputNames == setOf("env") && candidate.outputNames == setOf("prob"))
                requireShape(candidate.inputInfo.getValue("env").info as TensorInfo, shape)
                requireShape(candidate.outputInfo.getValue("prob").info as TensorInfo, longArrayOf(1,781))
                environment = env
                session = candidate
                status = "EchoNet WS98 · Ready"
            } catch (e: Exception) {
                candidate.close()
                throw e
            }
        } catch (e: LinkageError) {
            status = "EchoNet unavailable"
            throw Unavailable(e)
        } catch (e: Exception) {
            status = "EchoNet unavailable"
            throw Unavailable(e)
        }
    }

    private fun encode(x: Double): Float {
        require(x.isFinite() && x >= 0)
        return ((log10((x.toFloat() + 1e-4f).toDouble()) + 4.0) * 0.25).toFloat()
    }

    internal fun features(p: Profile, c: Calibration, out: FloatArray) {
        for (i in 0 until BINS) {
            val lag = i + FIRST
            val re = p.re[lag]
            val im = p.im[lag]
            out[i] = encode(hypot(re, im))
            out[i + BINS] = encode(hypot(re - c.refRe[lag], im - c.refIm[lag]))
        }
    }

    internal fun predict(input: FloatArray): FloatArray {
        require(input.size == 2*BINS && input.all { it.isFinite() })
        val env = checkNotNull(environment)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { data ->
            checkNotNull(session).run(mapOf("env" to data)).use { result ->
                val scores = (result[0].value as Array<*>).single() as FloatArray
                check(scores.size == BINS && scores.all { it in 0f..1f })
                return scores
            }
        }
    }

    private fun widest(values: FloatArray, center: Int, radius: Int): Float {
        var maximum = 0f
        for (i in maxOf(0, center-radius)..minOf(BINS-1, center+radius))
            maximum = maxOf(maximum, values[i])
        return maximum
    }

    // At each lag two bands must agree in the full profile and three of four time blocks.
    internal fun support(scores: Array<FloatArray>, lagIndex: Int): Float {
        require(scores.size == 15 && lagIndex in 0 until BINS)
        val row = Array(5) { FloatArray(BINS) }
        for (t in 0..4) for (i in maxOf(0, lagIndex-24)..minOf(BINS-1, lagIndex+24)) {
            val a = widest(scores[3*t], i, 6)
            val b = widest(scores[3*t+1], i, 6)
            val c = widest(scores[3*t+2], i, 6)
            row[t][i] = maxOf(minOf(a,b), minOf(a,c), minOf(b,c))
        }
        var best = 0f
        val temporal = FloatArray(4)
        for (i in maxOf(0, lagIndex-15)..minOf(BINS-1, lagIndex+15)) {
            for (t in 0..3) temporal[t] = widest(row[t+1], i, 9)
            temporal.sort()
            best = maxOf(best, minOf(row[0][i], temporal[1]))
        }
        return best
    }

    @Synchronized fun evaluate(p: List<Profile>, c: List<Calibration>, veto: List<Double>): Result {
        val measured = WhaleCalibrator.decide(p,c,veto)
        try {
            require(p.size == 3 && c.size == 3 && p.all { it.blocks.size == 4 })
            val input = FloatArray(2*BINS)
            val scores = Array(15) { index ->
                val band = index % 3
                val row = index / 3
                val current = if (row == 0) p[band] else p[band].blocks[row-1]
                features(current, c[band], input)
                predict(input)
            }
            val cm = measured.distanceCm
            val evidence = if (cm == null) 0f else support(scores, (cm/WhaleCalibrator.CM).roundToInt()-FIRST)
            val accepted = cm != null && measured.state == "confirmed" &&
                veto.none { abs(it-cm) <= 10 } && evidence >= THRESHOLD
            status = if (accepted) "EchoNet WS98 · Supported" else "EchoNet WS98 · Unconfirmed"
            return if (accepted) measured else Result("nothing", null, measured.moving)
        } catch (e: LinkageError) {
            status = "EchoNet unavailable"
            throw Unavailable(e)
        } catch (e: Exception) {
            status = "EchoNet unavailable"
            throw Unavailable(e)
        }
    }
}
