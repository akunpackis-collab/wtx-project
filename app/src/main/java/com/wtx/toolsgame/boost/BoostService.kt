package com.wtx.toolsgame.boost

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import android.provider.Settings
import com.wtx.toolsgame.AppPickerActivity
import com.wtx.toolsgame.WtxApp
import com.wtx.toolsgame.device.UsageAccess
import com.wtx.toolsgame.games.GameDetector
import com.wtx.toolsgame.games.GameStore
import com.wtx.toolsgame.monitor.Metrics
import com.wtx.toolsgame.monitor.MetricsSampler
import com.wtx.toolsgame.overlay.PanelController
import kotlinx.coroutines.*

/**
 * Layanan boost otomatis (aturan lokal, tanpa AI).
 *  - Menunggu: cek game di foreground tiap 5 dtk.
 *  - Game dibuka: panel melayang + boost sesuai profil game + monitor tiap 2 dtk.
 *  - Game ditutup: semua pengaturan sistem dikembalikan dari backup.
 */
class BoostService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var sampler: MetricsSampler
    private lateinit var engine: Engine
    private lateinit var panel: PanelController
    private var loop: Job? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sampler = MetricsSampler(this)
        engine = Engine(this, scope)
        panel = PanelController(this, engine, scope)

        val pi = PendingIntent.getActivity(
            this, 1,
            Intent(this, AppPickerActivity::class.java).putExtra("mode", "games").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, "boost")
            .setContentTitle("WTX Tools Game aktif")
            .setContentText("Boost otomatis saat game dibuka")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_edit), "Kelola game", pi).build())
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    private suspend fun run() {
        // Pemulihan: perubahan yang tertinggal dari sesi sebelumnya (crash/reboot) dikembalikan dulu.
        if (engine.guard.hasPending()) engine.guard.restoreAll()

        var auto = GameDetector.installed(this).map { it.pkg }.toSet()
        var active: String? = null
        var tick = 0
        var idle = 0

        while (currentCoroutineContext().isActive) {
            val games = GameStore.games(this, auto)
            val fg = if (UsageAccess.granted(this)) GameDetector.foregroundPackage(this) else null
            val game = fg?.takeIf { it in games }

            if (game != null && game != active) {
                if (active != null) engine.onGameEnd()
                active = game
                tick = 0
                engine.game = game
                withContext(Dispatchers.Main) {
                    if (Settings.canDrawOverlays(this@BoostService)) panel.start()
                }
                scope.launch { engine.onGameStart(game) }
            } else if (game == null && active != null) {
                active = null
                withContext(Dispatchers.Main) { panel.stop() }
                WtxApp.metrics.value = Metrics()
                scope.launch { engine.onGameEnd() }
            }

            val current = active
            if (current != null) {
                val m = sampler.sampleLight()
                val fps = if (tick % 3 == 0) sampler.sampleFps(current) else WtxApp.metrics.value.fps
                val net = if (tick % 5 == 0) withContext(Dispatchers.IO) { sampler.sampleNetwork() } else WtxApp.metrics.value.net
                val full = m.copy(fps = fps, net = net)
                WtxApp.metrics.value = full
                engine.tick(full)
                tick++
                delay(2_000)
            } else {
                idle++
                if (idle % 60 == 0) auto = GameDetector.installed(this).map { it.pkg }.toSet() // game baru
                delay(5_000)
            }
        }
    }

    override fun onDestroy() {
        loop?.cancel()
        runCatching { panel.stop() }
        scope.launch { engine.onGameEnd() }
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, BoostService::class.java))
    }
}
