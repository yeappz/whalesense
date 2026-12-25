package com.whalesense.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.*

/** What a spot "looks like": echo shape, magnetic strength, and hour of day. */
class Print(val mag: Double, val sound: DoubleArray, val hour: Int)
class Place(val name: String, val prints: MutableList<Print>, val walls: MutableList<FloatArray>)

class Places(ctx: Context) {
    private val file = File(ctx.filesDir, "places.json")
    val all = ArrayList<Place>()

    init {
        if (file.exists()) try {
            val a = JSONArray(file.readText())
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i); val pr = o.getJSONArray("prints"); val wa = o.getJSONArray("walls")
                all.add(Place(o.getString("name"), MutableList(pr.length()) { k ->
                    val p = pr.getJSONObject(k); val s = p.getJSONArray("sound")
                    Print(p.getDouble("mag"), DoubleArray(s.length()) { s.getDouble(it) }, p.optInt("hour", -1))
                }, MutableList(wa.length()) { k -> val w = wa.getJSONArray(k); FloatArray(4) { w.getDouble(it).toFloat() } }))
            }
        } catch (e: Exception) { all.clear() }
    }

    fun save() {
        val a = JSONArray()
        for (pl in all) a.put(JSONObject().put("name", pl.name)
            .put("prints", JSONArray(pl.prints.map { p -> JSONObject().put("mag", p.mag).put("hour", p.hour)
                .put("sound", JSONArray(p.sound.toList())) }))
            .put("walls", JSONArray(pl.walls.map { w -> JSONArray(w.map { it.toDouble() }) })))
        file.writeText(a.toString())
    }

    private fun similar(a: Print, b: Print): Double {
        val ma = a.sound.average(); val mb = b.sound.average()
        var ab = 0.0; var aa = 0.0; var bb = 0.0
        for (i in a.sound.indices) { val x = a.sound[i] - ma; val y = b.sound[i] - mb; ab += x * y; aa += x * x; bb += y * y }
        val sound = max(0.0, ab / sqrt(aa * bb + 1e-12))
        val mag = max(0.0, 1 - abs(a.mag - b.mag) / 15)
        return 0.75 * sound + 0.25 * mag
    }

    private fun score(p: Print, pl: Place): Double {
        val near = pl.prints
        val core = near.maxOfOrNull { similar(p, it) } ?: return 0.0
        if (core < 0.65) return core
        val usualHour = near.count { it.hour >= 0 && min(abs(it.hour - p.hour), 24 - abs(it.hour - p.hour)) <= 1 }
        return core + 0.06 * usualHour / near.size
    }

    /** The saved place that matches clearly better than the others, or null. */
    fun match(p: Print): Place? {
        val ranked = all.map { it to score(p, it) }.sortedByDescending { it.second }
        val top = ranked.firstOrNull() ?: return null
        val next = ranked.getOrNull(1)?.second ?: 0.0
        return if (top.second >= 0.75 && top.second - next >= 0.08) top.first else null
    }
}
