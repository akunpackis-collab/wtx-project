package com.wtx.toolsgame

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.wtx.toolsgame.monitor.Metrics
import kotlinx.coroutines.flow.MutableStateFlow

class WtxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("boost", "WTX Boost", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel("alert", "Peringatan suhu & rehat", NotificationManager.IMPORTANCE_HIGH))
    }

    companion object {
        val metrics = MutableStateFlow(Metrics())
        val boostStatus = MutableStateFlow("Menunggu game dibuka")
    }
}
