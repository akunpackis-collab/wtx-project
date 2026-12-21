package com.wtx.toolsgame.boost

import android.app.ActivityManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import com.wtx.toolsgame.core.AccessMethod
import com.wtx.toolsgame.core.NativeCore
import com.wtx.toolsgame.core.Privileged
import com.wtx.toolsgame.device.UsageAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Aksi boost sekali jalan. Keputusan "siapa yang aman ditutup" dan skrip hapus-cache dibuat di Rust.
 * Semua angka yang dilaporkan adalah hasil ukur.
 */
class Booster(private val ctx: Context) {

    private val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val mutex = Mutex()
    private val mb = 1024L * 1024

    private fun availMb(): Long {
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return mi.availMem / mb
    }

    private fun protectedPackages(game: String): Set<String> {
        val pm = ctx.packageManager
        val launcher = pm.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName
        val ime = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        val a11y = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.map { it.substringBefore('/') }?.filter { it.isNotBlank() }.orEmpty()
        val sms = runCatching { Telephony.Sms.getDefaultSmsPackage(ctx) }.getOrNull()
        val dialer = runCatching { (ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).defaultDialerPackage }.getOrNull()
        val clock = pm.queryIntentActivities(Intent("android.intent.action.SHOW_ALARMS"), 0).map { it.activityInfo.packageName }
        val vpn = pm.queryIntentServices(Intent("android.net.VpnService"), 0).map { it.serviceInfo.packageName }
        return setOfNotNull(ctx.packageName, game, launcher, ime, sms, dialer) + a11y + clock + vpn +
            setOf("com.whatsapp", "com.whatsapp.w4b", "com.google.android.gms", "com.google.android.gsf")
    }

    /** Boost ringan saat game dibuka: tutup proses background (tanpa force-stop) dan bersihkan page cache (Root). */
    @Suppress("DEPRECATION")
    suspend fun boost(game: String, onStatus: (String) -> Unit): String = mutex.withLock {
        onStatus("Boost berjalan…")
        val access = withContext(Dispatchers.IO) { Privileged.best() }
        val before = availMb()
        val prot = protectedPackages(game)
        for (ai in ctx.packageManager.getInstalledApplications(0)) {
            val pureSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            if (pureSystem || ai.packageName in prot) continue
            runCatching { am.killBackgroundProcesses(ai.packageName) }
        }
        if (access == AccessMethod.ROOT) Privileged.exec("sync; echo 3 > /proc/sys/vm/drop_caches", 10_000)
        delay(1_500)
        val after = availMb()
        val ram = if (after > before) "RAM bebas $before → $after MB (+${after - before})"
        else "RAM bebas $after MB (tidak ada background yang perlu ditutup)"
        if (access == AccessMethod.NONE) "$ram • Mode terbatas: Shizuku/Root belum aktif" else ram
    }

    private fun recentlyUsed(minutes: Int): List<String>? {
        if (!UsageAccess.granted(ctx)) return null
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val ev = usm.queryEvents(now - minutes * 60_000L, now)
        val e = UsageEvents.Event()
        val out = LinkedHashSet<String>()
        while (ev.hasNextEvent()) { ev.getNextEvent(e); out.add(e.packageName) }
        return out.toList()
    }

    /**
     * Tutup paksa (force-stop) hanya aplikasi pihak ketiga yang SEMUA prosesnya cached, tidak punya
     * foreground service, tidak dipakai 5 menit terakhir, dan tidak dikecualikan. Bila salah satu data
     * tidak terbaca, tidak ada yang ditutup.
     */
    @Suppress("DEPRECATION")
    suspend fun forceClose(game: String, excluded: Set<String>): String = mutex.withLock {
        if (!NativeCore.loaded) return@withLock "Tutup paksa dilewati: mesin Rust tidak termuat"
        val lru = Privileged.exec("dumpsys activity lru", 15_000)
        val svc = Privileged.exec("dumpsys activity services", 20_000)
        val recent = recentlyUsed(5)
        if (!lru.ok || lru.out.isBlank() || !svc.ok || svc.out.isBlank() || recent == null)
            return@withLock "Tutup paksa dilewati: status aplikasi tidak terbaca"

        val cached = NativeCore.cachedPackages(lru.out)
        val pm = ctx.packageManager
        val thirdParty = cached.filter {
            runCatching {
                val ai = pm.getApplicationInfo(it, 0)
                (ai.flags and ApplicationInfo.FLAG_SYSTEM) == 0 || (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            }.getOrDefault(false)
        }
        val targets = NativeCore.chooseForceClose(
            cached = thirdParty,
            active = NativeCore.activePackages(lru.out),
            fg = NativeCore.foregroundServicePackages(svc.out),
            recent = recent,
            protectedPkgs = protectedPackages(game) + excluded,
            limit = 12,
        )
        if (targets.isEmpty()) return@withLock "Tutup paksa: tidak ada aplikasi yang aman ditutup"
        val before = availMb()
        Privileged.exec(targets.joinToString("; ") { "am force-stop $it" }, 30_000)
        delay(1_000)
        "Tutup paksa: ${targets.size} aplikasi ditutup (RAM bebas $before → ${availMb()} MB)"
    }

    /** Hapus cache penyimpanan bersama semua aplikasi kecuali game aktif dan yang dikecualikan. */
    suspend fun autoCache(game: String, excluded: Set<String>): String = mutex.withLock {
        val script = NativeCore.cacheCleanScript(excluded + game)
            ?: return@withLock "Hapus cache dilewati: mesin Rust tidak termuat"
        val r = Privileged.exec(script, 120_000)
        val kb = r.out.trim().toLongOrNull()
        when {
            !r.ok || kb == null -> "Hapus cache gagal"
            kb <= 0 -> "Cache: sudah bersih"
            else -> "Cache dihapus: ${kb / 1024} MB"
        }
    }
}
