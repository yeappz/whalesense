package whalesense

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class VoxelMap {
    private val nx = 100
    private val ny = 100
    private val nz = 40
    private val ox = -10f
    private val oy = -10f
    private val oz = -4f
    private val c = Cfg.CELL
    private val v = ShortArray(nx * ny * nz)
    private var lx = Float.NaN
    private var ly = 0f
    private var lz = 0f

    @Synchronized
    fun clear() { v.fill(0); lx = Float.NaN }

    @Synchronized
    fun add(p: Pose, ranges: FloatArray) {
        if (ranges.isEmpty() || !p.x.isFinite() || !p.y.isFinite() || !p.z.isFinite()) return
        if (!lx.isNaN()) {
            val dx = p.x - lx; val dy = p.y - ly; val dz = p.z - lz
            if (sqrt(dx * dx + dy * dy + dz * dz) < Cfg.OBS_GAP_M) return
        }
        lx = p.x; ly = p.y; lz = p.z
        for (r in ranges.filter { it.isFinite() && it in 0.25f..3.1f }.distinct()) sphere(p, r)
    }

    private fun sphere(p: Pose, r: Float) {
        val tol = 0.12f
        val rr = r + tol
        val i0 = max(0, floor((p.x - rr - ox) / c).toInt())
        val i1 = min(nx - 1, floor((p.x + rr - ox) / c).toInt())
        val j0 = max(0, floor((p.y - rr - oy) / c).toInt())
        val j1 = min(ny - 1, floor((p.y + rr - oy) / c).toInt())
        val k0 = max(0, floor((p.z - rr - oz) / c).toInt())
        val k1 = min(nz - 1, floor((p.z + rr - oz) / c).toInt())
        for (k in k0..k1) {
            val dz = oz + (k + 0.5f) * c - p.z
            for (j in j0..j1) {
                val dy = oy + (j + 0.5f) * c - p.y
                for (i in i0..i1) {
                    val dx = ox + (i + 0.5f) * c - p.x
                    val d = sqrt(dx * dx + dy * dy + dz * dz)
                    if (abs(d - r) > tol || d < 1e-3f) continue
                    // Yeapps code: a mono return constrains range, not the phone's facing direction.
                    val idx = (k * ny + j) * nx + i
                    if (v[idx] < 255) v[idx]++
                }
            }
        }
    }

    /** Returns x,y,z,intensity per visible cell, already in GL axes (x, up, -north). */
    @Synchronized
    fun points(minVotes: Int = Cfg.VOTE_MIN): FloatArray {
        var n = 0
        for (a in v) if (a >= minVotes) n++
        val out = FloatArray(n * 4)
        var o = 0
        for (k in 0 until nz) for (j in 0 until ny) for (i in 0 until nx) {
            val a = v[(k * ny + j) * nx + i].toInt()
            if (a < minVotes) continue
            out[o++] = ox + (i + 0.5f) * c
            out[o++] = oz + (k + 0.5f) * c
            out[o++] = -(oy + (j + 0.5f) * c)
            out[o++] = min(1f, (a - minVotes + 1) / 10f)
        }
        return out
    }
}
