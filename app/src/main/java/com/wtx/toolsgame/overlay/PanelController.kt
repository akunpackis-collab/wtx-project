package com.wtx.toolsgame.overlay

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.wtx.toolsgame.WtxApp
import com.wtx.toolsgame.monitor.Metrics
import kotlin.math.abs
import kotlin.math.min

/**
 * Floating handle di tepi layar (bukan bola) + panel dengan dua tab:
 *  - Info: monitor (FPS, suhu, CPU, GPU, RAM, baterai, jaringan) dan status boost.
 *  - Game Tools: crosshair (bentuk, ukuran, warna, transparansi).
 * Semua metode harus dipanggil dari main thread.
 */
class PanelController(base: Context) {

    private val wm = base.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val ctx: Context = ContextThemeWrapper(base, android.R.style.Theme_DeviceDefault)
    private val ui = Handler(Looper.getMainLooper())
    private val dp = base.resources.displayMetrics.density
    private val settings = CrosshairSettings(base)
    private val crosshair = CrosshairOverlay(base, settings)

    private var handle: View? = null
    private var panel: View? = null
    private val prefs = base.getSharedPreferences("wtx_panel", Context.MODE_PRIVATE)
    private var onRight = prefs.getBoolean("right", false) // default kiri, seperti Game Turbo
    private var yPos = prefs.getInt("y", (160 * dp).toInt())
    private var infoUpdater: (() -> Unit)? = null

    private val bg = Color.parseColor("#F2121418")
    private val card = Color.parseColor("#FF1C2027")
    private val text = Color.parseColor("#FFE6E8EB")
    private val sub = Color.parseColor("#FF8FA3B8")
    private val accent = Color.parseColor("#FF7AA2F7")

    private val ticker = object : Runnable {
        override fun run() {
            infoUpdater?.invoke()
            if (panel != null) ui.postDelayed(this, 1000)
        }
    }

    fun start() {
        if (handle == null) addHandle()
        crosshair.refresh()
    }

    fun stop() {
        closePanel()
        handle?.let { runCatching { wm.removeView(it) } }
        handle = null
        crosshair.hide()
    }

    // ---------- helpers ----------
    private fun px(v: Float) = (v * dp).toInt()
    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radius * dp }
    private fun tv(t: String, sp: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        this.text = t; textSize = sp; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun overlayParams(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    )

    // ---------- handle ----------
    /**
     * Area sentuh 28dp (batang yang terlihat 6dp) agar mudah dipegang.
     * Ketuk = buka panel. Seret = pindahkan; seret melewati tengah layar = pindah sisi kiri/kanan.
     */
    private fun addHandle() {
        val hitW = px(28f)
        val bar = View(ctx).apply { background = rounded(Color.parseColor("#CC7AA2F7"), 3f) }
        fun barGravity() = Gravity.CENTER_VERTICAL or (if (onRight) Gravity.END else Gravity.START)
        val v = FrameLayout(ctx)
        v.addView(bar, FrameLayout.LayoutParams(px(6f), px(56f), barGravity()))

        val params = overlayParams(hitW, px(72f), 0).apply {
            gravity = Gravity.TOP or (if (onRight) Gravity.END else Gravity.START)
            y = yPos
        }
        var downX = 0f
        var downY = 0f
        var startY = 0
        var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startY = params.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > 8 * dp || abs(dy) > 8 * dp) moved = true
                    if (moved) {
                        val dm = ctx.resources.displayMetrics
                        params.y = (startY + dy).toInt().coerceIn(0, dm.heightPixels - px(72f))
                        yPos = params.y
                        val mid = dm.widthPixels / 2f
                        val right = if (onRight) e.rawX > mid - 40 * dp else e.rawX > mid + 40 * dp
                        if (right != onRight) {
                            onRight = right
                            params.gravity = Gravity.TOP or (if (onRight) Gravity.END else Gravity.START)
                            (bar.layoutParams as FrameLayout.LayoutParams).gravity = barGravity()
                            bar.requestLayout()
                        }
                        runCatching { wm.updateViewLayout(v, params) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) openPanel()
                    else prefs.edit().putBoolean("right", onRight).putInt("y", yPos).apply()
                }
            }
            true
        }
        wm.addView(v, params)
        handle = v
    }

    // ---------- panel ----------
    private class CappedScroll(c: Context, private val maxH: Int) : ScrollView(c) {
        override fun onMeasure(w: Int, h: Int) =
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
    }

    private fun openPanel() {
        if (panel != null) return
        val m = ctx.resources.displayMetrics
        val width = min(px(300f), (m.widthPixels * 0.86f).toInt())
        val maxContentH = (m.heightPixels * 0.85f).toInt() - px(110f)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(bg, 20f)
            setPadding(px(14f), px(12f), px(14f), px(14f))
        }

        val header = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(tv("WTX", 16f, text, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(tv("✕", 18f, sub).apply {
            setPadding(px(10f), px(2f), px(2f), px(2f))
            setOnClickListener { closePanel() }
        })
        root.addView(header)

        val tabs = LinearLayout(ctx).apply {
            background = rounded(card, 12f)
            setPadding(px(3f), px(3f), px(3f), px(3f))
        }
        val tabInfo = tv("Info", 13f, text, true).apply { gravity = Gravity.CENTER }
        val tabTools = tv("Game Tools", 13f, text, true).apply { gravity = Gravity.CENTER }
        for (t in listOf(tabInfo, tabTools)) {
            t.setPadding(0, px(8f), 0, px(8f))
            tabs.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10f); bottomMargin = px(10f) })

        val content = FrameLayout(ctx)
        val info = buildInfo()
        val tools = buildTools()
        content.addView(info)
        content.addView(tools)
        fun select(i: Int) {
            info.visibility = if (i == 0) View.VISIBLE else View.GONE
            tools.visibility = if (i == 1) View.VISIBLE else View.GONE
            tabInfo.background = if (i == 0) rounded(accent, 9f) else null
            tabTools.background = if (i == 1) rounded(accent, 9f) else null
            tabInfo.setTextColor(if (i == 0) Color.parseColor("#FF0F1115") else sub)
            tabTools.setTextColor(if (i == 1) Color.parseColor("#FF0F1115") else sub)
        }
        tabInfo.setOnClickListener { select(0) }
        tabTools.setOnClickListener { select(1) }
        select(0)

        root.addView(CappedScroll(ctx, maxContentH).apply { addView(content) })
        root.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) { closePanel(); true } else false
        }

        val params = overlayParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH).apply {
            gravity = Gravity.CENTER_VERTICAL or (if (onRight) Gravity.END else Gravity.START)
            x = px(14f)
        }
        wm.addView(root, params)
        panel = root
        ui.post(ticker)
    }

    private fun closePanel() {
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        infoUpdater = null
    }

    // ---------- tab Info ----------
    private inner class MetricRow(label: String, withBar: Boolean) {
        val view = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        private val value = tv("n/a", 13f, text, true)
        private val bar: ProgressBar? = if (withBar) ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(accent)
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#33FFFFFF"))
        } else null

        init {
            val line = LinearLayout(ctx)
            line.addView(tv(label, 12f, sub), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(value)
            view.addView(line)
            bar?.let { view.addView(it, LinearLayout.LayoutParams(-1, px(4f)).apply { topMargin = px(3f) }) }
            view.setPadding(0, px(5f), 0, px(5f))
        }

        fun set(t: String, pct: Int?) {
            value.text = t
            bar?.progress = pct ?: 0
        }
    }

    private fun buildInfo(): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        val boostCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(card, 12f)
            setPadding(px(12f), px(10f), px(12f), px(10f))
        }
        boostCard.addView(tv("BOOST", 10f, sub, true))
        val boostText = tv("", 12f, text).apply { setPadding(0, px(3f), 0, 0) }
        boostCard.addView(boostText)
        col.addView(boostCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8f) })

        val fps = MetricRow("FPS", false)
        val temp = MetricRow("Suhu", false)
        val cpu = MetricRow("CPU", true)
        val gpu = MetricRow("GPU", true)
        val ram = MetricRow("RAM", true)
        val bat = MetricRow("Baterai", true)
        val net = MetricRow("Ping / Jitter / Loss", false)
        listOf(fps, temp, cpu, gpu, ram, bat, net).forEach { col.addView(it.view) }

        infoUpdater = {
            val m: Metrics = WtxApp.metrics.value
            boostText.text = WtxApp.boostStatus.value
            fps.set(m.fps?.let { "%.0f".format(it) } ?: "n/a", null)
            temp.set(m.tempC?.let { "${it.toInt()}°C" } ?: "n/a", null)
            cpu.set(m.cpuPercent?.let { "$it%" } ?: "n/a", m.cpuPercent)
            gpu.set(m.gpuPercent?.let { "$it%" } ?: "n/a", m.gpuPercent)
            ram.set(m.ramUsedPercent?.let { "$it%  •  bebas ${m.ramFreeMb ?: 0} MB" } ?: "n/a", m.ramUsedPercent)
            bat.set(m.batteryPercent?.let { "$it%" + if (m.charging == true) " ⚡" else "" } ?: "n/a", m.batteryPercent)
            val n = m.net
            net.set(if (n == null) "n/a" else "${n.pingMs ?: "n/a"} ms / ${n.jitterMs ?: "n/a"} ms / ${n.lossPercent ?: "n/a"}%", null)
        }
        infoUpdater?.invoke()
        return col
    }

    // ---------- tab Game Tools ----------
    private fun buildTools(): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(card, 12f)
            setPadding(px(12f), px(10f), px(12f), px(12f))
        }

        val head = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(tv("Crosshair", 14f, text, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        @Suppress("DEPRECATION")
        val sw = Switch(ctx).apply {
            isChecked = settings.enabled
            setOnCheckedChangeListener { _, on -> settings.enabled = on; crosshair.refresh() }
        }
        head.addView(sw)
        box.addView(head)

        box.addView(tv("Bentuk", 11f, sub).apply { setPadding(0, px(10f), 0, px(4f)) })
        val names = listOf("Titik", "Plus", "Cincin", "Plus+Titik")
        val chips = names.mapIndexed { i, n ->
            tv(n, 11f, text).apply {
                gravity = Gravity.CENTER; maxLines = 1
                setPadding(0, px(7f), 0, px(7f))
            }
        }
        fun paintChips() = chips.forEachIndexed { i, c ->
            val sel = settings.style == i
            c.background = rounded(if (sel) accent else Color.parseColor("#FF2A303A"), 9f)
            c.setTextColor(if (sel) Color.parseColor("#FF0F1115") else text)
        }
        val chipRow = LinearLayout(ctx)
        chips.forEachIndexed { i, c ->
            c.setOnClickListener { settings.style = i; paintChips(); crosshair.refresh() }
            chipRow.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = px(5f) })
        }
        paintChips()
        box.addView(chipRow)

        box.addView(tv("Ukuran", 11f, sub).apply { setPadding(0, px(10f), 0, 0) })
        box.addView(seek(12, 60, settings.sizeDp) { settings.sizeDp = it; crosshair.refresh() })

        box.addView(tv("Warna", 11f, sub).apply { setPadding(0, px(8f), 0, px(4f)) })
        val colors = listOf(0xFF00E676.toInt(), 0xFFFF3B30.toInt(), 0xFF00E5FF.toInt(), 0xFFFFD60A.toInt(), 0xFFFFFFFF.toInt())
        val dots = colors.map { View(ctx) }
        fun paintDots() = dots.forEachIndexed { i, d ->
            d.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colors[i])
                setStroke(px(if (settings.color == colors[i]) 3f else 1f), if (settings.color == colors[i]) accent else Color.parseColor("#55FFFFFF"))
            }
        }
        val dotRow = LinearLayout(ctx)
        dots.forEachIndexed { i, d ->
            d.setOnClickListener { settings.color = colors[i]; paintDots(); crosshair.refresh() }
            dotRow.addView(d, LinearLayout.LayoutParams(px(30f), px(30f)).apply { marginEnd = px(10f) })
        }
        paintDots()
        box.addView(dotRow)

        box.addView(tv("Transparansi", 11f, sub).apply { setPadding(0, px(10f), 0, 0) })
        box.addView(seek(20, 100, settings.alpha) { settings.alpha = it; crosshair.refresh() })

        box.addView(tv("Beberapa game melarang overlay crosshair. Gunakan sesuai aturan game.", 10f, sub).apply { setPadding(0, px(10f), 0, 0) })
        col.addView(box)
        return col
    }

    private fun seek(min: Int, max: Int, value: Int, onChange: (Int) -> Unit) = SeekBar(ctx).apply {
        this.max = max - min
        progress = value - min
        progressTintList = ColorStateList.valueOf(accent)
        thumbTintList = ColorStateList.valueOf(accent)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) onChange(p + min) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }
}
