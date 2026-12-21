package com.wtx.toolsgame.boost

import android.content.Context

/** Nama pengaturan per game. Nilai default berlaku untuk game yang belum punya profil sendiri. */
object K {
    const val MODE = "mode"          // 0 hemat, 1 seimbang, 2 performa
    const val FPS = "fps"            // 0 = auto
    const val PING = "ping"
    const val PRIORITY = "priority"
    const val CACHE = "autocache"
    const val FORCE = "force"
    const val MINI = "mini"
    const val SILENT = "silent"
    const val POPUP = "popup"
    const val TEMP = "temp"
    const val TEMPV = "tempv"        // 40 / 43 / 45
    const val REHAT = "rehat"
    const val REHATV = "rehatv"      // 30 / 60 / 90 menit
    const val TOUCH = "touch"
    const val NOANIM = "noanim"
    const val LBRIGHT = "lbright"
    const val LROT = "lrot"
    const val KEEPON = "keepon"
    const val EYE = "eye"
    const val EYELV = "eyelv"        // 10..60 (%)
}

class Profiles(ctx: Context) {
    private val p = ctx.getSharedPreferences("wtx_profiles", Context.MODE_PRIVATE)

    private fun defBool(name: String) = name == K.PRIORITY || name == K.CACHE || name == K.FORCE
    private fun defInt(name: String) = when (name) {
        K.MODE -> 2
        K.TEMPV -> 43
        K.REHATV -> 60
        K.EYELV -> 25
        else -> 0
    }

    fun bool(pkg: String, name: String): Boolean =
        p.getBoolean("$pkg|$name", p.getBoolean("_default|$name", defBool(name)))

    fun int(pkg: String, name: String): Int =
        p.getInt("$pkg|$name", p.getInt("_default|$name", defInt(name)))

    fun setBool(pkg: String, name: String, v: Boolean) { p.edit().putBoolean("$pkg|$name", v).apply() }
    fun setInt(pkg: String, name: String, v: Int) { p.edit().putInt("$pkg|$name", v).apply() }

    /** Salin profil game ini menjadi default untuk semua game. */
    fun makeDefault(pkg: String) {
        val e = p.edit()
        for ((k, v) in p.all) {
            if (!k.startsWith("$pkg|")) continue
            val n = "_default|" + k.removePrefix("$pkg|")
            when (v) {
                is Boolean -> e.putBoolean(n, v)
                is Int -> e.putInt(n, v)
            }
        }
        e.apply()
    }

    fun reset(pkg: String) {
        val e = p.edit()
        for (k in p.all.keys) if (k.startsWith("$pkg|")) e.remove(k)
        e.apply()
    }
}
