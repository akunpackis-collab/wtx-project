package com.example.gamebooster

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.ActivityManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import rikka.shizuku.Shizuku

class BoosterService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("booster")
    private lateinit var worker: Handler
    private lateinit var booster: Booster
    private lateinit var panel: OverlayPanel

    @Volatile private var shell: IShell? = null
    private var binding = false
    private var activeGame: String? = null
    private lateinit var games: GameDetector
    private lateinit var fps: FpsReader
    private var usageApp: String? = null
    private var usageSince = 0L
    private var status = ""
    private var ticks = 0
    private var fpsSum = 0.0
    private var fpsCount = 0
    private var maxTemp = 0f
    private var startBattery = 0
    private var hotWarned = false
    private var lowBatteryWarned = false
    private var gameStarted = 0L
    private var nextBreak = 0L
    @Volatile private var suppressed = false
    private var dialogOpen = false

    /** Pekerjaan lambat (ping, hapus cache, tutup app) agar FPS tetap tiap 1 detik. */
    private val ioThread = HandlerThread("booster-io")
    private lateinit var io: Handler

    private val shizukuArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            shell = IShell.Stub.asInterface(binder)
            binding = false
            worker.post {
                grantSelf()
                Caps.probe({ command -> shell?.exec(command) ?: "" }, Build.VERSION.SDK_INT)
                booster.restore() // pulihkan sisa sesi sebelumnya
                activeGame = null
                main.post { panel.hide() }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            shell = null
            binding = false
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            try {
                tick()
            } catch (e: Exception) {
                android.util.Log.w("GameBooster", "tick failed", e)
                shell = null
                binding = false
            }
            // 1 detik hanya saat bermain; hemat saat menunggu atau layar mati.
            val delay = when {
                !getSystemService(PowerManager::class.java).isInteractive -> 10_000L
                activeGame != null -> 1_000L
                else -> 3_000L
            }
            worker.postDelayed(this, delay)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        thread.start()
        worker = Handler(thread.looper)
        ioThread.start()
        io = Handler(ioThread.looper)
        booster = Booster(this) { command -> shell?.exec(command) ?: "" }
        games = GameDetector(this)
        fps = FpsReader { command -> shell?.exec(command) ?: "" }
        panel = OverlayPanel(this, booster, actions)
        worker.post(poll)
    }

    private val actions = object : PanelActions {
        override fun changed() {
            worker.post { applyActive() }
        }

        override fun screenshot() = takeScreenshot()

        override fun toggleRecording() {
            panel.hide()
            background {
                if (booster.isRecording()) {
                    booster.stopRecording()
                    notifyUser("Rekaman tersimpan di Pictures/GameBooster")
                } else {
                    booster.startRecording()
                    notifyUser("Merekam (maks 3 menit, tanpa suara)")
                }
                refreshStates()
            }
        }

        override fun toggleWifi() = background {
            booster.setWifi(!booster.wifiOn())
            io.postDelayed({ safely { refreshStates() } }, 1500)
        }

        override fun toggleBluetooth() = background {
            booster.setBluetooth(!booster.bluetoothOn())
            io.postDelayed({ safely { refreshStates() } }, 1500)
        }

        override fun open(page: String) {
            panel.hide()
            startActivity(
                Intent(this@BoosterService, ToolsActivity::class.java)
                    .putExtra(ToolsActivity.PAGE, page)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }

        override fun stop() = stopSelf()

        override fun cleanRam() = background { ramBoost() }

        override fun cleanCache() = background {
            booster.game?.let { this@BoosterService.cleanCache(it) }
        }
    }

    private fun background(task: () -> Unit) {
        io.post { safely(task) }
    }

    private fun safely(task: () -> Unit) {
        try {
            task()
        } catch (e: Exception) {
            android.util.Log.w("GameBooster", "task failed", e)
        }
    }

    private fun notifyUser(message: String) {
        main.post { toast(message) }
    }

    private fun refreshStates() {
        val (wifi, bluetooth, recording) = booster.states()
        main.post {
            val changed = wifi != panel.wifiOn || bluetooth != panel.bluetoothOn ||
                recording != panel.recording
            panel.wifiOn = wifi
            panel.bluetoothOn = bluetooth
            panel.recording = recording
            if (changed) panel.refresh()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_STICKY
    }

    private fun tick() {
        if (shell == null) {
            setStatus("Shizuku tidak tersambung. Jalankan Shizuku.")
            connect()
            return
        }
        setStatus(
            if (Settings.canDrawOverlays(this)) "Menunggu game dibuka"
            else "Aktifkan izin 'Tampil di atas aplikasi lain' secara manual"
        )
        val awake = getSystemService(PowerManager::class.java).isInteractive
        val app = if (awake) foregroundApp() ?: return else null
        // Dialog milik sendiri terbuka di atas game: jangan anggap game ditutup.
        if (app == packageName) {
            dialogOpen = true
            return
        }
        val game = app?.takeIf { games.isGame(it) }

        if (game != activeGame) {
            endSession()
            if (game != null) startGame(game)
        } else if (game != null && !suppressed) {
            // Setelah dialog ditutup, gambar ulang agar crosshair baru terpakai.
            val redraw = dialogOpen
            dialogOpen = false
            main.post {
                if (redraw) panel.hide()
                if (!panel.isShown && Settings.canDrawOverlays(this)) panel.show()
            }
        }
        if (activeGame == null) return
        ticks++
        updateFps()
        maxTemp = maxOf(maxTemp, panel.temperature())
        updateCpu()
        checkHeat()
        checkBreak()
        checkBattery()
        guardRam()
        if (ticks % 4 == 0 && panel.isOpen) {
            background {
                val value = booster.ping()
                main.post { panel.ping = value }
                refreshStates()
            }
        }
    }

    private fun startGame(game: String) {
        activeGame = game
        booster.game = game
        gameStarted = SystemClock.elapsedRealtime()
        fpsSum = 0.0
        fpsCount = 0
        maxTemp = 0f
        startBattery = batteryLevel()
        nextBreak = gameStarted + breakMillis()
        applyActive()
        main.post {
            panel.game = label(game)
            panel.category = Category.of(game)
            panel.startSession()
            if (Settings.canDrawOverlays(this)) panel.show()
            toast("BOOST ${booster.mode.label}: ${label(game)}")
        }
        // Sekali saat game dibuka.
        background {
            val parts = mutableListOf<String>()
            if (booster.flag("kill")) parts.add(stopMessage(game))
            if (booster.flag("cache")) {
                val freed = booster.clearCaches(game)
                parts.add(if (freed == null) "cache tidak terbaca" else "cache %.1f MB dibersihkan".format(freed / 1024.0))
            }
            if (parts.isNotEmpty()) notifyUser(parts.joinToString(" · ").replaceFirstChar { it.uppercase() })
            if (booster.flag("dexopt") && booster.optimizeGame(game) == true) {
                notifyUser("Game dioptimalkan, loading berikutnya lebih cepat")
            }
        }
    }

    private fun stopMessage(game: String): String {
        val report = booster.forceStopOthers(game, protectedApps(this))
        return when {
            report == null -> "status aplikasi tidak terbaca, tidak ada yang ditutup"
            report.attempted == 0 -> "tidak ada aplikasi latar yang perlu ditutup"
            !report.verified -> "perintah tutup dikirim ke ${report.attempted} aplikasi"
            report.stopped == report.attempted -> "${report.stopped} aplikasi latar ditutup"
            else -> "${report.stopped} ditutup, ${report.attempted - report.stopped} hidup lagi sendiri"
        }
    }

    private fun stopBackground(game: String) {
        notifyUser(stopMessage(game).replaceFirstChar { it.uppercase() })
    }

    private fun availableMb(): Long {
        val info = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return info.availMem / 1_048_576L
    }

    private fun batteryLevel(): Int =
        registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0

    /** Tutup app latar + bersihkan cache (game aktif dilewati), lalu laporkan hasil nyata. */
    private fun ramBoost() {
        val game = activeGame ?: ""
        val before = availableMb()
        val stopped = stopMessage(game)
        val freed = booster.clearCaches(game)
        val cache = if (freed == null) "cache tidak terbaca" else "cache %.1f MB".format(freed / 1024.0)
        val after = availableMb()
        notifyUser("RAM Boost: $stopped · $cache · RAM bebas $before → $after MB")
    }

    private fun cleanCache(game: String) {
        val freed = booster.clearCaches(game)
        notifyUser(
            if (freed == null) "Ukuran cache tidak terbaca, tidak ada yang dihapus"
            else "Cache dibersihkan: %.1f MB".format(freed / 1024.0)
        )
    }

    private fun endSession() {
        val previous = activeGame ?: return
        activeGame = null
        fps.stop()
        booster.stopRecording()
        booster.restore()
        booster.game = null
        saveHistory(previous, (SystemClock.elapsedRealtime() - gameStarted) / 1000)
        main.post { panel.hide() }
    }

    private fun saveHistory(game: String, seconds: Long) {
        val avg = if (fpsCount > 0) "%.0f".format(fpsSum / fpsCount) else "-"
        val used = maxOf(startBattery - batteryLevel(), 0)
        val entry = "${System.currentTimeMillis()}|${label(game).replace('|', ' ')}|$seconds|$avg|%.0f|$used".format(maxTemp)
        val old = booster.prefs.getString("history", "")!!.lines().filter { it.isNotBlank() }
        booster.prefs.edit()
            .putString("history", (listOf(entry) + old).take(20).joinToString("\n"))
            .apply()
    }

    private fun applyActive() {
        val game = activeGame ?: return
        val result = booster.apply(game)
        main.post { panel.gameModeStatus = result }
    }

    /** FPS diukur hanya jika terlihat (panel terbuka atau mini FPS aktif). */
    private fun updateFps() {
        val game = activeGame
        if (game == null || (!panel.isOpen && !booster.flag("mini"))) {
            fps.stop()
            return
        }
        // Baca tiap 2 detik: dumpsys SurfaceFlinger cukup berat untuk dipanggil terus.
        if (ticks % 2 != 0) return
        val value = fps.read(game)
        if (value != null) {
            fpsSum += value
            fpsCount++
        }
        main.post { panel.fps = value }
    }

    /** CPU dibaca tiap 3 detik, hanya saat angkanya terlihat. */
    private fun updateCpu() {
        if (ticks % 3 != 0 || (!panel.isOpen && !booster.flag("mini"))) return
        val value = booster.cpuPercent()
        main.post { panel.cpu = value }
    }

    private fun checkHeat() {
        if (!booster.flag("heat")) return
        val limit = booster.prefs.getInt("heat_limit", 43)
        val temperature = panel.temperature()
        if (temperature >= limit && !hotWarned) {
            hotWarned = true
            notifyUser("Baterai panas: $temperature°C. Istirahat dulu.")
        } else if (temperature < limit - 2) {
            hotWarned = false
        }
    }

    /** Tiap ~1 menit: jika RAM bebas tipis, bersihkan latar lagi supaya game tidak dimatikan sistem. */
    private fun guardRam() {
        if (!booster.flag("ramguard") || ticks % 60 != 0) return
        val game = activeGame ?: return
        if (availableMb() >= 600) return
        background {
            val before = availableMb()
            booster.forceStopOthers(game, protectedApps(this))
            booster.clearCaches(game)
            notifyUser("Jaga RAM: bebas $before → ${availableMb()} MB")
        }
    }

    private fun checkBattery() {
        if (!booster.flag("lowbat")) return
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 100)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (level <= 15 && !charging && !lowBatteryWarned) {
            lowBatteryWarned = true
            notifyUser("Baterai tinggal $level%. Colok charger.")
        } else if (level > 20 || charging) {
            lowBatteryWarned = false
        }
    }

    private fun breakMillis() = booster.prefs.getInt("break_min", 60) * 60_000L

    private fun checkBreak() {
        if (!booster.flag("break") || SystemClock.elapsedRealtime() < nextBreak) return
        nextBreak = SystemClock.elapsedRealtime() + breakMillis()
        notifyUser("Sudah lama bermain. Istirahatkan mata sebentar.")
    }

    /** Sembunyikan overlay dulu supaya tidak ikut terfoto. */
    private fun takeScreenshot() {
        suppressed = true
        panel.hide()
        io.postDelayed({
            var ok = false
            safely { ok = booster.screenshot() }
            suppressed = false
            notifyUser(if (ok) "Tersimpan di Pictures/GameBooster" else "Screenshot gagal")
        }, 400)
    }

    private fun setStatus(text: String) {
        if (text == status) return
        status = text
        getSystemService(NotificationManager::class.java).notify(1, notification(text))
    }

    private fun connect() {
        if (binding || !Shizuku.pingBinder()) return
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return
        binding = true
        Shizuku.bindUserService(shizukuArgs, connection)
    }

    /** Beri izin overlay, akses penggunaan, dan notifikasi lewat Shizuku agar user tidak perlu buka Settings. */
    private fun grantSelf() {
        val sh = shell ?: return
        sh.exec("appops set $packageName SYSTEM_ALERT_WINDOW allow")
        sh.exec("appops set $packageName GET_USAGE_STATS allow")
        if (Build.VERSION.SDK_INT >= 33) {
            sh.exec("pm grant $packageName android.permission.POST_NOTIFICATIONS")
        }
    }

    /** Utama: dumpsys lewat Shizuku. Cadangan: akses penggunaan. */
    private fun foregroundApp(): String? {
        val line = shell?.exec(
            "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -1"
        ) ?: return null
        return Regex(" ([A-Za-z0-9_.]+)/").find(line)?.groupValues?.get(1) ?: fromUsageStats()
    }

    @Suppress("DEPRECATION")
    private fun fromUsageStats(): String? {
        val now = System.currentTimeMillis()
        val from = if (usageSince == 0L) now - 3_600_000 else usageSince
        val events = getSystemService(UsageStatsManager::class.java).queryEvents(from, now)
        val event = UsageEvents.Event()
        while (events != null && events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) usageApp = event.packageName
        }
        usageSince = now
        return usageApp
    }

    private fun label(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun startAsForeground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("booster", "Game Booster", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = notification("Menunggu game dibuka")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
    }

    private fun notification(text: String): Notification {
        val manage = PendingIntent.getActivity(
            this, 1,
            Intent(this, GamesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val keep = PendingIntent.getActivity(
            this, 3,
            Intent(this, ToolsActivity::class.java)
                .putExtra(ToolsActivity.PAGE, ToolsActivity.EXCLUDE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 2,
            Intent(this, BoosterService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, "booster")
            .setSmallIcon(R.drawable.ic_boost)
            .setContentTitle("Game Booster")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Kelola game", manage).build())
            .addAction(Notification.Action.Builder(null, "Pengecualian", keep).build())
            .addAction(Notification.Action.Builder(null, "Matikan", stop).build())
            .build()
    }

    override fun onDestroy() {
        panel.hide()
        worker.removeCallbacksAndMessages(null)
        worker.post {
            safely {
                endSession()
                booster.restore()
                if (shell != null) Shizuku.unbindUserService(shizukuArgs, connection, true)
            }
        }
        ioThread.quitSafely()
        thread.quitSafely()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "stop"
    }
}
