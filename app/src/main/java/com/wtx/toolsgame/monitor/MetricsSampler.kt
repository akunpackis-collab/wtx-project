package com.wtx.toolsgame.monitor

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.wtx.toolsgame.core.Privileged
import com.wtx.toolsgame.device.GpuReader
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** Semua field nullable: null berarti perangkat tidak menyediakan data. Tidak ada nilai karangan. */
data class Metrics(
    val fps: Float? = null,
    val cpuPercent: Int? = null,
    val gpuPercent: Int? = null,
    val ramUsedPercent: Int? = null,
    val ramFreeMb: Long? = null,
    val tempC: Float? = null,
    val batteryPercent: Int? = null,
    val batteryTempC: Float? = null,
    val charging: Boolean? = null,
    val batteryCurrentMa: Int? = null,
    val net: NetStats? = null,
    val timestamp: Long = System.currentTimeMillis(),
)

data class NetStats(val pingMs: Int?, val jitterMs: Int?, val lossPercent: Int?)

class MetricsSampler(private val ctx: Context) {

    private var lastCpu: Pair<Long, Long>? = null
    private var lastCpuLine: String? = null

    fun sampleLight(): Metrics {
        val bat = battery()
        val mi = ActivityManager.MemoryInfo().also {
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }
        val used = if (mi.totalMem > 0) (((mi.totalMem - mi.availMem) * 100) / mi.totalMem).toInt() else null
        return Metrics(
            cpuPercent = cpu(),
            gpuPercent = GpuReader.usagePercent(),
            ramUsedPercent = used,
            ramFreeMb = mi.availMem / (1024 * 1024),
            tempC = thermalTemp() ?: bat.tempC,
            batteryPercent = bat.percent,
            batteryTempC = bat.tempC,
            charging = bat.charging,
            batteryCurrentMa = bat.currentMa,
        )
    }

    /** CPU dari /proc/stat. Di Android 8+ sering diblokir; null bila tidak terbaca. */
    private fun cpu(): Int? {
        val line = runCatching { File("/proc/stat").bufferedReader().use { it.readLine() } }.getOrNull() ?: return null
        if (com.wtx.toolsgame.core.NativeCore.loaded) {
            val prevLine = lastCpuLine
            lastCpuLine = line
            return prevLine?.let { com.wtx.toolsgame.core.NativeCore.cpu(it, line) }
        }
        val p = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (p.size < 4) return null
        val idle = p[3] + (p.getOrNull(4) ?: 0)
        val total = p.sum()
        val prev = lastCpu
        lastCpu = idle to total
        if (prev == null) return null
        val dT = total - prev.second
        val dI = idle - prev.first
        return if (dT > 0) (((dT - dI) * 100) / dT).toInt().coerceIn(0, 100) else null
    }

    private fun thermalTemp(): Float? {
        val zones = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") } ?: return null
        val temps = zones.mapNotNull { z ->
            val type = runCatching { File(z, "type").readText().trim().lowercase() }.getOrNull() ?: return@mapNotNull null
            if (!(type.contains("cpu") || type.contains("soc") || type.contains("tsens") || type.contains("skin"))) return@mapNotNull null
            runCatching { File(z, "temp").readText().trim().toFloat() }.getOrNull()
        }.map { if (it > 1000f) it / 1000f else it }.filter { it in 1f..120f }
        return temps.maxOrNull()
    }

    private data class Bat(val percent: Int?, val tempC: Float?, val charging: Boolean?, val currentMa: Int?)

    private fun battery(): Bat {
        val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val temp = i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val cur = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        return Bat(
            percent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            tempC = if (temp != Int.MIN_VALUE) temp / 10f else null,
            charging = if (status == -1) null else status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            // Satuan bervariasi per OEM (µA atau mA); dinormalisasi heuristik. Null jika tidak tersedia.
            currentMa = if (cur == Int.MIN_VALUE || cur == 0) null else if (kotlin.math.abs(cur) > 20_000) cur / 1000 else cur,
        )
    }

    /**
     * Ping/jitter/loss: 5 koneksi TCP ke DNS publik (port 53). Ini mengukur latensi jaringan umum,
     * bukan latensi server game tertentu. Dipanggil jarang (mis. tiap 10 detik) agar hemat.
     */
    fun sampleNetwork(host: String = "1.1.1.1", port: Int = 53, count: Int = 5): NetStats {
        val rtts = ArrayList<Int>()
        repeat(count) {
            val t0 = System.nanoTime()
            val ok = runCatching { Socket().use { it.connect(InetSocketAddress(host, port), 1500) } }.isSuccess
            if (ok) rtts += ((System.nanoTime() - t0) / 1_000_000).toInt()
            Thread.sleep(80)
        }
        if (rtts.isEmpty()) return NetStats(null, null, 100)
        val jitter = if (rtts.size > 1) rtts.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average().toInt() else 0
        return NetStats(rtts.average().toInt(), jitter, ((count - rtts.size) * 100) / count)
    }

    /**
     * FPS lewat `dumpsys SurfaceFlinger --latency <layer>`. Butuh Root/Shizuku, dan format/nama layer
     * berbeda antar perangkat/Android. Null jika tidak bisa diukur. Belum diuji di perangkat nyata.
     */
    suspend fun sampleFps(gamePkg: String): Float? {
        if (Privileged.best() == com.wtx.toolsgame.core.AccessMethod.NONE) return null
        val list = Privileged.exec("dumpsys SurfaceFlinger --list").takeIf { it.ok }?.out ?: return null
        val layer = list.lines().firstOrNull { it.contains(gamePkg) && it.contains("SurfaceView") }
            ?: list.lines().firstOrNull { it.contains(gamePkg) } ?: return null
        val r = Privileged.exec("dumpsys SurfaceFlinger --latency '${layer.trim()}'")
        if (!r.ok) return null
        com.wtx.toolsgame.core.NativeCore.fps(r.out)?.let { return it }
        // Cadangan Kotlin bila native tidak tersedia. Baris 1 = refresh period; baris berikutnya: desired, actual-present, frame-ready (ns)
        val ts = r.out.lines().drop(1).mapNotNull { l ->
            val c = l.trim().split(Regex("\\s+"))
            c.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0 && it != Long.MAX_VALUE }
        }
        if (ts.size < 10) return null
        val spanNs = ts.max() - ts.min()
        return if (spanNs > 0) (ts.size - 1) * 1_000_000_000f / spanNs else null
    }
}
