package com.whalesense.app

import android.content.Context
import android.hardware.*
import kotlin.math.*

/** Accelerometer: stillness and steps. Rotation vector: heading. Position is dead reckoning, so it drifts. */
class Motion(ctx: Context, private val onStep: () -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)          // compass-based heading
        ?: sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val compass = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    @Volatile var magnetic = 0.0; private set
    @Volatile var heading = 0f; private set          // degrees, clockwise from start
    @Volatile var x = 0f; private set                // metres
    @Volatile var y = 0f; private set
    @Volatile var steps = 0; private set
    @Volatile private var lastMove = 0L
    private var gravity = 9.81f
    private var smooth = 0f
    private var lastStep = 0L
    private var armed = true
    private val stepTimes = java.util.ArrayDeque<Long>()

    /** Walking pace in m/s from the steps of the last 3 seconds. */
    @Synchronized fun pace(): Double {
        val now = System.currentTimeMillis()
        while (stepTimes.isNotEmpty() && now - stepTimes.peekFirst() > 3000) stepTimes.removeFirst()
        return stepTimes.size * 0.65 / 3
    }
    @Synchronized private fun noteStep(t: Long) { stepTimes.addLast(t) }

    private val gravityVector=FloatArray(3)
    private val fieldVector=FloatArray(3)
    private val matrix=FloatArray(9)
    private val attitude=FloatArray(3)
    private var gravitySet=false
    private var fieldSet=false
    val hasHeading get()=rot!=null || (acc!=null && compass!=null)
    private fun orientation(){
        SensorManager.getOrientation(matrix,attitude)
        heading=Math.toDegrees(attitude[0].toDouble()).toFloat()
    }
    val hasAccelerometer get() = acc != null
    val still get() = System.currentTimeMillis() - lastMove > 800

    fun start() { listOfNotNull(acc, rot, compass).forEach { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } }
    fun stop() = sm.unregisterListener(this)
    fun reset() { x = 0f; y = 0f; steps = 0 }
    fun movedSince(t: Long) = lastMove > t

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
            if(rot==null && acc!=null){
                for(j in 0..2)fieldVector[j]=if(fieldSet)fieldVector[j]*.84f+e.values[j]*.16f else e.values[j]
                fieldSet=true
                if(gravitySet && SensorManager.getRotationMatrix(matrix,null,gravityVector,fieldVector))orientation()
            }
            magnetic = sqrt((e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]).toDouble())
            return
        }
        if (e.sensor.type != Sensor.TYPE_ACCELEROMETER) {
            SensorManager.getRotationMatrixFromVector(matrix,e.values)
            orientation()
            return
        }
        if(rot==null && compass!=null){
            for(j in 0..2)gravityVector[j]=if(gravitySet)gravityVector[j]*.9f+e.values[j]*.1f else e.values[j]
            gravitySet=true
        }
        val m = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
        gravity += 0.02f * (m - gravity)
        smooth += 0.3f * (m - gravity - smooth)
        val now = System.currentTimeMillis()
        if (abs(m - gravity) > 0.5f) lastMove = now        // micro-movement
        if (armed && smooth > 1.2f && now - lastStep > 350) {
            armed = false; lastStep = now; steps++; noteStep(now)
            val h = Math.toRadians(heading.toDouble())
            x += (0.65 * sin(h)).toFloat(); y += (0.65 * cos(h)).toFloat()   // 65 cm per step
            onStep()
        } else if (smooth < 0.3f) armed = true
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
