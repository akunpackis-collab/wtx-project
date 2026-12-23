package com.example.gamebooster

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import rikka.shizuku.Shizuku

/** Tanpa tampilan: hanya meminta izin Shizuku, menyalakan service, lalu menutup diri. */
class LaunchActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var requested = false

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { _, result ->
            if (result == PackageManager.PERMISSION_GRANTED) start()
            else explain(
                "Izin Shizuku ditolak. Buka aplikasi Shizuku > Aplikasi yang diizinkan, " +
                    "aktifkan Game Booster, lalu buka lagi."
            )
        }

    private val binderListener = Shizuku.OnBinderReceivedListener { checkPermission() }

    private val timeout: Runnable = Runnable { explain(
        "Shizuku belum aktif. Pasang Shizuku, mulai lewat Wireless debugging " +
            "(Android 11+) atau ADB, lalu buka Game Booster lagi."
    ) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        handler.postDelayed(timeout, 5000)
        Shizuku.addBinderReceivedListenerSticky(binderListener)
    }

    private fun checkPermission() {
        handler.removeCallbacks(timeout)
        when {
            Shizuku.isPreV11() -> explain("Versi Shizuku terlalu lama. Perbarui Shizuku.")
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> start()
            Shizuku.shouldShowRequestPermissionRationale() ->
                explain(
                    "Izin ditolak. Buka Shizuku > Aplikasi yang diizinkan, aktifkan Game Booster."
                )
            !requested -> {
                requested = true
                Shizuku.requestPermission(1)
            }
        }
    }

    private fun start() {
        startForegroundService(Intent(this, BoosterService::class.java))
        close("Game Booster aktif")
    }

    private fun explain(message: String) {
        handler.removeCallbacks(timeout)
        if (isFinishing) return
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Game Booster")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .setOnDismissListener { finish() }
            .show()
    }

    private fun close(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeout)
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }
}
