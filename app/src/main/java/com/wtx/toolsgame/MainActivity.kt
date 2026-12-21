package com.wtx.toolsgame

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.wtx.toolsgame.boost.BoostService
import com.wtx.toolsgame.core.AccessMethod
import com.wtx.toolsgame.core.Privileged
import com.wtx.toolsgame.device.UsageAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import kotlin.math.min

/**
 * Tanpa dashboard. Membuka aplikasi = meminta izin yang belum diberikan satu per satu, termasuk dialog
 * resmi Shizuku. Setelah lengkap, layanan boost dimulai dan layar ini menutup sendiri.
 */
class MainActivity : Activity() {

    private class Perm(val key: String, val title: String, val desc: String, val granted: Boolean, val action: String, val request: () -> Unit)

    private val scope = MainScope()
    private val asked = mutableSetOf<String>()
    private var done = false
    private var skipAccess = false
    private lateinit var list: LinearLayout
    private val dp by lazy { resources.displayMetrics.density }
    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refresh() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bg = Color.parseColor("#FF100A0C")
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        val width = min((560 * dp).toInt(), resources.displayMetrics.widthPixels)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (40 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())
        }
        col.addView(label("WTX Tools Game", 24f, "#FFE53935", true))
        col.addView(label("Izinkan akses berikut. Setelah lengkap, boost berjalan otomatis setiap kamu membuka game.", 14f, "#FF9E8A8C", false).apply {
            setPadding(0, (6 * dp).toInt(), 0, (20 * dp).toInt())
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        root.addView(ScrollView(this).apply { addView(col) }, FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        setContentView(root)
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuListener) }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    override fun onDestroy() {
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuListener) }
        scope.cancel()
        super.onDestroy()
    }

    private fun label(t: String, sp: Float, color: String, bold: Boolean) = TextView(this).apply {
        text = t; textSize = sp; setTextColor(Color.parseColor(color))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun refresh() {
        if (done) return
        scope.launch {
            val access = withContext(Dispatchers.IO) { Privileged.best() }
            render(access)
        }
    }

    private fun render(access: AccessMethod) {
        if (done) return
        val notifOk = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val batteryOk = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        val shizukuUp = Privileged.shizukuRunning()

        val perms = mutableListOf(
            Perm("overlay", "Tampil di atas aplikasi lain", "Untuk strip dan panel melayang saat bermain.",
                Settings.canDrawOverlays(this), "Izinkan") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            },
            Perm("usage", "Akses data penggunaan", "Untuk mengenali game yang sedang kamu buka.",
                UsageAccess.granted(this), "Izinkan") {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            },
            Perm("notif", "Notifikasi", "Status layanan, peringatan suhu, dan pengingat rehat.", notifOk, "Izinkan") {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
            },
            Perm("battery", "Abaikan penghematan baterai", "Agar boost otomatis tidak dihentikan sistem.", batteryOk, "Izinkan") {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            },
            Perm("access", "Akses sistem (Shizuku atau Root)",
                if (shizukuUp) "Shizuku berjalan. Setujui dialog izin resminya." else "Mulai Shizuku dulu (setelah reboot harus dimulai lagi), lalu kembali ke sini.",
                access != AccessMethod.NONE || skipAccess,
                if (shizukuUp) "Izinkan" else "Buka Shizuku") {
                if (shizukuUp) Privileged.requestShizuku()
                else {
                    val i = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    if (i != null) startActivity(i)
                    else {
                        Toast.makeText(this, "Shizuku belum terpasang", Toast.LENGTH_LONG).show()
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app")))
                    }
                }
            },
        )

        list.removeAllViews()
        for (p in perms) list.addView(row(p))
        if (access == AccessMethod.NONE && !skipAccess) {
            list.addView(Button(this).apply {
                text = "Lanjut tanpa Shizuku/Root (fitur terbatas)"
                setOnClickListener { skipAccess = true; refresh() }
            })
        }

        val missing = perms.firstOrNull { !it.granted }
        if (missing != null) {
            if (asked.add(missing.key)) missing.request()
            return
        }

        done = true
        BoostService.start(applicationContext)
        val mode = when (access) {
            AccessMethod.ROOT -> "Root"
            AccessMethod.SHIZUKU -> "Shizuku"
            AccessMethod.NONE -> "terbatas (tanpa Shizuku/Root)"
        }
        Toast.makeText(this, "WTX aktif • Mode $mode. Boost otomatis saat game dibuka.", Toast.LENGTH_LONG).show()
        finish()
    }

    private fun row(p: Perm): LinearLayout {
        val pad = (14 * dp).toInt()
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply { setColor(Color.parseColor("#FF241619")); cornerRadius = 12 * dp }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * dp).toInt() }
            val texts = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(label(p.title, 15f, "#FFF5F5F5", true))
            texts.addView(label(p.desc, 12f, "#FF9E8A8C", false))
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            if (p.granted) addView(label("✓", 20f, "#FF4ADE80", true))
            else addView(Button(this@MainActivity).apply { text = p.action; setOnClickListener { p.request() } })
        }
    }
}
