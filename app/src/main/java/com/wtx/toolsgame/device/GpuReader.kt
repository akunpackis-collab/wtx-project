package com.wtx.toolsgame.device

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File

object UsageAccess {
    fun granted(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else
            @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }
}

/**
 * Pembacaan GPU via sysfs. Path berbeda per vendor dan sering diblokir SELinux
 * untuk aplikasi biasa. Jika tidak terbaca, hasilnya null (tidak ada angka karangan).
 */
object GpuReader {
    private val busyCandidates = listOf(
        "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", // Adreno
        "/sys/class/kgsl/kgsl-3d0/gpubusy",             // Adreno (format "busy total")
        "/sys/kernel/gpu/gpu_busy",                     // beberapa Mali
        "/sys/devices/platform/gpu/gpu_busy",
    )

    fun findBusyPath(): String? = busyCandidates.firstOrNull { f ->
        runCatching { File(f).canRead() && File(f).readText().isNotBlank() }.getOrDefault(false)
    }

    /** Persentase 0..100 atau null bila tidak dapat dibaca. */
    fun usagePercent(): Int? {
        val path = findBusyPath() ?: return null
        val raw = runCatching { File(path).readText().trim() }.getOrNull() ?: return null
        return if (path.endsWith("gpubusy")) {
            val p = raw.split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
            if (p.size >= 2 && p[1] > 0) ((p[0] * 100) / p[1]).toInt().coerceIn(0, 100) else null
        } else raw.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, 100)
    }

    fun name(): String = when {
        File("/sys/class/kgsl").exists() -> "Adreno"
        File("/sys/class/misc/mali0").exists() || File("/sys/devices/platform/mali").exists() -> "Mali"
        else -> "Tidak terdeteksi"
    }
}
