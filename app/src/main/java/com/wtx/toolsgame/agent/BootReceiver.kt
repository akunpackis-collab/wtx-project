package com.wtx.toolsgame.agent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!ctx.getSharedPreferences("wtx_settings", Context.MODE_PRIVATE).getBoolean("autostart", true)) return
        // Android 12+ dapat menolak start foreground service dari background; kegagalan ditangani diam-diam
        // dan Agent akan dimulai saat aplikasi dibuka berikutnya.
        runCatching { AgentService.start(ctx) }
    }
}
