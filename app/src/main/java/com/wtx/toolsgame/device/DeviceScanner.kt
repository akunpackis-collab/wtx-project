package com.wtx.toolsgame.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.view.WindowManager
import com.wtx.toolsgame.core.AccessMethod
import com.wtx.toolsgame.core.Privileged
import java.io.File

data class Capability(val name: String, val available: Boolean, val note: String)

data class DeviceInfo(
    val model: String,
    val chipset: String,
    val cpuCores: Int,
    val cpuAbis: List<String>,
    val gpu: String,
    val ramMb: Long,
    val storageTotalGb: Long,
    val storageFreeGb: Long,
    val androidVersion: String,
    val sdk: Int,
    val maxRefreshHz: Float,
    val access: AccessMethod,
    val rootAvailable: Boolean,
    val shizukuRunning: Boolean,
    val shizukuGranted: Boolean,
    val overlayGranted: Boolean,
    val usageAccessGranted: Boolean,
    val capabilities: List<Capability>,
)

object DeviceScanner {

    fun scan(ctx: Context): DeviceInfo {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val stat = StatFs(Environment.getDataDirectory().path)
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        val refresh = wm.defaultDisplay.supportedModes.maxOfOrNull { it.refreshRate }
            ?: wm.defaultDisplay.refreshRate

        val root = Privileged.hasRoot(forceCheck = true)
        val shizukuRun = Privileged.shizukuRunning()
        val shizukuOk = Privileged.shizukuGranted()
        val overlay = Settings.canDrawOverlays(ctx)
        val usage = UsageAccess.granted(ctx)
        val access = Privileged.best()
        val gpuPath = GpuReader.findBusyPath()
        val thermal = File("/sys/class/thermal").listFiles()?.any { it.name.startsWith("thermal_zone") } == true
        val cpuStatReadable = runCatching { File("/proc/stat").canRead() }.getOrDefault(false)

        val caps = listOf(
            Capability("Overlay (floating handle)", overlay, if (overlay) "Izin diberikan" else "Butuh izin 'Tampilkan di atas aplikasi lain'"),
            Capability("Deteksi game di foreground", usage, if (usage) "Usage Access aktif" else "Butuh izin Usage Access"),
            Capability("Monitor RAM", true, "ActivityManager"),
            Capability("Monitor baterai", true, "BatteryManager"),
            Capability("Monitor CPU", cpuStatReadable || access != AccessMethod.NONE,
                if (cpuStatReadable) "/proc/stat" else if (access != AccessMethod.NONE) "via Root/Shizuku" else "Dibatasi Android; butuh Root/Shizuku"),
            Capability("Monitor GPU", gpuPath != null || access != AccessMethod.NONE,
                gpuPath?.let { "sysfs: $it" } ?: if (access != AccessMethod.NONE) "dicoba via Root/Shizuku" else "Tidak tersedia tanpa Root/Shizuku"),
            Capability("Suhu perangkat", true, if (thermal) "thermal_zone + baterai" else "suhu baterai saja"),
            Capability("FPS", access != AccessMethod.NONE, if (access != AccessMethod.NONE) "SurfaceFlinger latency (bergantung perangkat)" else "Butuh Root/Shizuku"),
            Capability("Ping/jitter/packet loss", true, "Socket TCP"),
            Capability("Optimasi sistem (refresh rate, background trim)", access != AccessMethod.NONE, if (access != AccessMethod.NONE) "via ${access.name}" else "Butuh Root/Shizuku"),
            Capability("Refresh rate tinggi", refresh > 60.5f, "Maks ${refresh.toInt()} Hz"),
        )

        return DeviceInfo(
            model = "${Build.MANUFACTURER} ${Build.MODEL}",
            chipset = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            cpuAbis = Build.SUPPORTED_ABIS.toList(),
            gpu = GpuReader.name(),
            ramMb = mi.totalMem / (1024 * 1024),
            storageTotalGb = stat.totalBytes / (1024L * 1024 * 1024),
            storageFreeGb = stat.availableBytes / (1024L * 1024 * 1024),
            androidVersion = Build.VERSION.RELEASE,
            sdk = Build.VERSION.SDK_INT,
            maxRefreshHz = refresh,
            access = access,
            rootAvailable = root,
            shizukuRunning = shizukuRun,
            shizukuGranted = shizukuOk,
            overlayGranted = overlay,
            usageAccessGranted = usage,
            capabilities = caps,
        )
    }
}
