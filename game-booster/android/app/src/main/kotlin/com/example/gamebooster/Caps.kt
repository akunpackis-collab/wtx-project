package com.example.gamebooster

/** Hasil pemeriksaan kemampuan HP lewat Shizuku. Fitur yang tidak didukung disembunyikan. */
object Caps {
    @Volatile var ready = false
    @Volatile var gameMode = false
    @Volatile var wifiLowLatency = false
    @Volatile var haptic = false
    @Volatile var touchSounds = false
    @Volatile var powerSaver = false
    @Volatile var nightLight = false
    @Volatile var gpuDriver = false
    @Volatile var adaptiveBattery = false

    fun probe(exec: (String) -> String, sdk: Int) {
        try {
            val help = exec("cmd game help")
            gameMode = sdk >= 31 && help.isNotBlank() && !help.contains("can't find service", true)
            wifiLowLatency = exec("cmd wifi help").contains("force-low-latency-mode")
            haptic = isSet(exec("settings get system haptic_feedback_enabled"))
            touchSounds = isSet(exec("settings get system sound_effects_enabled"))
            powerSaver = isSet(exec("settings get global low_power"))
            nightLight = isSet(exec("settings get secure night_display_activated"))
            val driver = Regex("gamedriver|updatable_driver|gpudriver|angle", RegexOption.IGNORE_CASE)
            gpuDriver = exec("pm list packages").lineSequence().any { driver.containsMatchIn(it) }
            adaptiveBattery = isSet(exec("settings get global adaptive_battery_management_enabled"))
            ready = true
        } catch (e: Exception) {
            android.util.Log.w("GameBooster", "probe failed", e)
        }
    }

    private fun isSet(value: String) = value.isNotBlank() && value != "null"
}
