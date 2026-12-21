package com.wtx.toolsgame.boost

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Display
import android.view.WindowManager
import android.widget.Toast
import com.wtx.toolsgame.WtxApp
import com.wtx.toolsgame.core.Guard
import com.wtx.toolsgame.core.NativeCore
import com.wtx.toolsgame.core.Privileged
import com.wtx.toolsgame.games.GameStore
import com.wtx.toolsgame.monitor.Metrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Menerapkan boost sesuai profil game. Setiap perubahan sistem lewat [Guard] sehingga selalu
 * bisa dikembalikan saat game ditutup.
 */
class Engine(private val ctx: Context, private val scope: CoroutineScope) {

    val guard = Guard(ctx)
    val profiles = Profiles(ctx)
    private val booster = Booster(ctx)
    private val main = Handler(Looper.getMainLooper())

    @Volatile var game: String? = null
    @Volatile var recording = false
    private var throttled = false
    private var rehatEnd = 0L
    private var lastTempAlert = 0L
    private var notifId = 100

    fun label(pkg: String): String = runCatching {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    fun toast(msg: String) { main.post { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() } }

    fun note(pkg: String, text: String) {
        WtxApp.boostStatus.value = text
        History.add(ctx, label(pkg), text)
    }

    // ---------------- siklus game ----------------

    suspend fun onGameStart(pkg: String) {
        game = pkg
        throttled = false
        val excluded = GameStore.excluded(ctx)

        note(pkg, booster.boost(pkg) { WtxApp.boostStatus.value = it })

        applyMode(pkg, profiles.int(pkg, K.MODE))
        applyFps(pkg, profiles.int(pkg, K.FPS))
        for (name in SHELL_TOGGLES) if (profiles.bool(pkg, name)) applyFeature(pkg, name, true)

        if (profiles.bool(pkg, K.FORCE)) note(pkg, booster.forceClose(pkg, excluded))
        if (profiles.bool(pkg, K.CACHE)) {
            // Ditunda agar tidak berebut disk dengan loading game.
            scope.launch {
                delay(25_000)
                if (game == pkg) note(pkg, booster.autoCache(pkg, GameStore.excluded(ctx)))
            }
        }
        if (profiles.bool(pkg, K.REHAT)) startRehat(profiles.int(pkg, K.REHATV))
    }

    suspend fun onGameEnd() {
        game = null
        rehatEnd = 0
        recording = false
        guard.restoreAll()
        WtxApp.boostStatus.value = "Menunggu game dibuka"
    }

    /** Dipanggil tiap 2 dtk saat game aktif. */
    fun tick(m: Metrics) {
        val g = game ?: return
        val t = m.tempC
        val now = System.currentTimeMillis()
        if (t != null && profiles.bool(g, K.TEMP)) {
            val lim = profiles.int(g, K.TEMPV)
            if (t >= lim && now - lastTempAlert > 120_000) {
                lastTempAlert = now
                alert("Suhu tinggi", "${t.toInt()}°C (batas $lim°C)")
            }
        }
        if (!throttled && NativeCore.throttle(t, profiles.int(g, K.MODE))) {
            throttled = true
            scope.launch {
                applyMode(g, 1)
                note(g, "Suhu ${t?.toInt()}°C: mode diturunkan ke SEIMBANG")
            }
        }
        if (rehatEnd in 1..now) {
            rehatEnd = 0
            profiles.setBool(g, K.REHAT, false)
            alert("Waktunya rehat", "Kamu sudah bermain cukup lama.")
        }
    }

    private fun alert(title: String, text: String) {
        runCatching {
            ctx.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createOneShot(600, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        toast("$title: $text")
        val n = Notification.Builder(ctx, "alert")
            .setContentTitle(title).setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_alert).setAutoCancel(true).build()
        ctx.getSystemService(NotificationManager::class.java).notify(notifId++, n)
    }

    // ---------------- TURBO ----------------

    /** 0 hemat, 1 seimbang, 2 performa. Butuh Android 12+. */
    suspend fun applyMode(pkg: String, mode: Int): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        val name = when (mode) { 0 -> "battery"; 2 -> "performance"; else -> "standard" }
        val ok = guard.change("game:$pkg", "cmd game mode $name $pkg",
            "cmd game reset $pkg || cmd game mode standard $pkg")
        val m = WtxApp.metrics.value
        if (mode == 2 && NativeCore.fixedPerfOk(m.tempC, m.batteryPercent)) {
            guard.change("perf:fixed", "cmd power set-fixed-performance-mode-enabled true",
                "cmd power set-fixed-performance-mode-enabled false")
        } else guard.restoreKey("perf:fixed")
        return ok
    }

    /** Batas FPS lewat Game Mode (Android 13+). 0 = tanpa batas. Berlaku pada mode PERFORMA dan HEMAT. */
    suspend fun applyFps(pkg: String, fps: Int): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        if (fps <= 0) {
            val ok = guard.restoreKey("fps:$pkg")
            applyMode(pkg, profiles.int(pkg, K.MODE)) // reset menghapus mode; pasang lagi
            return ok
        }
        val a = guard.change("fps:$pkg", "cmd game set --mode performance --fps $fps $pkg", "cmd game reset $pkg")
        guard.change("fps:$pkg", "cmd game set --mode battery --fps $fps $pkg", "cmd game reset $pkg")
        return a
    }

    fun fpsOptions(): List<Int> {
        val d = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val rates = d.supportedModes.map { it.refreshRate.roundToInt() }.toMutableSet()
        rates.add(30); rates.add(60)
        return listOf(0) + rates.filter { it in 30..165 }.sorted()
    }

    private val simple: Map<String, List<Triple<String, String, String>>> = mapOf(
        K.SILENT to listOf(Triple("global", "zen_mode", "1")),
        K.POPUP to listOf(Triple("global", "heads_up_notifications_enabled", "0")),
        K.TOUCH to listOf(Triple("system", "show_touches", "1")),
        K.NOANIM to listOf(
            Triple("global", "window_animation_scale", "0"),
            Triple("global", "transition_animation_scale", "0"),
            Triple("global", "animator_duration_scale", "0"),
        ),
        K.LBRIGHT to listOf(Triple("system", "screen_brightness_mode", "0")),
    )

    val SHELL_TOGGLES = listOf(K.PING, K.PRIORITY, K.SILENT, K.POPUP, K.TOUCH, K.NOANIM, K.LBRIGHT, K.LROT)

    suspend fun applyFeature(pkg: String, name: String, on: Boolean): Boolean = when (name) {
        K.PING -> ping(pkg, on)
        K.PRIORITY -> priority(pkg, on)
        K.LROT -> lockRotation(on)
        else -> {
            var ok = true
            for ((ns, k, v) in simple[name].orEmpty())
                ok = (if (on) guard.putSetting(ns, k, v) else guard.restoreKey("$ns:$k")) && ok
            ok
        }
    }

    /** Data Saver (menahan data latar di jaringan seluler) + whitelist game + matikan scan Wi-Fi latar. */
    private suspend fun ping(pkg: String, on: Boolean): Boolean {
        if (!on) {
            guard.restoreKey("ping:ds"); guard.restoreKey("ping:wl")
            return guard.restoreKey("global:wifi_scan_always_enabled")
        }
        val st = Privileged.exec("cmd netpolicy get restrict-background")
        if (st.ok && !st.out.contains("enabled", ignoreCase = true))
            guard.change("ping:ds", "cmd netpolicy set restrict-background true", "cmd netpolicy set restrict-background false")
        val uid = NativeCore.uidOf(Privileged.exec("cmd package list packages -U $pkg").out, pkg)
        if (uid != null) guard.change("ping:wl", "cmd netpolicy add restrict-background-whitelist $uid",
            "cmd netpolicy remove restrict-background-whitelist $uid")
        return guard.putSetting("global", "wifi_scan_always_enabled", "0")
    }

    /** Bebas hemat baterai (deviceidle whitelist) + standby bucket ACTIVE. Bukan prioritas CPU. */
    private suspend fun priority(pkg: String, on: Boolean): Boolean {
        if (!on) { guard.restoreKey("idle:$pkg"); return guard.restoreKey("bucket:$pkg") }
        val wl = Privileged.exec("cmd deviceidle whitelist")
        if (wl.ok && !wl.out.contains(",$pkg,"))
            guard.change("idle:$pkg", "cmd deviceidle whitelist +$pkg", "cmd deviceidle whitelist -$pkg")
        val b = Privileged.exec("am get-standby-bucket $pkg").out.trim().toIntOrNull()
        return if (b != null) guard.change("bucket:$pkg", "am set-standby-bucket $pkg active", "am set-standby-bucket $pkg $b") else false
    }

    @Suppress("DEPRECATION")
    private suspend fun lockRotation(on: Boolean): Boolean {
        if (!on) { guard.restoreKey("system:user_rotation"); return guard.restoreKey("system:accelerometer_rotation") }
        val rot = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        return guard.putSetting("system", "user_rotation", rot.toString()) &&
            guard.putSetting("system", "accelerometer_rotation", "0")
    }

    suspend fun setBrightness(v: Int): Boolean =
        guard.putSetting("system", "screen_brightness_mode", "0") &&
            guard.putSetting("system", "screen_brightness", v.coerceIn(1, 255).toString())

    // ---------------- ALAT ----------------

    suspend fun screenshot(): String {
        val dir = "/storage/emulated/0/Pictures/WTX"
        val f = "$dir/shot_${System.currentTimeMillis()}.png"
        val r = Privileged.exec("mkdir -p $dir && screencap -p $f && am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://$f", 20_000)
        return if (r.ok) "Screenshot tersimpan di Pictures/WTX" else "Screenshot gagal (butuh Shizuku/Root)"
    }

    /** Rekam layar tanpa suara, maksimal 3 menit. */
    suspend fun toggleRecording(): String {
        if (recording) {
            Privileged.exec("pkill -SIGINT screenrecord")
            recording = false
            return "Rekaman dihentikan (Movies/WTX)"
        }
        val dir = "/storage/emulated/0/Movies/WTX"
        val r = Privileged.exec("mkdir -p $dir; nohup screenrecord --time-limit 180 $dir/rec_${System.currentTimeMillis()}.mp4 >/dev/null 2>&1 &", 10_000)
        if (!r.ok) return "Rekam gagal (butuh Shizuku/Root)"
        recording = true
        scope.launch { delay(185_000); recording = false }
        return "Merekam… maksimal 3 menit"
    }

    suspend fun isOn(key: String): Boolean = Privileged.exec("settings get global $key").out.trim().let { it == "1" || it == "2" }

    suspend fun toggleRadio(kind: String): Boolean {
        val key = if (kind == "wifi") "wifi_on" else "bluetooth_on"
        val now = isOn(key)
        Privileged.exec("svc $kind ${if (now) "disable" else "enable"}")
        return !now
    }

    suspend fun cleanRamNow(): String =
        booster.boost(game ?: "") { WtxApp.boostStatus.value = it }.also { note(game ?: "", it) }
    suspend fun cleanCacheNow(): String = booster.autoCache(game ?: "", GameStore.excluded(ctx)).also { note(game ?: "", it) }

    // ---------------- rehat ----------------

    fun startRehat(minutes: Int) { rehatEnd = System.currentTimeMillis() + minutes * 60_000L }
    fun stopRehat() { rehatEnd = 0 }
    fun rehatRemainingMin(): Int = if (rehatEnd == 0L) 0 else ((rehatEnd - System.currentTimeMillis()) / 60_000L).toInt().coerceAtLeast(0) + 1
}
