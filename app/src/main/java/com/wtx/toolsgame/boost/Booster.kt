package com.wtx.toolsgame.boost

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import com.wtx.toolsgame.core.AccessMethod
import com.wtx.toolsgame.core.Privileged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Mesin boost. Dua tahap supaya tidak mengganggu loading game:
 *  - [boost]  (saat game dibuka, ringan): tutup proses background, bersihkan RAM.
 *  - [cleanup] (saat game ditutup, berat, maks. sekali per 6 jam): hapus cache semua aplikasi dan file sampah.
 * Semua angka yang dilaporkan adalah hasil ukur (RAM bebas, ruang penyimpanan bebas), bukan perkiraan.
 */
class Booster(private val ctx: Context) {

    private val prefs = ctx.getSharedPreferences("wtx_boost", Context.MODE_PRIVATE)
    private val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val mutex = Mutex()
    private val mb = 1024L * 1024

    private fun availMb(): Long {
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return mi.availMem / mb
    }

    private fun freeStorageMb(): Long = StatFs(Environment.getDataDirectory().path).availableBytes / mb

    private fun protectedPackages(gamePkg: String): Set<String> {
        val pm = ctx.packageManager
        val launcher = pm.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName
        val ime = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/')
        val a11y = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.map { it.substringBefore('/') }?.filter { it.isNotBlank() }.orEmpty()
        return setOfNotNull(ctx.packageName, gamePkg, launcher, ime) + a11y +
            setOf("com.google.android.gms", "com.google.android.gsf")
    }

    /**
     * Menutup proses background aplikasi pihak ketiga lewat ActivityManager.killBackgroundProcesses
     * (tidak butuh Root). Tidak memakai force-stop agar notifikasi push aplikasi chat tetap diterima.
     * Layanan sistem, launcher, keyboard, layanan aksesibilitas, dan game aktif tidak disentuh.
     */
    @Suppress("DEPRECATION")
    private fun killBackground(gamePkg: String) {
        val prot = protectedPackages(gamePkg)
        for (ai in ctx.packageManager.getInstalledApplications(0)) {
            val pureSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            if (pureSystem || ai.packageName in prot) continue
            runCatching { am.killBackgroundProcesses(ai.packageName) }
        }
    }

    /** Tahap ringan saat game dibuka. Mengembalikan ringkasan hasil ukur. */
    suspend fun boost(gamePkg: String, onStatus: (String) -> Unit): String = mutex.withLock {
        onStatus("Boost berjalan…")
        val access = withContext(Dispatchers.IO) { Privileged.best() }
        val before = availMb()
        killBackground(gamePkg)
        if (access == AccessMethod.ROOT) Privileged.exec("sync; echo 3 > /proc/sys/vm/drop_caches", 10_000)
        delay(1_500)
        val after = availMb()
        val gain = after - before
        val ram = if (gain > 0) "RAM bebas $before → $after MB (+$gain)" else "RAM bebas $after MB (tidak ada background yang perlu ditutup)"
        val mode = if (access == AccessMethod.NONE) " • Mode terbatas: Root/Shizuku belum aktif" else ""
        ram + mode
    }

    /** Tahap berat saat game ditutup. Dilewati bila baru dilakukan, baterai kritis, atau tanpa Root/Shizuku. */
    suspend fun cleanup(batteryPct: Int?, charging: Boolean?, onStatus: (String) -> Unit): String? = mutex.withLock {
        val access = withContext(Dispatchers.IO) { Privileged.best() }
        if (access == AccessMethod.NONE) return@withLock null
        val due = System.currentTimeMillis() - prefs.getLong("last_cleanup", 0L) > CLEANUP_INTERVAL_MS
        val lowBattery = (batteryPct ?: 100) < 15 && charging != true
        if (!due || lowBattery) return@withLock null

        onStatus("Membersihkan cache & file sampah…")
        val before = freeStorageMb()
        Privileged.exec("pm trim-caches 1000000000000", 120_000)
        for (cmd in JUNK_COMMANDS) Privileged.exec(cmd, 90_000)
        val freed = freeStorageMb() - before
        prefs.edit().putLong("last_cleanup", System.currentTimeMillis()).apply()
        if (freed > 0) "Cache & file sampah: $freed MB dibersihkan" else "Cache & file sampah: sudah bersih"
    }

    companion object {
        private const val CLEANUP_INTERVAL_MS = 6L * 60 * 60 * 1000
        private const val SD = "/storage/emulated/0"

        /**
         * File yang dihapus hanya yang jelas sampah, di luar folder Android/ (data aplikasi):
         * berkas .tmp dan .temp (>1 hari), berkas .log (>7 hari), serta thumbnail (.thumbdata dan folder .thumbnails).
         * Foto, video, dokumen, unduhan, dan folder kosong tidak disentuh.
         */
        private val JUNK_COMMANDS = listOf(
            "find $SD -path $SD/Android -prune -o -type f \\( -name '*.tmp' -o -name '*.temp' \\) -mtime +1 -exec rm -f {} +",
            "find $SD -path $SD/Android -prune -o -type f -name '*.log' -mtime +7 -exec rm -f {} +",
            "find $SD -path $SD/Android -prune -o -type f -name '.thumbdata*' -exec rm -f {} +",
            "find $SD -path $SD/Android -prune -o -type d -name '.thumbnails' -exec rm -rf {} +",
        )
    }
}
