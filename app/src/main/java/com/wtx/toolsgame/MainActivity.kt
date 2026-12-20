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
import kotlin.math.min

/**
 * Tidak ada dashboard. Membuka aplikasi = meminta izin yang belum diberikan satu per satu.
 * Begitu semua izin lengkap, layanan boost otomatis dimulai dan layar ini menutup sendiri.
 */
class MainActivity : Activity() {

    private class Perm(val key: String, val title: String, val desc: String, val granted: Boolean, val request: () -> Unit)

    private val scope = MainScope()
    private val asked = mutableSetOf<String>()
    private var done = false
    private lateinit var list: LinearLayout
    private val dp by lazy { resources.displayMetrics.density }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bg = Color.parseColor("#FF0F1115")
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        val width = min((560 * dp).toInt(), resources.displayMetrics.widthPixels)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (40 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())
        }
        col.addView(label("WTX Tools Game", 24f, "#FFE6E8EB", true))
        col.addView(label("Izinkan akses berikut. Setelah lengkap, boost berjalan otomatis setiap kamu membuka game.", 14f, "#FF8FA3B8", false).apply {
            setPadding(0, (6 * dp).toInt(), 0, (20 * dp).toInt())
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        root.addView(ScrollView(this).apply { addView(col) }, FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        setContentView(root)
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
        scope.cancel()
        super.onDestroy()
    }

    private fun label(t: String, sp: Float, color: String, bold: Boolean) = TextView(this).apply {
        text = t; textSize = sp; setTextColor(Color.parseColor(color))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun refresh() {
        if (done) return
        val notifOk = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val batteryOk = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

        val perms = listOf(
            Perm("overlay", "Tampil di atas aplikasi lain", "Untuk panel melayang dan crosshair saat bermain.",
                Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            },
            Perm("usage", "Akses data penggunaan", "Untuk mengenali game yang sedang kamu buka.",
                UsageAccess.granted(this)) {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            },
            Perm("notif", "Notifikasi", "Menampilkan status layanan boost yang berjalan.", notifOk) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
            },
            Perm("battery", "Abaikan penghematan baterai", "Agar boost otomatis tidak dihentikan sistem.", batteryOk) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            },
        )

        list.removeAllViews()
        for (p in perms) list.addView(row(p))

        val missing = perms.firstOrNull { !it.granted }
        if (missing != null) {
            // Buka halaman izin pertama yang belum diberikan, sekali per izin; sisanya lewat tombol.
            if (asked.add(missing.key)) missing.request()
            return
        }

        done = true
        scope.launch {
            // Root diminta (prompt superuser muncul) dan Shizuku dicoba sebelum layanan dimulai.
            val access = withContext(Dispatchers.IO) { Privileged.best() }
            if (access == AccessMethod.NONE && Privileged.shizukuRunning()) Privileged.requestShizuku()
            BoostService.start(applicationContext)
            val mode = when (access) {
                AccessMethod.ROOT -> "Root"
                AccessMethod.SHIZUKU -> "Shizuku"
                AccessMethod.NONE -> "terbatas (tanpa Root/Shizuku)"
            }
            Toast.makeText(this@MainActivity, "WTX aktif • Mode $mode. Boost otomatis saat game dibuka.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun row(p: Perm): LinearLayout {
        val pad = (14 * dp).toInt()
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply { setColor(Color.parseColor("#FF1C2027")); cornerRadius = 14 * dp }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * dp).toInt() }
            val texts = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(label(p.title, 15f, "#FFE6E8EB", true))
            texts.addView(label(p.desc, 12f, "#FF8FA3B8", false))
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            if (p.granted) addView(label("✓", 20f, "#FF4ADE80", true))
            else addView(Button(this@MainActivity).apply { text = "Izinkan"; setOnClickListener { p.request() } })
        }
    }
}
