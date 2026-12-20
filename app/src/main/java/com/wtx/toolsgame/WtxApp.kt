package com.wtx.toolsgame

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.wtx.toolsgame.monitor.Metrics
import kotlinx.coroutines.flow.MutableStateFlow

class WtxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("boost", "WTX Boost", NotificationManager.IMPORTANCE_MIN))
    }

    companion object {
        /** Metrik terbaru dari sesi game; dibaca panel melayang. */
        val metrics = MutableStateFlow(Metrics())
        /** Status boost terakhir (teks singkat untuk panel). */
        val boostStatus = MutableStateFlow("Menunggu game dibuka")
    }
}
