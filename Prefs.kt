package com.fnmapper

import android.content.Context
import android.graphics.PointF

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    fun getInt(c: Context, k: String, d: Int): Int = sp(c).getInt(k, d)
    fun setInt(c: Context, k: String, v: Int) { sp(c).edit().putInt(k, v).apply() }

    fun defaults(): MutableMap<String, PointF> = mutableMapOf(
        "JOY" to PointF(0.16f, 0.68f),
        "CAM" to PointF(0.72f, 0.45f),
        "M1" to PointF(0.88f, 0.62f),
        "M2" to PointF(0.78f, 0.80f),
        "K62" to PointF(0.92f, 0.82f)
    )

    fun loadBindings(c: Context): MutableMap<String, PointF> {
        val s = sp(c).getString("bind", null) ?: return defaults()
        val m = mutableMapOf<String, PointF>()
        for (part in s.split(";")) {
            val p = part.split(":")
            if (p.size == 3) {
                val x = p[1].toFloatOrNull()
                val y = p[2].toFloatOrNull()
                if (x != null && y != null) m[p[0]] = PointF(x, y)
            }
        }
        val d = defaults()
        if (!m.containsKey("JOY")) m["JOY"] = d["JOY"]!!
        if (!m.containsKey("CAM")) m["CAM"] = d["CAM"]!!
        return m
    }

    fun saveBindings(c: Context, m: Map<String, PointF>) {
        val s = m.entries.joinToString(";") { "${it.key}:${it.value.x}:${it.value.y}" }
        sp(c).edit().putString("bind", s).apply()
    }
}
