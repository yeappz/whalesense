package whalesense

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.sqrt

class Pose(
    val x: Float, val y: Float, val z: Float,
    val fx: Float, val fy: Float, val fz: Float,
    val still: Boolean, val stairs: Boolean, val steps: Int, val baro: Boolean
)

class Motion(ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rot = FloatArray(9)
    private val gravity = FloatArray(3)
    private var gravityReady = false
    private var rawAccel = false
    private var orientationReady = false
    private var lastNs = 0L
    private var quietNs = 0L
    private var movingNs = 0L
    private val velocity = FloatArray(3)

    @Volatile private var fx = 0f
    @Volatile private var fy = 1f
    @Volatile private var fz = 0f
    @Volatile private var x = 0f
    @Volatile private var y = 0f
    @Volatile private var z = 0f
    @Volatile private var steps = 0
    @Volatile private var still = true
    @Volatile private var stairs = false
    @Volatile private var baro = false

    private var tx = 0f
    private var ty = 0f
    private var hx = 0f
    private var hy = 1f
    private var s = 0f
    private var a1 = 0f
    private var a2 = 0f
    private var lastStepNs = 0L
    private val win = FloatArray(25)
    private var wi = 0
    private var alt0 = Float.NaN
    private var altLp = 0f
    private val zHist = ArrayDeque<Pair<Long, Float>>()

    fun start() {
        val rv = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        val linear = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        rawAccel = linear == null
        lastNs = 0L; quietNs = 0L; movingNs = 0L; velocity.fill(0f)
        gravityReady = false; orientationReady = false
        listOf(rv, linear ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), sm.getDefaultSensor(Sensor.TYPE_PRESSURE))
            .forEach { if (it != null) sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() = sm.unregisterListener(this)

    fun reset() {
        x = 0f; y = 0f; z = 0f; tx = 0f; ty = 0f; steps = 0
        alt0 = Float.NaN; zHist.clear()
        velocity.fill(0f); lastNs = 0L; movingNs = 0L; quietNs = 0L; gravityReady = false
    }

    fun pose() = Pose(x, y, z, fx, fy, fz, still, stairs, steps, baro)

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR -> {
                val v = if (e.values.size > 4) e.values.copyOf(4) else e.values
                SensorManager.getRotationMatrixFromVector(rot, v)
                fx = rot[1]; fy = rot[4]; fz = rot[7]   // phone top edge direction in world frame
                orientationReady = true
            }
            Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_ACCELEROMETER -> onAccel(e)
            Sensor.TYPE_PRESSURE -> {
                val alt = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, e.values[0])
                if (alt0.isNaN()) { alt0 = alt; altLp = alt }
                altLp = altLp * 0.9f + alt * 0.1f
                z = altLp - alt0
                baro = true
                val now = e.timestamp
                zHist.addLast(now to z)
                while (zHist.isNotEmpty() && now - zHist.first().first > 3_000_000_000L) zHist.removeFirst()
                stairs = zHist.isNotEmpty() && abs(z - zHist.first().second) > 0.25f
            }
        }
    }

    private fun onAccel(e: SensorEvent) {
        val now = e.timestamp
        val dt = if (lastNs == 0L) 0f else ((now - lastNs) / 1e9f).coerceIn(0f, 0.05f)
        lastNs = now
        if (!orientationReady) return
        val local = FloatArray(3)
        if (!gravityReady) { for (i in 0..2) gravity[i] = e.values[i]; gravityReady = true }
        for (i in 0..2) {
            if (rawAccel) {
                gravity[i] += 0.025f * (e.values[i] - gravity[i])
                local[i] = e.values[i] - gravity[i]
            } else local[i] = e.values[i]
        }
        val a = sqrt(local.sumOf { (it * it).toDouble() }.toFloat())
        if (a < 0.15f) { if (quietNs == 0L) quietNs = now } else quietNs = 0L
        still = quietNs != 0L && now - quietNs > 350_000_000L
        if (still) { velocity.fill(0f); movingNs = 0L; return }
        if (movingNs == 0L) movingNs = now
        // Yeapps code: long motion uses approximate steps instead of unbounded integration.
        val longMotion = now - movingNs > 2_500_000_000L
        val world = FloatArray(3)
        for (i in 0..2) world[i] = rot[i * 3] * local[0] + rot[i * 3 + 1] * local[1] + rot[i * 3 + 2] * local[2]
        for (i in 0..2) velocity[i] = (velocity[i] + world[i] * dt).coerceIn(-1f, 1f)
        if (!longMotion) {
            x += velocity[0] * dt; y += velocity[1] * dt
            if (!baro) z += velocity[2] * dt
        } else velocity.fill(0f)
        s = 0.6f * s + 0.4f * a
        if (a1 > 1.0f && a1 >= a2 && a1 > s && now - lastStepNs > 280_000_000L) {
            lastStepNs = now
            steps++
            val hn = sqrt(fx * fx + fy * fy)
            if (hn > 0.2f) { hx = fx / hn; hy = fy / hn }
            if (longMotion) { x += hx * Cfg.STEP_M; y += hy * Cfg.STEP_M }
        }
        a2 = a1; a1 = s

        win[wi] = s; wi = (wi + 1) % win.size
        var m = 0f; for (v in win) m += v; m /= win.size
        var vr = 0f; for (v in win) vr += (v - m) * (v - m); vr /= win.size
    }
}
