package whalesense

object EchoInput {
    const val MODEL_LAG = 15
    // Yeapps code: retain the model input transform and reject invalid capture values.
    fun normalize(envelope: FloatArray, direct: Float): FloatArray {
        if (!direct.isFinite() || direct <= 0f) return FloatArray(envelope.size)
        return FloatArray(envelope.size) {
            val value = envelope[it]
            if (!value.isFinite() || value < 0f) 0f
            else ((kotlin.math.log10(value.toDouble() / direct + 1e-4) + 4.0) / 4.0).toFloat()
        }
    }
    fun modelRange(index: Float): Float =
        ((Cfg.MIN_K + index + MODEL_LAG) * Cfg.C / Cfg.SR / 2.0).toFloat()
}
