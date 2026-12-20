package com.wtx.toolsgame.games

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

data class GameApp(val pkg: String, val label: String, val versionName: String, val versionCode: Long)

object GameDetector {

    /** Game terpasang: flag FLAG_IS_GAME (Android 8+) atau kategori CATEGORY_GAME. */
    @Suppress("DEPRECATION")
    fun installed(ctx: Context): List<GameApp> {
        val pm = ctx.packageManager
        return pm.getInstalledApplications(0)
            .filter { ai ->
                ai.packageName != ctx.packageName &&
                    ((ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0 ||
                        ai.category == ApplicationInfo.CATEGORY_GAME)
            }
            .mapNotNull { ai ->
                runCatching {
                    val pi = pm.getPackageInfo(ai.packageName, 0)
                    GameApp(
                        ai.packageName,
                        pm.getApplicationLabel(ai).toString(),
                        pi.versionName.orEmpty(),
                        pi.longVersionCode,
                    )
                }.getOrNull()
            }
            .sortedBy { it.label.lowercase() }
    }

    /** Paket yang sedang di foreground, via UsageStats (butuh izin Usage Access). Null bila tak diketahui. */
    fun foregroundPackage(ctx: Context): String? {
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        // Jendela 2 jam agar game yang sudah lama dibuka tetap terdeteksi; paket dianggap
        // foreground bila event terakhirnya MOVE_TO_FOREGROUND dan belum ada event background sesudahnya.
        val events = usm.queryEvents(now - 2 * 60 * 60 * 1000L, now)
        val e = android.app.usage.UsageEvents.Event()
        var current: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            @Suppress("DEPRECATION")
            when (e.eventType) {
                android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND -> current = e.packageName
                android.app.usage.UsageEvents.Event.MOVE_TO_BACKGROUND ->
                    if (e.packageName == current) current = null
            }
        }
        return current
    }
}
