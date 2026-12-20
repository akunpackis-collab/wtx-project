package com.wtx.toolsgame.optimizer

import android.content.Context
import com.wtx.toolsgame.core.ActivityLog
import com.wtx.toolsgame.core.Privileged
import com.wtx.toolsgame.device.DeviceInfo
import com.wtx.toolsgame.monitor.Metrics
import org.json.JSONArray
import org.json.JSONObject

/** Satu optimasi yang dapat dibalik. Snapshot disimpan ke disk sebelum diterapkan. */
interface Tweak {
    val id: String
    val title: String
    /** Alasan berbasis data mengapa tweak ini perlu; null bila tidak perlu (jangan memaksakan). */
    fun reasonToApply(m: Metrics, d: DeviceInfo): String?
    suspend fun snapshot(): String?
    suspend fun apply(d: DeviceInfo): Boolean
    suspend fun restore(snapshot: String): Boolean
}

class RefreshRateTweak : Tweak {
    override val id = "refresh_rate"
    override val title = "Kunci refresh rate maksimum"

    override fun reasonToApply(m: Metrics, d: DeviceInfo) =
        if (d.maxRefreshHz > 60.5f) "Panel mendukung ${d.maxRefreshHz.toInt()} Hz; pengaturan adaptif dapat menurunkannya saat game." else null

    override suspend fun snapshot(): String? {
        val peak = Privileged.exec("settings get system peak_refresh_rate")
        val min = Privileged.exec("settings get system min_refresh_rate")
        if (!peak.ok || !min.ok) return null
        return JSONObject().put("peak", peak.out).put("min", min.out).toString()
    }

    override suspend fun apply(d: DeviceInfo): Boolean {
        val hz = d.maxRefreshHz.toInt()
        val a = Privileged.exec("settings put system peak_refresh_rate $hz")
        val b = Privileged.exec("settings put system min_refresh_rate $hz")
        return a.ok && b.ok
    }

    override suspend fun restore(snapshot: String): Boolean {
        val j = JSONObject(snapshot)
        fun cmd(key: String, v: String) =
            if (v == "null" || v.isBlank()) "settings delete system $key" else "settings put system $key $v"
        val a = Privileged.exec(cmd("peak_refresh_rate", j.getString("peak")))
        val b = Privileged.exec(cmd("min_refresh_rate", j.getString("min")))
        return a.ok && b.ok
    }
}

class PerformanceModeTweak : Tweak {
    override val id = "fixed_perf_mode"
    override val title = "Fixed performance mode (Android 12+)"

    override fun reasonToApply(m: Metrics, d: DeviceInfo): String? {
        if (d.sdk < 31) return null
        val t = m.tempC ?: return null // tanpa data suhu, jangan ambil risiko
        val bat = m.batteryPercent ?: return null
        if (t >= 40f || bat < 25) return null
        val cpu = m.cpuPercent ?: return null
        return if (cpu >= 70) "CPU $cpu% (bottleneck), suhu ${t.toInt()}°C masih aman." else null
    }

    override suspend fun snapshot(): String? = "false" // default sistem: tidak aktif

    override suspend fun apply(d: DeviceInfo) =
        Privileged.exec("cmd power set-fixed-performance-mode-enabled true").ok

    override suspend fun restore(snapshot: String) =
        Privileged.exec("cmd power set-fixed-performance-mode-enabled false").ok
}

data class OptimizationResult(
    val applied: List<String>,
    val skippedReason: String?,
    val before: Metrics,
    val after: Metrics?,
    val rolledBack: Boolean,
)

class Optimizer(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("wtx_recovery", Context.MODE_PRIVATE)
    private val tweaks: List<Tweak> = listOf(RefreshRateTweak(), PerformanceModeTweak())

    private fun pending(): JSONArray = JSONArray(prefs.getString("pending", "[]"))
    private fun savePending(a: JSONArray) = prefs.edit().putString("pending", a.toString()).apply()

    /** Batas aman: di atas ini perubahan dibatalkan. */
    private val maxSafeTempC = 43f

    suspend fun optimize(d: DeviceInfo, before: Metrics, sampleAfter: suspend () -> Metrics): OptimizationResult {
        if (d.access == com.wtx.toolsgame.core.AccessMethod.NONE) {
            ActivityLog.add("Optimasi", "Tidak ada Root/Shizuku", false)
            return OptimizationResult(emptyList(), "Butuh Root atau Shizuku", before, null, false)
        }
        val applied = mutableListOf<Tweak>()
        for (t in tweaks) {
            val reason = t.reasonToApply(before, d)
            if (reason == null) {
                ActivityLog.add(t.title, "Tidak diperlukan berdasarkan kondisi saat ini", true)
                continue
            }
            val snap = t.snapshot()
            if (snap == null) { ActivityLog.add(t.title, "Nilai awal tidak terbaca; dilewati demi keamanan", false); continue }
            val arr = pending().put(JSONObject().put("id", t.id).put("snap", snap))
            savePending(arr) // simpan SEBELUM mengubah agar bisa dipulihkan setelah crash/reboot
            if (t.apply(d)) {
                applied += t
                ActivityLog.add(t.title, reason, true, "diterapkan")
            } else {
                t.restore(snap); removePending(t.id)
                ActivityLog.add(t.title, reason, false, "gagal diterapkan, dikembalikan")
            }
        }
        if (applied.isEmpty()) return OptimizationResult(emptyList(), "Tidak ada optimasi yang bermanfaat", before, null, false)

        kotlinx.coroutines.delay(15_000)
        val after = sampleAfter()
        val hot = (after.tempC ?: 0f) > maxSafeTempC || (after.batteryTempC ?: 0f) > maxSafeTempC
        if (hot) {
            restoreAll()
            ActivityLog.add("Verifikasi", "Suhu ${after.tempC} melewati batas $maxSafeTempC", false, "semua perubahan dikembalikan")
            return OptimizationResult(applied.map { it.title }, null, before, after, true)
        }
        return OptimizationResult(applied.map { it.title }, null, before, after, false)
    }

    private fun removePending(id: String) {
        val a = pending(); val n = JSONArray()
        for (i in 0 until a.length()) if (a.getJSONObject(i).getString("id") != id) n.put(a.getJSONObject(i))
        savePending(n)
    }

    /** Kembalikan semua perubahan yang tercatat. Aman dipanggil berulang (mis. setelah reboot). */
    suspend fun restoreAll(): Boolean {
        val a = pending()
        var allOk = true
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val t = tweaks.firstOrNull { it.id == o.getString("id") } ?: continue
            val ok = runCatching { t.restore(o.getString("snap")) }.getOrDefault(false)
            ActivityLog.add(t.title, "Pemulihan", ok, if (ok) "nilai awal dikembalikan" else "gagal dipulihkan")
            if (ok) removePending(t.id) else allOk = false
        }
        return allOk
    }

    fun hasPending(): Boolean = pending().length() > 0
}
