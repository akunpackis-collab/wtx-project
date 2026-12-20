package com.wtx.toolsgame

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.wtx.toolsgame.device.DeviceInfo
import com.wtx.toolsgame.monitor.Metrics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class AgentState(
    val mode: String = "Idle",
    val gamePkg: String? = null,
    val gameLabel: String? = null,
    val lastResult: String = "Belum ada optimasi",
)

class WtxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("agent", "WTX Agent", NotificationManager.IMPORTANCE_MIN))
    }

    companion object {
        lateinit var instance: WtxApp; private set
        val metrics = MutableStateFlow(Metrics())
        val agent = MutableStateFlow(AgentState())
        val device = MutableStateFlow<DeviceInfo?>(null)
        val metricsFlow: StateFlow<Metrics> get() = metrics
    }
}
