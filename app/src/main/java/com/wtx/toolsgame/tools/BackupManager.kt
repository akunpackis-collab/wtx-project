package com.wtx.toolsgame.tools

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Backup lokal konfigurasi (pengaturan, preferensi per game, daftar tools). Tidak berisi data gameplay. */
object BackupManager {
    private fun dir(ctx: Context) = File(ctx.filesDir, "backups").also { it.mkdirs() }

    fun backup(ctx: Context): File {
        val settings = ctx.getSharedPreferences("wtx_settings", Context.MODE_PRIVATE)
        val games = ctx.getSharedPreferences("wtx_game_profiles", Context.MODE_PRIVATE)
        val j = JSONObject()
            .put("format", 1)
            .put("settings", JSONObject(settings.all.filterValues { it is String || it is Boolean || it is Int || it is Long || it is Float }))
            .put("gameProfiles", JSONObject(games.all.filterValues { it is String || it is Boolean || it is Int || it is Long || it is Float }))
            .put("tools", ToolStore.exportState(ctx))
        val f = File(dir(ctx), "wtx-backup-${System.currentTimeMillis()}.json")
        f.writeText(j.toString(2))
        return f
    }

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** Memulihkan pengaturan dan status enable/disable tools. File modul harus diunduh ulang dari Tool Store. */
    fun restore(ctx: Context, file: File): Boolean = runCatching {
        val j = JSONObject(file.readText())
        require(j.getInt("format") == 1)
        fun put(name: String, o: JSONObject) {
            val e = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
            o.keys().forEach { k ->
                when (val v = o.get(k)) { // pertahankan tipe asli agar getBoolean/getInt tidak crash
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is Double -> e.putFloat(k, v.toFloat())
                    is String -> e.putString(k, v)
                }
            }
            e.apply()
        }
        put("wtx_settings", j.getJSONObject("settings"))
        put("wtx_game_profiles", j.getJSONObject("gameProfiles"))
        val tools = j.getJSONArray("tools")
        for (i in 0 until tools.length()) {
            val t = tools.getJSONObject(i)
            if (ToolStore.installedVersion(ctx, t.getString("id")) != null)
                ToolStore.setEnabled(ctx, t.getString("id"), t.getBoolean("enabled"))
        }
        true
    }.getOrDefault(false)
}
