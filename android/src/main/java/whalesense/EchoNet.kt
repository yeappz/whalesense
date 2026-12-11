package whalesense

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Learned echo detector that runs fully on the phone (no network).
 * Loads assets/echonet022.onnx: input "env" [1,1,N], output "prob" [1,1,N] with echo probability per range bin.
 * If the file is missing the app silently keeps the classic detector.
 */
class EchoNet(ctx: Context) {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession =
        env.createSession(ctx.assets.open("echonet022.onnx").use { it.readBytes() }, OrtSession.SessionOptions())

    fun infer(x: FloatArray): FloatArray? = try {
        val fb = ByteBuffer.allocateDirect(x.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(x); position(0) }
        OnnxTensor.createTensor(env, fb, longArrayOf(1, 1, x.size.toLong())).use { t ->
            session.run(mapOf("env" to t)).use { res ->
                val o = (res.get(0) as OnnxTensor).floatBuffer
                FloatArray(o.remaining()).also { o.get(it) }
            }
        }
    } catch (e: Exception) {
        null
    }
}
