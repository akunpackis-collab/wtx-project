package com.wtx.toolsgame.boost

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        // Android dapat menolak start foreground service dari background; bila gagal,
        // layanan dimulai saat aplikasi dibuka berikutnya.
        runCatching { BoostService.start(ctx) }
    }
}
