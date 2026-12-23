package com.example.gamebooster

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs

enum class Mode(val label: String) { SAVER("HEMAT"), BALANCED("SEIMBANG"), BEAST("PERFORMA") }

/**
 * Menjalankan boost dan mengembalikannya. Nilai asli disimpan di disk supaya
 * tetap bisa dipulihkan walau service dimatikan sistem. Panggil dari thread latar.
 */
class Booster(private val context: Context, private val exec: (String) -> String) {
    val prefs = context.getSharedPreferences("booster", Context.MODE_PRIVATE)
    private val backup = context.getSharedPreferences("backup", Context.MODE_PRIVATE)
    val device = Device(context)

    /** Game yang sedang aktif, untuk profil per game. */
    @Volatile var game: String? = null

    var mode: Mode
        get() = Mode.valueOf(prefs.getString(profileKey("mode"), null)
            ?: prefs.getString("mode", Mode.BEAST.name)!!)
        set(value) = prefs.edit().putString(profileKey("mode"), value.name).apply()

    /** 0 = tanpa batas. */
    var fpsLimit: Int
        get() = prefs.getInt(profileKey("fps"), prefs.getInt("fps", 0))
        set(value) = prefs.edit().putInt(profileKey("fps"), value).apply()

    /** -1 = pertahankan kecerahan saat ini. */
    var brightness: Int
        get() = prefs.getInt("brightness_level", -1)
        set(value) = prefs.edit().putInt("brightness_level", value).apply()

    private fun profileKey(name: String): String {
        val current = game
        return if (current != null && flag("profile")) "$name:$current" else name
    }

    fun flag(key: String) = prefs.getBoolean(key, key in DEFAULT_ON)

    fun toggle(key: String) = prefs.edit().putBoolean(key, !flag(key)).apply()

    /** Terapkan setelan untuk game. Hasilnya status perintah mode game. */
    fun apply(pkg: String): String {
        if (!PACKAGE.matches(pkg)) return "nama paket tidak valid"
        restore()
        backup.edit().putString("pkg", pkg).commit()

        val limit = fpsLimit.takeIf { it in device.fpsLimits && (!Caps.ready || Caps.gameMode) } ?: 0
        val gameMode = when {
            mode == Mode.SAVER -> "battery"
            // Batas FPS Android hanya berlaku di mode performance/battery.
            mode == Mode.BEAST || limit > 0 -> "performance"
            else -> "standard"
        }
        if (limit > 0) {
            val old = exec("device_config get game_overlay $pkg")
            backup.edit().putString("overlay", old).commit()
            exec("device_config put game_overlay $pkg mode=2,fps=$limit:mode=3,fps=$limit")
        }
        val unsupported = Caps.ready && !Caps.gameMode
        val output = if (unsupported) "" else exec("cmd game mode $gameMode $pkg")
        val rejected = REJECTED.containsMatchIn(output)
        if (mode == Mode.BEAST) {
            backup.edit().putBoolean("fixed", true).commit()
            exec("cmd power set-fixed-performance-mode-enabled true")
        }
        // Kunci refresh rate hanya relevan di layar lebih dari 60 Hz.
        if (mode != Mode.SAVER && device.maxHz > 60 && flag("hz")) {
            put("system", "peak_refresh_rate", "${device.maxHz}.0")
            put("system", "min_refresh_rate", "${device.maxHz}.0")
        }
        if (flag("brightness")) {
            put("system", "screen_brightness_mode", "0")
            if (brightness >= 0) put("system", "screen_brightness", "$brightness")
        }
        if (flag("popup")) put("global", "heads_up_notifications_enabled", "0")
        if (flag("rotation")) put("system", "accelerometer_rotation", "0")
        if (flag("awake")) put("system", "screen_off_timeout", "1800000")
        if (flag("dnd") && exec("settings get global zen_mode") == "0") {
            backup.edit().putBoolean("dnd", true).commit()
            exec("cmd notification set_dnd priority")
        }
        if (flag("priority")) prioritize(pkg)
        if (flag("anim")) {
            for (name in listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")) {
                put("global", name, "0")
            }
        }
        // Hanya berpengaruh jika HP punya paket game driver; selain itu diabaikan sistem.
        if (flag("driver") && (!Caps.ready || Caps.gpuDriver)) {
            put("global", "game_driver_opt_in_apps", pkg)
            put("global", "updatable_driver_production_opt_in_apps", pkg)
        }
        if (Caps.ready) {
            if (flag("wifill") && Caps.wifiLowLatency) {
                backup.edit().putBoolean("wifill", true).commit()
                exec("cmd wifi force-low-latency-mode enabled")
            }
            if (flag("haptic") && Caps.haptic) put("system", "haptic_feedback_enabled", "0")
            if (flag("touchsound") && Caps.touchSounds) put("system", "sound_effects_enabled", "0")
            if (flag("lowpower") && Caps.powerSaver) put("global", "low_power", "0")
            if (flag("adaptive") && Caps.adaptiveBattery) put("global", "adaptive_battery_management_enabled", "0")
            if (flag("night") && Caps.nightLight) put("secure", "night_display_activated", "0")
        }
        if (flag("scan")) {
            put("global", "wifi_scan_always_enabled", "0")
            put("global", "ble_scan_always_enabled", "0")
        }
        if (flag("pingboost")) saveNetwork(pkg)
        return when {
            unsupported -> "tidak didukung HP"
            rejected -> "ditolak HP"
            else -> "terkirim"
        }
    }

    private fun prioritize(pkg: String) {
        exec("am set-standby-bucket $pkg active")
        if (!exec("cmd deviceidle whitelist").contains(",$pkg,")) {
            backup.edit().putBoolean("idle", true).commit()
            exec("cmd deviceidle whitelist +$pkg")
        }
    }

    /** Batasi data latar aplikasi lain (berlaku di jaringan berkuota/data seluler). */
    private fun saveNetwork(pkg: String) {
        if (!exec("cmd netpolicy get restrict-background").endsWith("disabled")) return
        val uid = try {
            context.packageManager.getApplicationInfo(pkg, 0).uid
        } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
            return
        }
        backup.edit().putInt("netuid", uid).commit()
        exec("cmd netpolicy add restrict-background-whitelist $uid")
        exec("cmd netpolicy set restrict-background true")
    }

    fun restore() {
        val pkg = backup.getString("pkg", null) ?: return
        exec("cmd game mode standard $pkg")
        backup.getString("overlay", null)?.let { old ->
            if (old != "null" && OVERLAY.matches(old)) {
                exec("device_config put game_overlay $pkg $old")
            } else {
                exec("device_config delete game_overlay $pkg")
            }
        }
        if (backup.getBoolean("fixed", false)) {
            exec("cmd power set-fixed-performance-mode-enabled false")
        }
        if (backup.getBoolean("dnd", false)) exec("cmd notification set_dnd off")
        if (backup.getBoolean("wifill", false)) exec("cmd wifi force-low-latency-mode disabled")
        if (backup.getBoolean("idle", false)) exec("cmd deviceidle whitelist -$pkg")
        val uid = backup.getInt("netuid", -1)
        if (uid >= 0) {
            exec("cmd netpolicy set restrict-background false")
            exec("cmd netpolicy remove restrict-background-whitelist $uid")
        }
        for ((key, value) in backup.all) {
            if (!key.startsWith("set:")) continue
            val (_, namespace, name) = key.split(":")
            val old = value as String
            if (old == "null") exec("settings delete $namespace $name")
            else if (SAFE.matches(old)) exec("settings put $namespace $name $old")
        }
        backup.edit().clear().commit()
    }

    private fun put(namespace: String, name: String, value: String) {
        val old = exec("settings get $namespace $name")
        backup.edit().putString("set:$namespace:$name", old).commit()
        exec("settings put $namespace $name $value")
    }

    // ---- Alat sekali jalan ----

    /** Kompilasi ulang game (speed-profile) agar loading lebih cepat; paling sering seminggu sekali. */
    fun optimizeGame(pkg: String): Boolean? {
        if (!PACKAGE.matches(pkg)) return null
        val key = "dexopt:$pkg"
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(key, 0L) < 7L * 24 * 3600 * 1000) return null
        val output = exec("cmd package compile -m speed-profile -f $pkg")
        if (!output.contains("Success", ignoreCase = true)) return false
        prefs.edit().putLong(key, now).apply()
        return true
    }

    fun thirdPartyApps(): List<String> = exec("pm list packages -3").lineSequence()
        .map { it.removePrefix("package:").trim() }
        .filter { PACKAGE.matches(it) }
        .toList()

    /**
     * Hapus cache di penyimpanan bersama milik aplikasi lain; game aktif dilewati.
     * Hasil: KB yang benar-benar berkurang, atau null jika tidak bisa diukur.
     */
    fun clearCaches(activeGame: String): Long? {
        val skip = setOf(activeGame, context.packageName, SHIZUKU)
        val folders = thirdPartyApps().filter { it !in skip }
            .joinToString(" ") { "/sdcard/Android/data/$it/cache/*" }
        if (folders.isEmpty()) return 0
        val before = cacheSize(folders) ?: return null
        exec("rm -rf $folders")
        val after = cacheSize(folders) ?: 0
        return maxOf(before - after, 0)
    }

    private fun cacheSize(folders: String): Long? {
        val output = exec("du -skc $folders 2>/dev/null | tail -n 1")
        return Parsers.totalKilobytes(output)
    }

    data class StopReport(val attempted: Int, val stopped: Int, val verified: Boolean)

    /**
     * Paksa berhenti aplikasi pihak ketiga yang benar-benar sedang berjalan, lalu
     * periksa ulang berapa yang betul-betul mati. Null: status aplikasi tidak
     * terbaca, jadi tidak ada yang ditutup.
     */
    fun forceStopOthers(activeGame: String, protected: Set<String>): StopReport? {
        val services = Parsers.foregroundServices(
            exec("dumpsys activity services | grep -E 'ServiceRecord[{]|isForeground='")
        )
        // Service kita sendiri pasti foreground; kalau tidak terbaca, format ROM berbeda.
        if (context.packageName !in services) return null
        val visible = Parsers.resumedApps(exec("dumpsys activity activities | grep ResumedActivity"))
        val keep = protected + services + visible + setOf(activeGame, context.packageName, SHIZUKU)
        val running = runningPackages()
        val candidates = thirdPartyApps().filter { it !in keep }
        val targets = if (running.isEmpty()) candidates else candidates.filter { it in running }
        if (targets.isEmpty()) return StopReport(0, 0, running.isNotEmpty())
        exec(targets.joinToString("; ") { "am force-stop $it" })
        if (running.isEmpty()) return StopReport(targets.size, targets.size, false)
        exec("sleep 1")
        val after = runningPackages()
        return StopReport(targets.size, targets.count { it !in after }, true)
    }

    private fun runningPackages(): Set<String> = Parsers.runningPackages(exec("ps -A -o NAME"))

    private fun freeBytes() = StatFs(Environment.getDataDirectory().path).availableBytes

    private var lastCpu: Pair<Long, Long>? = null

    /** Persentase CPU sejak pembacaan sebelumnya. */
    fun cpuPercent(): Int? {
        val now = Parsers.cpuTimes(exec("head -n 1 /proc/stat")) ?: return null
        val before = lastCpu
        lastCpu = now
        return before?.let { Parsers.cpuPercent(it, now) }
    }

    fun screenshot(): Boolean {
        val file = "$SHOTS/shot_${System.currentTimeMillis()}.png"
        val ok = exec("mkdir -p $SHOTS && screencap -p $file && echo OK").endsWith("OK")
        if (ok) scan(file)
        return ok
    }

    fun isRecording() = exec("pidof screenrecord").isNotBlank()

    fun startRecording() {
        val file = "$SHOTS/rec_${System.currentTimeMillis()}.mp4"
        prefs.edit().putString("recording", file).apply()
        exec("mkdir -p $SHOTS; screenrecord --time-limit 180 $file >/dev/null 2>&1 &")
    }

    fun stopRecording() {
        val file = prefs.getString("recording", null) ?: return
        exec("pkill -2 -x screenrecord; sleep 1")
        scan(file)
        prefs.edit().remove("recording").apply()
    }

    private fun scan(file: String) {
        exec("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://$file")
    }

    /** Wi-Fi, Bluetooth, dan status rekam dalam satu panggilan shell. */
    fun states(): Triple<Boolean, Boolean, Boolean> {
        val lines = exec(
            "settings get global wifi_on; settings get global bluetooth_on; pidof screenrecord; echo END"
        ).lines().map { it.trim() }
        val wifi = lines.getOrNull(0)?.let { it != "0" && it != "null" } ?: false
        val bluetooth = lines.getOrNull(1) == "1"
        val recording = lines.getOrNull(2)?.let { it.isNotEmpty() && it != "END" } ?: false
        return Triple(wifi, bluetooth, recording)
    }

    fun wifiOn() = exec("settings get global wifi_on").let { it != "0" && it != "null" }

    fun bluetoothOn() = exec("settings get global bluetooth_on") == "1"

    fun setWifi(on: Boolean) {
        exec("svc wifi ${if (on) "enable" else "disable"}")
    }

    fun setBluetooth(on: Boolean) {
        val action = if (on) "enable" else "disable"
        if (Build.VERSION.SDK_INT >= 31) exec("cmd bluetooth_manager $action")
        else exec("svc bluetooth $action")
    }

    var pingHost: String
        get() = prefs.getString("host", "1.1.1.1")!!
        set(value) = prefs.edit().putString("host", value).apply()

    fun ping(): Int? {
        val host = pingHost.takeIf { HOST.matches(it) } ?: return null
        return Regex("time=([0-9.]+)").find(exec("ping -c 1 -W 1 $host"))
            ?.groupValues?.get(1)?.toFloatOrNull()?.toInt()
    }

    companion object {
        const val SHIZUKU = "moe.shizuku.privileged.api"
        val HOST = Regex("[A-Za-z0-9][A-Za-z0-9.-]{0,200}")
        val DEFAULT_KEEP = setOf("com.whatsapp", "com.whatsapp.w4b")
        private const val SHOTS = "/sdcard/Pictures/GameBooster"
        private val DEFAULT_ON = setOf(
            "brightness", "dnd", "heat", "profile", "priority", "pingboost", "cache", "kill", "anim", "driver", "wifill", "hz", "lowbat", "dexopt", "ramguard",
        )
        private val PACKAGE = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
        private val SAFE = Regex("[A-Za-z0-9_.,:=-]+")
        private val OVERLAY = Regex("[A-Za-z0-9=,:._-]+")
        private val REJECTED =
            Regex("error|exception|unknown|not supported|invalid", RegexOption.IGNORE_CASE)
    }
}
