package whalesense

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.min

class CompassView(ctx: Context) : View(ctx) {
    @Volatile private var heading = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    fun set(h: Float) { heading = h; postInvalidate() }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f - 26f
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = 0x66FFFFFF
        c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.FILL; p.textSize = 28f; p.textAlign = Paint.Align.CENTER; p.color = 0xFFAAB4C0.toInt()
        c.drawText("N", cx, cy - r - 8f, p)
        c.drawText("S", cx, cy + r + 24f, p)
        c.drawText("E", cx + r + 16f, cy + 9f, p)
        c.drawText("W", cx - r - 16f, cy + 9f, p)
        c.save(); c.rotate(heading, cx, cy)
        val up = Path().apply { moveTo(cx, cy - r * 0.85f); lineTo(cx - 12f, cy); lineTo(cx + 12f, cy); close() }
        p.color = 0xFFD85A30.toInt(); c.drawPath(up, p)
        val dn = Path().apply { moveTo(cx, cy + r * 0.85f); lineTo(cx - 12f, cy); lineTo(cx + 12f, cy); close() }
        p.color = 0x66FFFFFF; c.drawPath(dn, p)
        c.restore()
    }
}

class MiniMapView(ctx: Context) : View(ctx) {
    @Volatile private var echoes = FloatArray(0)
    fun setEchoes(r: FloatArray) { echoes = r; postInvalidate() }
    private var pts = FloatArray(0)
    private var trail = FloatArray(0)
    private var cx = 0f
    private var cz = 0f
    private var heading = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    /** pts and trail use 4 floats per point in GL axes (x, up, -north, value). */
    fun set(pts: FloatArray, trail: FloatArray, x: Float, z: Float, heading: Float) {
        this.pts = pts; this.trail = trail; cx = x; cz = z; this.heading = heading; postInvalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val s = w / 9.5f
        val ox = w / 2f
        val oy = h * 0.72f
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = 0x44FFFFFF
        for (m in 1..3) c.drawCircle(ox, oy, m * s, p)
        p.color = 0xAA378ADD.toInt(); p.strokeWidth = 2f
        p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(8f, 8f), 0f)
        for (r in echoes) if (r.isFinite() && r > 0f) c.drawCircle(ox, oy, r * s, p)
        p.pathEffect = null
        p.style = Paint.Style.FILL; p.textSize = 24f; p.textAlign = Paint.Align.LEFT; p.color = 0xFF7F8A96.toInt()
        for (m in 1..3) c.drawText("$m m", ox + m * s + 4f, oy - 4f, p)
        var i = 0
        while (i < pts.size) {
            val sx = ox + (pts[i] - cx) * s
            val sy = oy + (pts[i + 2] - cz) * s
            if (sx in 0f..w && sy in 0f..h) {
                val v = pts[i + 3]
                p.color = if (v > 0.5f) 0xFFD85A30.toInt() else 0xFF378ADD.toInt()
                c.drawCircle(sx, sy, 3f, p)
            }
            i += 4
        }
        if (trail.size >= 8) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = 0xFFFFFFFF.toInt()
            val path = Path()
            var k = 0
            while (k < trail.size) {
                val sx = ox + (trail[k] - cx) * s
                val sy = oy + (trail[k + 2] - cz) * s
                if (k == 0) path.moveTo(sx, sy) else path.lineTo(sx, sy)
                k += 4
            }
            c.drawPath(path, p)
        }
        c.save(); c.rotate(heading, ox, oy)
        val a = Path().apply { moveTo(ox, oy - 22f); lineTo(ox - 14f, oy + 12f); lineTo(ox + 14f, oy + 12f); close() }
        p.style = Paint.Style.FILL; p.color = 0xFF378ADD.toInt(); c.drawPath(a, p)
        c.restore()
    }
}
