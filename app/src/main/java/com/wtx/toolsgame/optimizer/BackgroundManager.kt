package com.wtx.toolsgame.optimizer

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import com.wtx.toolsgame.core.ActivityLog
import com.wtx.toolsgame.core.Privileged

data class BgApp(val pkg: String, val label: String, val rssMb: Int)

/**
 * Hanya menyentuh aplikasi pihak ketiga biasa. `am kill` hanya mematikan proses background
 * yang aman dibuang sistem; tidak menyentuh layanan sistem, launcher, keyboard, atau game aktif.
 */
class BackgroundManager(private val ctx: Context) {

    private fun protectedPackages(): Set<String> {
        val pm = ctx.packageManager
        val launcher = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        val ime = android.provider.Settings.Secure.getString(ctx.contentResolver, "default_input_method")?.substringBefore('/')
        return setOfNotNull(ctx.packageName, launcher, ime, "com.android.systemui", "com.google.android.gms",
            "com.google.android.gsf", "com.android.phone", "com.android.providers.telephony")
    }

    @Suppress("DEPRECATION")
    suspend fun candidates(gamePkg: String?, minRssMb: Int = 150): List<BgApp> {
        val r = Privileged.exec("ps -A -o RSS,NAME", 8_000)
        if (!r.ok) return emptyList()
        val pm = ctx.packageManager
        val prot = protectedPackages()
        return r.out.lines().drop(1).mapNotNull { line ->
            val c = line.trim().split(Regex("\\s+"), limit = 2)
            val rssKb = c.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            val pkg = c.getOrNull(1)?.substringBefore(':') ?: return@mapNotNull null
            if (pkg in prot || pkg == gamePkg) return@mapNotNull null
            val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
            val isSystem = (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
            if (isSystem || rssKb / 1024 < minRssMb) return@mapNotNull null
            BgApp(pkg, pm.getApplicationLabel(ai).toString(), (rssKb / 1024).toInt())
        }.distinctBy { it.pkg }.sortedByDescending { it.rssMb }
    }

    /** Dipanggil hanya bila RAM memang menjadi bottleneck. Maksimal 5 aplikasi. */
    suspend fun trim(gamePkg: String?, reason: String): Int {
        val list = candidates(gamePkg).take(5)
        if (list.isEmpty()) {
            ActivityLog.add("Trim background", reason, true, "tidak ada aplikasi aman yang perlu dihentikan")
            return 0
        }
        var n = 0
        for (a in list) if (Privileged.exec("am kill ${a.pkg}").ok) n++
        ActivityLog.add("Trim background", reason, n > 0, "menghentikan proses background: " + list.joinToString { "${it.label} (${it.rssMb} MB)" })
        return n
    }
}
