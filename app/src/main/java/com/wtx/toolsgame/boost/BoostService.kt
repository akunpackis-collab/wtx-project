package com.wtx.toolsgame.boost

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.provider.Settings
import com.wtx.toolsgame.WtxApp
import com.wtx.toolsgame.device.UsageAccess
import com.wtx.toolsgame.games.GameDetector
import com.wtx.toolsgame.monitor.Metrics
import com.wtx.toolsgame.monitor.MetricsSampler
import com.wtx.toolsgame.overlay.PanelController
import kotlinx.coroutines.*

/**
 * Layanan boost otomatis (aturan lokal, tanpa AI/jaringan model).
 *  - Menunggu: cek game di foreground tiap 5 dtk (ringan), tanpa monitoring berat.
 *  - Game dibuka: tampilkan panel melayang, jalankan boost ringan, mulai monitor tiap 2 dtk.
 *  - Game ditutup: sembunyikan panel, bersihkan cache/file sampah (dibatasi sekali per 6 jam).
 */
class BoostService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var sampler: MetricsSampler
    private lateinit var booster: Booster
    private lateinit var panel: PanelController
    private var loop: Job? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sampler = MetricsSampler(this)
        booster = Booster(this)
        panel = PanelController(this)
        val n = Notification.Builder(this, "boost")
            .setContentTitle("WTX Tools Game aktif")
            .setContentText("Boost otomatis saat game dibuka")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    private suspend fun run() {
        var games = GameDetector.installed(this).map { it.pkg }.toSet()
        var active: String? = null
        var tick = 0
        var idle = 0

        while (currentCoroutineContext().isActive) {
            val fg = if (UsageAccess.granted(this)) GameDetector.foregroundPackage(this) else null
            val game = fg?.takeIf { it in games }

            if (game != null && game != active) {
                active = game
                tick = 0
                withContext(Dispatchers.Main) {
                    if (Settings.canDrawOverlays(this@BoostService)) panel.start()
                }
                scope.launch {
                    val r = booster.boost(game) { WtxApp.boostStatus.value = it }
                    WtxApp.boostStatus.value = r
                }
            } else if (game == null && active != null) {
                active = null
                withContext(Dispatchers.Main) { panel.stop() }
                val last = sampler.sampleLight()
                WtxApp.metrics.value = Metrics()
                WtxApp.boostStatus.value = "Menunggu game dibuka"
                scope.launch {
                    val r = booster.cleanup(last.batteryPercent, last.charging) { WtxApp.boostStatus.value = it }
                    WtxApp.boostStatus.value = r ?: "Menunggu game dibuka"
                }
            }

            val current = active
            if (current != null) {
                val m = sampler.sampleLight()
                val fps = if (tick % 3 == 0) sampler.sampleFps(current) else WtxApp.metrics.value.fps
                val net = if (tick % 5 == 0) withContext(Dispatchers.IO) { sampler.sampleNetwork() } else WtxApp.metrics.value.net
                WtxApp.metrics.value = m.copy(fps = fps, net = net)
                tick++
                delay(2_000)
            } else {
                idle++
                if (idle % 60 == 0) games = GameDetector.installed(this).map { it.pkg }.toSet() // game baru
                delay(5_000)
            }
        }
    }

    override fun onDestroy() {
        loop?.cancel()
        runCatching { panel.stop() }
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, BoostService::class.java))
    }
}
