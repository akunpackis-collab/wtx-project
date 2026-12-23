package com.example.gamebooster

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/** Gabungan deteksi otomatis (kategori Android) dan pilihan manual pengguna. */
class GameDetector(private val context: Context) {
    private val prefs = context.getSharedPreferences("booster", Context.MODE_PRIVATE)

    fun isGame(pkg: String): Boolean {
        if (pkg == context.packageName || pkg in saved("excluded")) return false
        return pkg in saved("games") || detected(pkg)
    }

    fun setGame(pkg: String, isGame: Boolean) {
        val games = saved("games").toMutableSet()
        val excluded = saved("excluded").toMutableSet()
        if (isGame) {
            excluded.remove(pkg)
            games.add(pkg)
        } else {
            games.remove(pkg)
            excluded.add(pkg)
        }
        prefs.edit().putStringSet("games", games).putStringSet("excluded", excluded).apply()
    }

    private fun saved(key: String): Set<String> = prefs.getStringSet(key, emptySet())!!

    @Suppress("DEPRECATION")
    private fun detected(pkg: String): Boolean = try {
        val info = context.packageManager.getApplicationInfo(pkg, 0)
        info.category == ApplicationInfo.CATEGORY_GAME ||
            info.flags and ApplicationInfo.FLAG_IS_GAME != 0
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}
