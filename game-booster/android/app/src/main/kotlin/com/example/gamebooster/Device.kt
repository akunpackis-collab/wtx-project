package com.example.gamebooster

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import kotlin.math.roundToInt

/** Informasi HP, dipakai untuk menyembunyikan fitur yang tidak ada. */
class Device(context: Context) {
    val name: String = Build.MANUFACTURER.uppercase()
    val android: String = Build.VERSION.RELEASE
    val maxHz: Int = context.getSystemService(DisplayManager::class.java)
        .getDisplay(Display.DEFAULT_DISPLAY)
        .supportedModes.maxOf { it.refreshRate.roundToInt() }
    val hasWifi = context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)
    val hasBluetooth = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)

    /** RAM 4 GB ke bawah: animasi berulang dimatikan. */
    val lowEnd: Boolean = ActivityManager.MemoryInfo().let {
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(it)
        it.totalMem < 4_500_000_000L
    }

    /** Batas FPS butuh Android 13. Kosong berarti fiturnya disembunyikan. */
    val fpsLimits: List<Int> = when {
        Build.VERSION.SDK_INT < 33 -> emptyList()
        maxHz >= 120 -> listOf(30, 60, 120)
        maxHz >= 90 -> listOf(30, 45, 90)
        else -> listOf(30, 60)
    }
}
