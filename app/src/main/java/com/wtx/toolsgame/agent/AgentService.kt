package com.wtx.toolsgame.agent

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.provider.Settings
import com.wtx.toolsgame.AgentState
import com.wtx.toolsgame.WtxApp
import com.wtx.toolsgame.core.ActivityLog
import com.wtx.toolsgame.device.DeviceScanner
import com.wtx.toolsgame.device.UsageAccess
import com.wtx.toolsgame.games.GameDetector
import com.wtx.toolsgame.monitor.MetricsSampler
import com.wtx.toolsgame.optimizer.BackgroundManager
import com.wtx.toolsgame.optimizer.Optimizer
import com.wtx.toolsgame.overlay.OverlayController
import kotlinx.coroutines.*

/**
 * WTX Agent. Dua mode:
 *  - Preparation: polling ringan (10 dtk) hanya untuk mengenali game di foreground; tidak ada monitoring berat.
 *  - Gaming: sampling metrik tiap 2 dtk, FPS/ping berkala, optimasi satu kali per sesi bila perlu.
 * Keputusan sepenuhnya lokal berbasis aturan. Tidak ada jaringan AI.
 */
class AgentService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var sampler: MetricsSampler
    private lateinit var optimizer: Optimizer
    private lateinit var bg: BackgroundManager
    private lateinit var overlay: OverlayController
    private var loop: Job? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sampler = MetricsSampler(this)
        optimizer = Optimizer(this)
        bg = BackgroundManager(this)
        overlay = OverlayController(this)
        val n = Notification.Builder(this, "agent")
            .setContentTitle("WTX Agent aktif")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    private suspend fun run() {
        // Pemulihan: bila ada perubahan tertunda dari sesi sebelumnya (crash/reboot), kembalikan dulu.
        if (optimizer.hasPending()) optimizer.restoreAll()
        val device = DeviceScanner.scan(this).also { WtxApp.device.value = it }
        val games = GameDetector.installed(this).associateBy { it.pkg }
        ActivityLog.add("Preparation", "Mendeteksi ${games.size} game terpasang", true)

        var activeGame: String? = null
        var optimizedThisSession = false
        var tick = 0

        while (currentCoroutineContext().isActive) {
            val fg = if (UsageAccess.granted(this)) GameDetector.foregroundPackage(this) else null
            val gamePkg = fg?.takeIf { it in games }

            if (gamePkg != null && gamePkg != activeGame) {
                activeGame = gamePkg
                optimizedThisSession = false
                WtxApp.agent.value = AgentState("Gaming", gamePkg, games[gamePkg]?.label)
                ActivityLog.add("Gaming Mode", "Game dibuka: ${games[gamePkg]?.label}", true)
                if (Settings.canDrawOverlays(this)) withContext(Dispatchers.Main) { overlay.show() }
            } else if (gamePkg == null && activeGame != null) {
                endSession()
                activeGame = null
            }

            val current = activeGame
            if (current != null) {
                val m = sampler.sampleLight()
                val fps = if (tick % 3 == 0) sampler.sampleFps(current) else WtxApp.metrics.value.fps
                val net = if (tick % 5 == 0) withContext(Dispatchers.IO) { sampler.sampleNetwork() } else WtxApp.metrics.value.net
                WtxApp.metrics.value = m.copy(fps = fps, net = net)

                if (!optimizedThisSession) {
                    optimizedThisSession = true
                    scope.launch { optimizeOnce(device, current) }
                }
                tick++
                delay(2_000)
            } else {
                tick = 0
                delay(10_000)
            }
        }
    }

    private suspend fun optimizeOnce(device: com.wtx.toolsgame.device.DeviceInfo, game: String) {
        val before = sampler.sampleLight()
        val lowBattery = (before.batteryPercent ?: 100) < 15 && before.charging != true
        if (lowBattery) {
            ActivityLog.add("Optimasi", "Baterai rendah; optimasi dilewati untuk menghemat daya", true)
            WtxApp.agent.value = WtxApp.agent.value.copy(lastResult = "Dilewati (baterai rendah)")
            return
        }
        // Bottleneck RAM: sisa < 12% total
        val ramTight = (before.ramUsedPercent ?: 0) >= 88
        if (ramTight) bg.trim(game, "RAM terpakai ${before.ramUsedPercent}%")

        val res = optimizer.optimize(device, before) { sampler.sampleLight() }
        val summary = when {
            res.skippedReason != null -> res.skippedReason
            res.rolledBack -> "Dibatalkan (suhu tinggi)"
            else -> "Diterapkan: ${res.applied.joinToString()}"
        }
        WtxApp.agent.value = WtxApp.agent.value.copy(lastResult = summary)
    }

    private suspend fun endSession() {
        optimizer.restoreAll()
        withContext(Dispatchers.Main) { overlay.hide() }
        // Kebijakan privasi: log sesi dihapus saat game ditutup.
        ActivityLog.clear()
        WtxApp.metrics.value = com.wtx.toolsgame.monitor.Metrics()
        WtxApp.agent.value = AgentState("Preparation")
    }

    override fun onDestroy() {
        scope.launch { optimizer.restoreAll() }
        loop?.cancel()
        runCatching { overlay.hide() }
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, AgentService::class.java))
    }
}
