package com.example.gamebooster

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.provider.AlarmClock
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager

/** Aplikasi yang tidak boleh dipaksa berhenti. */
fun protectedApps(context: Context): Set<String> {
    val pm = context.packageManager
    val result = mutableSetOf<String>()
    val prefs = context.getSharedPreferences("booster", Context.MODE_PRIVATE)
    result.addAll(prefs.getStringSet("keep", Booster.DEFAULT_KEEP)!!)

    // Keyboard dan layanan aksesibilitas yang aktif.
    for (key in listOf(Settings.Secure.DEFAULT_INPUT_METHOD, "enabled_accessibility_services")) {
        Settings.Secure.getString(context.contentResolver, key)
            ?.split(':')
            ?.forEach { result.add(it.substringBefore('/')) }
    }
    // Launcher, jam/alarm, dan VPN.
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    pm.queryIntentActivities(home, 0).forEach { result.add(it.activityInfo.packageName) }
    pm.queryIntentActivities(Intent(AlarmClock.ACTION_SHOW_ALARMS), 0)
        .forEach { result.add(it.activityInfo.packageName) }
    pm.queryIntentServices(Intent(VpnService.SERVICE_INTERFACE), 0)
        .forEach { result.add(it.serviceInfo.packageName) }

    Telephony.Sms.getDefaultSmsPackage(context)?.let { result.add(it) }
    context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let { result.add(it) }
    result.addAll(recentlyUsed(context))
    return result
}

/** Aplikasi yang dipakai dalam 5 menit terakhir (butuh akses penggunaan). */
private fun recentlyUsed(context: Context): List<String> {
    val now = System.currentTimeMillis()
    val since = now - 5 * 60_000L
    return context.getSystemService(UsageStatsManager::class.java)
        .queryUsageStats(UsageStatsManager.INTERVAL_DAILY, since, now)
        .orEmpty()
        .filter { it.lastTimeUsed >= since }
        .map { it.packageName }
}
