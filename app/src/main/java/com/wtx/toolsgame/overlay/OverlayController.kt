package com.wtx.toolsgame.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.wtx.toolsgame.WtxApp
import com.wtx.toolsgame.monitor.Metrics
import com.wtx.toolsgame.optimizer.Optimizer
import com.wtx.toolsgame.tools.ToolStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Floating handle (bukan bola): batang tipis di tepi layar, dapat digeser naik/turun,
 * dipindah kiri/kanan dengan menyeretnya melewati tengah layar, dan disembunyikan lewat sidebar.
 * Disentuh -> membuka sidebar. Harus dipanggil dari main thread.
 */
class OverlayController(private val ctx: Context) {

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val ui = Handler(Looper.getMainLooper())
    private var handle: View? = null
    private var sidebar: LinearLayout? = null
    private var monitorText: TextView? = null
    private var onRight = true
    private var yPos = 400
    private val dp = ctx.resources.displayMetrics.density

    private val ticker = object : Runnable {
        override fun run() {
            monitorText?.text = format(WtxApp.metrics.value)
            if (sidebar != null) ui.postDelayed(this, 1000)
        }
    }

    private fun lp(w: Int, h: Int, focusable: Boolean = false) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    )

    fun show() {
        if (handle != null) return
        val v = View(ctx).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B3FFFFFF")); cornerRadius = 4 * dp
            }
        }
        val params = lp((6 * dp).toInt(), (56 * dp).toInt()).apply {
            gravity = Gravity.TOP or (if (onRight) Gravity.END else Gravity.START); y = yPos
        }
        var downY = 0f; var startY = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downY = e.rawY; startY = params.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - downY
                    if (kotlin.math.abs(dy) > 8 * dp) moved = true
                    if (moved) { params.y = (startY + dy).toInt().coerceAtLeast(0); yPos = params.y; wm.updateViewLayout(v, params) }
                    // Seret melewati tengah layar untuk pindah sisi
                    val mid = ctx.resources.displayMetrics.widthPixels / 2
                    val shouldRight = e.rawX > mid
                    if (moved && shouldRight != onRight && kotlin.math.abs(e.rawX - mid) > 40 * dp) {
                        onRight = shouldRight
                        params.gravity = Gravity.TOP or (if (onRight) Gravity.END else Gravity.START)
                        wm.updateViewLayout(v, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) openSidebar()
            }
            true
        }
        wm.addView(v, params)
        handle = v
    }

    private fun openSidebar() {
        if (sidebar != null) return
        val pad = (12 * dp).toInt()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply { setColor(Color.parseColor("#F2121418")); cornerRadius = 14 * dp }
        }
        fun title(t: String) = TextView(ctx).apply {
            text = t; setTextColor(Color.parseColor("#8FA3B8")); textSize = 11f; setPadding(0, pad / 2, 0, 2)
        }
        fun body(t: String) = TextView(ctx).apply { text = t; setTextColor(Color.WHITE); textSize = 13f }

        root.addView(title("MONITOR"))
        monitorText = body("").also { root.addView(it) }

        root.addView(title("GAME TOOLS"))
        val tools = ToolStore.enabledNames(ctx)
        root.addView(body(if (tools.isEmpty()) "Belum ada tool aktif (lihat Tool Store)" else tools.joinToString("\n")))

        root.addView(title("DEVICE GUARD"))
        root.addView(Button(ctx).apply {
            text = "Pulihkan pengaturan awal"
            setOnClickListener {
                CoroutineScope(Dispatchers.Default).launch { Optimizer(ctx).restoreAll() }
            }
        })

        root.addView(title("AGENT"))
        root.addView(body(WtxApp.agent.value.let { "Mode: ${it.mode}\n${it.lastResult}" }))

        root.addView(Button(ctx).apply { text = "Tutup"; setOnClickListener { closeSidebar() } })
        root.addView(Button(ctx).apply { text = "Sembunyikan handle"; setOnClickListener { closeSidebar(); hide() } })

        val p = lp((260 * dp).toInt(), WindowManager.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or (if (onRight) Gravity.END else Gravity.START); y = yPos
        }
        wm.addView(root, p)
        sidebar = root
        ui.post(ticker)
    }

    private fun closeSidebar() {
        sidebar?.let { runCatching { wm.removeView(it) } }
        sidebar = null; monitorText = null
    }

    fun hide() {
        closeSidebar()
        handle?.let { runCatching { wm.removeView(it) } }
        handle = null
    }

    private fun format(m: Metrics): String {
        fun v(x: Any?, unit: String = "") = x?.let { "$it$unit" } ?: "n/a"
        return buildString {
            appendLine("FPS: ${m.fps?.let { "%.0f".format(it) } ?: "n/a"}")
            appendLine("Suhu: ${v(m.tempC?.toInt(), "°C")}   Baterai: ${v(m.batteryPercent, "%")}")
            appendLine("CPU: ${v(m.cpuPercent, "%")}   GPU: ${v(m.gpuPercent, "%")}")
            appendLine("RAM: ${v(m.ramUsedPercent, "%")} (bebas ${v(m.ramFreeMb, " MB")})")
            append("Ping: ${v(m.net?.pingMs, " ms")}  Jitter: ${v(m.net?.jitterMs, " ms")}  Loss: ${v(m.net?.lossPercent, "%")}")
        }
    }
}
