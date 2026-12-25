package com.whalesense.app

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

class Wall(val x: Float, val y: Float, val heading: Float, val metres: Float)

/** Top-down map: walking path, you, and each confirmed echo as a ring around the measurement position. */
class MapView(ctx: Context, private val motion: Motion) : View(ctx) {
    val walls = ArrayList<Wall>()
    val path = ArrayList<PointF>().apply { add(PointF(0f, 0f)) }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    /** Text version of the map, for screen readers and the list under it. */
    fun summary(): String = if (walls.isEmpty()) "No ranges mapped yet." else
        walls.takeLast(5).reversed().joinToString("\n") {
            "Echo %.1f metres, phone heading %d degrees".format(it.metres, ((it.heading.roundToInt() % 360) + 360) % 360) }

    fun reset() { walls.clear(); path.clear(); path.add(PointF(0f, 0f)); invalidate() }

    override fun onDraw(c: Canvas) {
        p.style = Paint.Style.FILL; p.color = 0xFF151C33.toInt()
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 24 * d, 24 * d, p)
        val reach = max(3.5f, path.maxOf { max(abs(it.x - motion.x), abs(it.y - motion.y)) } + 1f)
        val s = min(width, height) / (2 * reach)                       // pixels per metre
        fun px(x: Float) = width / 2f + (x - motion.x) * s
        fun py(y: Float) = height / 2f - (y - motion.y) * s
        p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = 0xFF6B769B.toInt()
        for (r in 1..3) c.drawCircle(width / 2f, height / 2f, r * s, p)
        p.color = 0xFF8B95B0.toInt(); p.strokeWidth = 2 * d
        for (i in 1 until path.size) c.drawLine(px(path[i-1].x), py(path[i-1].y), px(path[i].x), py(path[i].y), p)
        p.color = 0xFFFBBF24.toInt(); p.strokeWidth = 6 * d; p.strokeCap = Paint.Cap.ROUND
        for (w in walls) {
            val r = w.metres * s
            c.drawCircle(px(w.x), py(w.y), r, p)
            val a = 0.0                 // text label: not colour alone
            p.style = Paint.Style.FILL; p.color = -1; p.textSize = 14 * sp; p.textAlign = Paint.Align.CENTER
            c.drawText("%.1f m".format(w.metres), px(w.x) + (r * sin(a)).toFloat(), py(w.y) - (r * cos(a)).toFloat() - 8 * d, p)
            p.style = Paint.Style.STROKE; p.color = 0xFFFBBF24.toInt(); p.textAlign = Paint.Align.LEFT
        }
        val h = Math.toRadians(motion.heading.toDouble())
        p.color = 0xFF2DD4BF.toInt(); p.strokeWidth = 4 * d
        if (motion.hasHeading) c.drawLine(width / 2f, height / 2f, width / 2f + (s * sin(h)).toFloat(), height / 2f - (s * cos(h)).toFloat(), p)
        p.style = Paint.Style.FILL; c.drawCircle(width / 2f, height / 2f, 7 * d, p)
        p.color = 0xFFB6BFD8.toInt(); p.textSize = 13 * sp
        c.drawText("rings: 1 m, 2 m, 3 m · steps ${motion.steps}", 16 * d, height - 14 * d, p)
    }
}
