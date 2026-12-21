package com.wtx.toolsgame.boost

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class HistoryEntry(val time: Long, val game: String, val text: String)

/** Riwayat hasil boost (30 terakhir). Hanya ringkasan hasil, bukan aktivitas gameplay. */
object History {
    private const val MAX = 30
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("wtx_history", Context.MODE_PRIVATE)

    @Synchronized
    fun add(ctx: Context, game: String, text: String) {
        val old = JSONArray(prefs(ctx).getString("list", "[]") ?: "[]")
        val n = JSONArray().put(JSONObject().put("t", System.currentTimeMillis()).put("g", game).put("x", text))
        for (i in 0 until minOf(old.length(), MAX - 1)) n.put(old.get(i))
        prefs(ctx).edit().putString("list", n.toString()).apply()
    }

    fun list(ctx: Context): List<HistoryEntry> {
        val a = JSONArray(prefs(ctx).getString("list", "[]") ?: "[]")
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            HistoryEntry(o.getLong("t"), o.getString("g"), o.getString("x"))
        }
    }

    fun clear(ctx: Context) { prefs(ctx).edit().remove("list").apply() }
}
