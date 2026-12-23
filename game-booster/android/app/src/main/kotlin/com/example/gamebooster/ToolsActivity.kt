package com.example.gamebooster

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Dialog kecil: pengecualian, server ping, riwayat, dan gambar crosshair. */
class ToolsActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("booster", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        when (intent.getStringExtra(PAGE)) {
            SERVER -> server(builder)
            HISTORY -> history(builder)
            CROSSHAIR -> crosshair(builder)
            else -> exclusions(builder)
        }
        builder.setOnDismissListener { finish() }.show()
    }

    private fun exclusions(builder: AlertDialog.Builder) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        val keep = prefs.getStringSet("keep", Booster.DEFAULT_KEEP)!!.toMutableSet()
        builder.setTitle("Centang yang TIDAK boleh ditutup")
            .setMultiChoiceItems(
                apps.map { it.second as CharSequence }.toTypedArray(),
                apps.map { it.first in keep }.toBooleanArray(),
            ) { _, index, checked ->
                if (checked) keep.add(apps[index].first) else keep.remove(apps[index].first)
                prefs.edit().putStringSet("keep", keep.toSet()).apply()
            }
            .setPositiveButton("Selesai", null)
    }

    private fun server(builder: AlertDialog.Builder) {
        val input = EditText(this).apply {
            setText(prefs.getString("host", "1.1.1.1"))
            setSingleLine()
        }
        builder.setTitle("Alamat server game (IP atau domain)")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val host = input.text.toString().trim()
                if (Booster.HOST.matches(host)) prefs.edit().putString("host", host).apply()
            }
            .setNegativeButton("Batal", null)
    }

    private fun history(builder: AlertDialog.Builder) {
        val format = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
        val lines = prefs.getString("history", "")!!.lines().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 3) return@mapNotNull null
            val time = parts[0].toLongOrNull() ?: return@mapNotNull null
            val minutes = (parts[2].toLongOrNull() ?: 0) / 60
            val extra = if (parts.size >= 6) "\n    FPS rata-rata ${parts[3]} · suhu maks ${parts[4]}° · baterai -${parts[5]}%" else ""
            "${format.format(Date(time))}  ${parts[1]}  ($minutes mnt)$extra"
        }
        builder.setTitle("Riwayat main")
            .setMessage(if (lines.isEmpty()) "Belum ada." else lines.joinToString("\n"))
            .setPositiveButton("Tutup", null)
    }

    private fun crosshair(builder: AlertDialog.Builder) {
        val pad = DrawPad(this, prefs.getString("cross_draw", "")!!)
        val size = (260 * resources.displayMetrics.density).toInt()
        val frame = FrameLayout(this).apply {
            addView(pad, FrameLayout.LayoutParams(size, size, android.view.Gravity.CENTER))
        }
        builder.setTitle("Gambar crosshair (tengah kotak = tengah layar)")
            .setView(frame)
            .setPositiveButton("Simpan") { _, _ ->
                prefs.edit().putString("cross_draw", pad.encode()).apply()
            }
            .setNegativeButton("Bawaan") { _, _ -> prefs.edit().remove("cross_draw").apply() }
            .setNeutralButton("Ganti warna") { _, _ ->
                prefs.edit()
                    .putString("cross_draw", pad.encode())
                    .putInt("cross_color", (prefs.getInt("cross_color", 0) + 1) % 4)
                    .apply()
            }
    }

    companion object {
        const val PAGE = "page"
        const val EXCLUDE = "exclude"
        const val SERVER = "server"
        const val HISTORY = "history"
        const val CROSSHAIR = "crosshair"
    }
}

/** Garis disimpan sebagai koordinat 0..1: "x,y;x,y|x,y;x,y". */
fun decodeStrokes(data: String): List<MutableList<Pair<Float, Float>>> =
    data.split('|').filter { it.isNotEmpty() }.map { stroke ->
        stroke.split(';').mapNotNull { point ->
            val x = point.substringBefore(',').toFloatOrNull()
            val y = point.substringAfter(',').toFloatOrNull()
            if (x != null && y != null) x to y else null
        }.toMutableList()
    }

fun drawStrokes(canvas: Canvas, strokes: List<List<Pair<Float, Float>>>, size: Float, paint: Paint) {
    for (stroke in strokes) {
        for (i in 1 until stroke.size) {
            val (x1, y1) = stroke[i - 1]
            val (x2, y2) = stroke[i]
            canvas.drawLine(x1 * size, y1 * size, x2 * size, y2 * size, paint)
        }
    }
}

private class DrawPad(context: Context, saved: String) : View(context) {
    private val strokes = decodeStrokes(saved).toMutableList()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.RED
        strokeWidth = 5 * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }
    private val guide = Paint().apply { color = Color.GRAY }

    fun encode(): String = strokes.joinToString("|") { stroke ->
        stroke.joinToString(";") { "${it.first},${it.second}" }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = (event.x / width).coerceIn(0f, 1f)
        val y = (event.y / height).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                strokes.add(mutableListOf(x to y))
            }
            MotionEvent.ACTION_MOVE -> strokes.lastOrNull()?.add(x to y)
        }
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        canvas.drawLine(width / 2f, 0f, width / 2f, height.toFloat(), guide)
        canvas.drawLine(0f, height / 2f, width.toFloat(), height / 2f, guide)
        drawStrokes(canvas, strokes, width.toFloat(), paint)
    }
}
