package com.wtx.toolsgame.overlay

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.wtx.toolsgame.AppPickerActivity
import com.wtx.toolsgame.PickImageActivity
import com.wtx.toolsgame.WtxApp
import com.wtx.toolsgame.boost.Engine
import com.wtx.toolsgame.boost.History
import com.wtx.toolsgame.boost.K
import com.wtx.toolsgame.monitor.Metrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/** Jajaran genjang (miring) untuk gaya panel merah. */
private class Slant(color: Int, private val skew: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = color }
    private val path = Path()
    override fun draw(c: Canvas) {
        val r = bounds
        path.reset()
        path.moveTo(r.left + skew, r.top.toFloat())
        path.lineTo(r.right.toFloat(), r.top.toFloat())
        path.lineTo(r.right - skew, r.bottom.toFloat())
        path.lineTo(r.left.toFloat(), r.bottom.toFloat())
        path.close()
        c.drawPath(path, paint)
    }
    override fun setAlpha(a: Int) { paint.alpha = a }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Strip merah miring di tepi layar (default kiri). Ketuk atau geser ke dalam = buka panel.
 * Geser naik/turun = pindah posisi. Tahan lama lalu seret = pindah sisi kiri/kanan.
 * Panel: tab TURBO, ALAT, LAYAR + monitor ringkas di atas, kredit di bawah.
 * Semua metode dipanggil dari main thread.
 */
class PanelController(
    base: Context,
    private val engine: Engine,
    private val scope: CoroutineScope,
) {
    private val wm = base.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val ctx: Context = ContextThemeWrapper(base, android.R.style.Theme_DeviceDefault)
    private val ui = Handler(Looper.getMainLooper())
    private val dp = base.resources.displayMetrics.density
    private val prefs = base.getSharedPreferences("wtx_panel", Context.MODE_PRIVATE)
    private val settings = CrosshairSettings(base)
    private val crosshair = CrosshairOverlay(base, settings)
    private val mini = MiniMonitor(base)
    private val eye = EyeFilter(base)
    private val audio = base.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var handle: View? = null
    private var handleParams: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var onRight = prefs.getBoolean("right", false) // default kiri
    private var yPos = prefs.getInt("y", (160 * dp).toInt())
    private var tab = 0
    private val refreshers = ArrayList<() -> Unit>()
    private var headerMonitor: TextView? = null
    private var headerBoost: TextView? = null
    private var wifiOn = false
    private var btOn = false

    private val red = Color.parseColor("#FFE53935")
    private val bg = Color.parseColor("#F2100A0C")
    private val card = Color.parseColor("#FF241619")
    private val white = Color.parseColor("#FFF5F5F5")
    private val sub = Color.parseColor("#FF9E8A8C")

    private val ticker = object : Runnable {
        override fun run() {
            val line = monitorLine(WtxApp.metrics.value)
            mini.update(line)
            headerMonitor?.text = line
            headerBoost?.text = WtxApp.boostStatus.value
            if (handle != null) ui.postDelayed(this, 1000)
        }
    }

    private fun monitorLine(m: Metrics): String {
        fun v(x: Any?, u: String = "") = x?.let { "$it$u" } ?: "--"
        return "FPS ${m.fps?.let { "%.0f".format(it) } ?: "--"} • CPU ${v(m.cpuPercent, "%")} • RAM ${v(m.ramUsedPercent, "%")} • ${v(m.tempC?.toInt(), "°C")} • ${v(m.batteryPercent, "%")}"
    }

    // ---------------- siklus ----------------

    fun start() {
        if (handle == null) addHandle()
        val g = pkg()
        if (engine.profiles.bool(g, K.MINI)) mini.show()
        if (engine.profiles.bool(g, K.EYE)) eye.show(engine.profiles.int(g, K.EYELV))
        setKeepOn(engine.profiles.bool(g, K.KEEPON))
        crosshair.refresh()
        ui.removeCallbacks(ticker)
        ui.post(ticker)
    }

    fun stop() {
        ui.removeCallbacks(ticker)
        closePanel()
        handle?.let { runCatching { wm.removeView(it) } }
        handle = null
        handleParams = null
        mini.hide(); eye.hide(); crosshair.hide()
    }

    private fun pkg() = engine.game ?: ""
    private fun px(v: Float) = (v * dp).toInt()
    private fun pb(name: String) = engine.profiles.bool(pkg(), name)
    private fun pi(name: String) = engine.profiles.int(pkg(), name)

    private fun flip(name: String): Boolean {
        val n = !pb(name)
        engine.profiles.setBool(pkg(), name, n)
        return n
    }

    private fun toggleShell(name: String) {
        val n = flip(name)
        val g = pkg()
        scope.launch { if (!engine.applyFeature(g, name, n)) engine.toast("Gagal: butuh Shizuku/Root atau tidak didukung") }
    }

    private fun overlayParams(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    )

    private fun setKeepOn(on: Boolean) {
        val h = handle ?: return
        val p = handleParams ?: return
        p.flags = if (on) p.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        else p.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        runCatching { wm.updateViewLayout(h, p) }
    }

    // ---------------- strip / handle ----------------

    private fun addHandle() {
        val bar = View(ctx).apply { background = Slant(red, 3f * dp) }
        fun barGravity() = Gravity.CENTER_VERTICAL or (if (onRight) Gravity.END else Gravity.START)
        val v = FrameLayout(ctx)
        v.addView(bar, FrameLayout.LayoutParams(px(7f), px(64f), barGravity()))

        val params = overlayParams(px(30f), px(80f), 0).apply {
            gravity = Gravity.TOP or (if (onRight) Gravity.END else Gravity.START)
            y = yPos
        }
        var downX = 0f
        var downY = 0f
        var startY = 0
        var state = 0 // 0 diam, 1 geser vertikal, 2 mode pindah sisi, 3 panel sudah dibuka
        val longPress = Runnable { if (state == 0) { state = 2; bar.alpha = 0.6f } }

        v.setOnTouchListener { _, e ->
            val dm = ctx.resources.displayMetrics
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startY = params.y; state = 0; bar.alpha = 1f
                    ui.postDelayed(longPress, 450)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (state == 0 && (abs(dx) > 12 * dp || abs(dy) > 12 * dp)) {
                        ui.removeCallbacks(longPress)
                        if (abs(dy) >= abs(dx)) state = 1
                        else {
                            val inward = if (onRight) dx < 0 else dx > 0
                            if (inward && abs(dx) > 20 * dp) { state = 3; openPanel() }
                        }
                    }
                    if (state == 1 || state == 2) {
                        params.y = (startY + dy).toInt().coerceIn(0, dm.heightPixels - px(80f))
                        yPos = params.y
                        if (state == 2) {
                            val mid = dm.widthPixels / 2f
                            val right = if (onRight) e.rawX > mid - 40 * dp else e.rawX > mid + 40 * dp
                            if (right != onRight) {
                                onRight = right
                                params.gravity = Gravity.TOP or (if (onRight) Gravity.END else Gravity.START)
                                (bar.layoutParams as FrameLayout.LayoutParams).gravity = barGravity()
                                bar.requestLayout()
                            }
                        }
                        runCatching { wm.updateViewLayout(v, params) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    ui.removeCallbacks(longPress)
                    bar.alpha = 1f
                    if (state == 0 && e.action == MotionEvent.ACTION_UP) openPanel()
                    else if (state == 1 || state == 2) prefs.edit().putBoolean("right", onRight).putInt("y", yPos).apply()
                }
            }
            true
        }
        wm.addView(v, params)
        handle = v
        handleParams = params
    }

    // ---------------- panel ----------------

    private class CappedScroll(c: Context, private val maxH: Int) : ScrollView(c) {
        override fun onMeasure(w: Int, h: Int) =
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
    }

    private fun tv(t: String, sp: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = t; textSize = sp; setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
    }

    private fun openPanel() {
        if (panel != null) return
        refreshers.clear()
        val m = ctx.resources.displayMetrics
        val width = min(px(330f), (m.widthPixels * 0.9f).toInt())
        val maxContentH = (m.heightPixels * 0.86f).toInt() - px(150f)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(bg); cornerRadius = 10 * dp; setStroke(px(2f), red) }
            setPadding(px(12f), px(10f), px(12f), px(8f))
        }

        val header = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(tv("WTX", 18f, red, true).apply { setPadding(0, 0, px(6f), 0) })
        header.addView(tv("TOOLS GAME", 12f, white, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(tv("✕", 18f, sub).apply { setPadding(px(10f), 0, px(2f), 0); setOnClickListener { closePanel() } })
        root.addView(header)

        headerMonitor = tv(monitorLine(WtxApp.metrics.value), 11f, white).apply { setPadding(0, px(4f), 0, 0) }
        headerBoost = tv(WtxApp.boostStatus.value, 10f, sub).apply { maxLines = 2 }
        root.addView(headerMonitor)
        root.addView(headerBoost)

        val tabs = LinearLayout(ctx)
        val names = listOf("TURBO", "ALAT", "LAYAR")
        val tabViews = names.map { tv(it, 13f, white, true).apply { gravity = Gravity.CENTER; setPadding(0, px(8f), 0, px(8f)) } }
        tabViews.forEachIndexed { i, t ->
            tabs.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = px(4f) })
        }
        root.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8f); bottomMargin = px(8f) })

        val content = FrameLayout(ctx)
        val pages = listOf(buildTurbo(), buildAlat(), buildLayar())
        pages.forEach { content.addView(it) }
        fun select(i: Int) {
            tab = i
            pages.forEachIndexed { j, p -> p.visibility = if (j == i) View.VISIBLE else View.GONE }
            tabViews.forEachIndexed { j, t ->
                t.background = Slant(if (j == i) red else card, 8f * dp)
                t.setTextColor(if (j == i) white else sub)
            }
        }
        tabViews.forEachIndexed { i, t -> t.setOnClickListener { select(i) } }
        select(tab)

        root.addView(CappedScroll(ctx, maxContentH).apply { addView(content) })
        root.addView(tv("by ishaqq", 10f, sub).apply { gravity = Gravity.CENTER; setPadding(0, px(8f), 0, 0) },
            LinearLayout.LayoutParams(-1, -2))

        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) { closePanel(); true } else false }

        val params = overlayParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH).apply {
            gravity = Gravity.CENTER_VERTICAL or (if (onRight) Gravity.END else Gravity.START)
            x = px(14f)
        }
        wm.addView(root, params)
        panel = root

        scope.launch {
            val w = engine.isOn("wifi_on"); val b = engine.isOn("bluetooth_on")
            ui.post { wifiOn = w; btOn = b; refreshers.forEach { it() } }
        }
    }

    private fun closePanel() {
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        headerMonitor = null; headerBoost = null
        refreshers.clear()
    }

    // ---------------- komponen ----------------

    private fun vbox() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private fun section(t: String) = tv(t, 10f, sub, true).apply { setPadding(0, px(8f), 0, px(3f)) }

    private fun tile(
        label: String, isOn: () -> Boolean, subText: () -> String = { "" },
        tap: () -> Unit, long: (() -> Unit)? = null,
    ): View {
        val t = TextView(ctx).apply {
            gravity = Gravity.CENTER; textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(px(8f), px(10f), px(8f), px(10f)); maxLines = 3
        }
        fun paint() {
            val on = isOn()
            t.background = Slant(if (on) red else card, 8f * dp)
            t.setTextColor(if (on) white else sub)
            val s = subText()
            t.text = if (s.isEmpty()) label else "$label\n$s"
        }
        paint()
        refreshers.add { paint() }
        t.setOnClickListener { tap(); paint() }
        long?.let { fn -> t.setOnLongClickListener { fn(); paint(); true } }
        return t
    }

    private fun grid(tiles: List<View>, cols: Int = 3): View {
        val col = vbox()
        tiles.chunked(cols).forEach { rowTiles ->
            val row = LinearLayout(ctx)
            for (i in 0 until cols) {
                val v = rowTiles.getOrNull(i) ?: View(ctx)
                row.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(px(2f), px(2f), px(2f), px(2f))
                })
            }
            col.addView(row)
        }
        return col
    }

    private fun chips(labels: List<String>, selected: () -> Int, onSel: (Int) -> Unit): View {
        val row = LinearLayout(ctx)
        val views = labels.map {
            TextView(ctx).apply {
                text = it; textSize = 11f; gravity = Gravity.CENTER; maxLines = 1
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(0, px(8f), 0, px(8f))
            }
        }
        fun paint() = views.forEachIndexed { i, t ->
            val on = selected() == i
            t.background = Slant(if (on) red else card, 6f * dp)
            t.setTextColor(if (on) white else sub)
        }
        views.forEachIndexed { i, t ->
            t.setOnClickListener { onSel(i); paint() }
            row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(px(2f), 0, px(2f), 0) })
        }
        paint()
        refreshers.add { paint() }
        return row
    }

    private fun seek(min: Int, max: Int, value: Int, onChange: (Int) -> Unit, onStop: ((Int) -> Unit)? = null) = SeekBar(ctx).apply {
        this.max = max - min
        progress = (value - min).coerceIn(0, max - min)
        progressTintList = ColorStateList.valueOf(red)
        thumbTintList = ColorStateList.valueOf(red)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) onChange(p + min) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) { onStop?.invoke((s?.progress ?: 0) + min) }
        })
    }

    private fun act(block: suspend () -> String?) {
        scope.launch { block()?.let { engine.toast(it); engine.note(pkg(), it) } }
    }

    // ---------------- tab TURBO ----------------

    private fun buildTurbo(): View {
        val col = vbox()
        col.addView(section("MODE"))
        col.addView(chips(listOf("HEMAT", "SEIMBANG", "PERFORMA"), { pi(K.MODE) }) { i ->
            engine.profiles.setInt(pkg(), K.MODE, i)
            val g = pkg()
            scope.launch { if (!engine.applyMode(g, i)) engine.toast("Mode butuh Android 12+ dan Shizuku/Root") }
        })

        col.addView(section("BATAS FPS"))
        val rates = engine.fpsOptions()
        col.addView(chips(rates.map { if (it == 0) "AUTO" else "$it" }, { rates.indexOf(pi(K.FPS)).coerceAtLeast(0) }) { i ->
            engine.profiles.setInt(pkg(), K.FPS, rates[i])
            val g = pkg(); val f = rates[i]
            scope.launch { if (!engine.applyFps(g, f)) engine.toast("Batas FPS butuh Android 13+ dan Shizuku/Root") }
        })
        if (Build.VERSION.SDK_INT < 33) col.addView(tv("Batas FPS butuh Android 13+", 10f, sub))
        else col.addView(tv("Berlaku di mode PERFORMA/HEMAT; sebagian game mengabaikan.", 10f, sub))

        col.addView(section("TURBO"))
        col.addView(grid(listOf(
            tile("Ping boost", { pb(K.PING) }, tap = { toggleShell(K.PING) }),
            tile("Prioritas", { pb(K.PRIORITY) }, tap = { toggleShell(K.PRIORITY) }),
            tile("Auto cache", { pb(K.CACHE) }, tap = { flip(K.CACHE) }),
            tile("Tutup paksa", { pb(K.FORCE) }, tap = { flip(K.FORCE) }),
            tile("Mini FPS", { pb(K.MINI) }, { if (pb(K.MINI)) "pojok ${mini.corner + 1}" else "" },
                tap = { if (flip(K.MINI)) mini.show() else mini.hide() },
                long = { mini.nextCorner() }),
            tile("Profil game", { false }, { engine.label(pkg()).take(14) },
                tap = { engine.profiles.makeDefault(pkg()); engine.toast("Profil ini jadi default semua game") },
                long = { engine.profiles.reset(pkg()); engine.toast("Profil game ini direset") }),
        )))
        return col
    }

    // ---------------- tab ALAT ----------------

    private fun buildAlat(): View {
        val col = vbox()
        val crossBox = buildCrosshairEditor().apply { visibility = View.GONE }
        val historyBox = vbox().apply { visibility = View.GONE }

        col.addView(section("ALAT"))
        col.addView(grid(listOf(
            tile("Screenshot", { false }, tap = { act { engine.screenshot() } }),
            tile("Rekam layar", { engine.recording }, { if (engine.recording) "merekam" else "maks 3 mnt" },
                tap = { act { engine.toggleRecording() } }),
            tile("Crosshair", { settings.enabled }, { "tahan: atur" },
                tap = { settings.enabled = !settings.enabled; crosshair.refresh() },
                long = { crossBox.visibility = if (crossBox.visibility == View.GONE) View.VISIBLE else View.GONE }),
            tile("Senyap", { pb(K.SILENT) }, tap = { toggleShell(K.SILENT) }),
            tile("Blok popup", { pb(K.POPUP) }, tap = { toggleShell(K.POPUP) }),
            tile("Suhu", { pb(K.TEMP) }, { "alarm ${pi(K.TEMPV)}°C" },
                tap = { flip(K.TEMP) },
                long = {
                    val next = when (pi(K.TEMPV)) { 40 -> 43; 43 -> 45; else -> 40 }
                    engine.profiles.setInt(pkg(), K.TEMPV, next)
                }),
            tile("Rehat", { pb(K.REHAT) },
                { if (pb(K.REHAT)) "${engine.rehatRemainingMin()} mnt lagi" else "${pi(K.REHATV)} mnt" },
                tap = {
                    if (flip(K.REHAT)) engine.startRehat(pi(K.REHATV)) else engine.stopRehat()
                },
                long = {
                    val next = when (pi(K.REHATV)) { 30 -> 60; 60 -> 90; else -> 30 }
                    engine.profiles.setInt(pkg(), K.REHATV, next)
                    if (pb(K.REHAT)) engine.startRehat(next)
                }),
            tile("Riwayat", { historyBox.visibility == View.VISIBLE }, tap = {
                if (historyBox.visibility == View.VISIBLE) historyBox.visibility = View.GONE
                else { fillHistory(historyBox); historyBox.visibility = View.VISIBLE }
            }),
            tile("Wi-Fi", { wifiOn }, tap = {
                scope.launch { val n = engine.toggleRadio("wifi"); ui.post { wifiOn = n; refreshers.forEach { it() } } }
            }),
            tile("Bluetooth", { btOn }, tap = {
                scope.launch { val n = engine.toggleRadio("bluetooth"); ui.post { btOn = n; refreshers.forEach { it() } } }
            }),
            tile("Kecualikan app", { false }, tap = {
                ctx.startActivity(Intent(ctx, AppPickerActivity::class.java).putExtra("mode", "exclude").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                closePanel()
            }),
            tile("Tampil sentuhan", { pb(K.TOUCH) }, tap = { toggleShell(K.TOUCH) }),
            tile("Tanpa animasi", { pb(K.NOANIM) }, tap = { toggleShell(K.NOANIM) }),
            tile("Bersihkan RAM", { false }, tap = { act { engine.cleanRamNow() } }),
            tile("Hapus cache", { false }, tap = { act { engine.cleanCacheNow() } }),
        )))
        col.addView(crossBox)
        col.addView(historyBox)
        return col
    }

    private fun fillHistory(box: LinearLayout) {
        box.removeAllViews()
        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
        val list = History.list(ctx).take(12)
        if (list.isEmpty()) box.addView(tv("Belum ada riwayat.", 11f, sub))
        for (h in list) {
            box.addView(tv("${fmt.format(Date(h.time))} • ${h.game}", 10f, sub, true).apply { setPadding(0, px(5f), 0, 0) })
            box.addView(tv(h.text, 11f, white))
        }
    }

    private fun buildCrosshairEditor(): View {
        val box = vbox().apply { setPadding(0, px(6f), 0, 0) }
        box.addView(section("CROSSHAIR"))
        val names = listOf("Titik", "Plus", "Cincin", "Plus+Titik", "Gambar")
        box.addView(chips(names, { settings.style }) { i ->
            if (i == 4) {
                ctx.startActivity(Intent(ctx, PickImageActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                closePanel()
            } else { settings.style = i; crosshair.refresh() }
        })
        box.addView(tv("Ukuran", 10f, sub).apply { setPadding(0, px(6f), 0, 0) })
        box.addView(seek(12, 60, settings.sizeDp, { settings.sizeDp = it; crosshair.refresh() }))
        box.addView(tv("Warna", 10f, sub).apply { setPadding(0, px(4f), 0, px(3f)) })
        val colors = listOf(0xFF00E676.toInt(), 0xFFFF3B30.toInt(), 0xFF00E5FF.toInt(), 0xFFFFD60A.toInt(), 0xFFFFFFFF.toInt())
        val dots = colors.map { View(ctx) }
        fun paintDots() = dots.forEachIndexed { i, d ->
            val sel = settings.color == colors[i]
            d.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(colors[i])
                setStroke(px(if (sel) 3f else 1f), if (sel) red else Color.parseColor("#55FFFFFF"))
            }
        }
        val dotRow = LinearLayout(ctx)
        dots.forEachIndexed { i, d ->
            d.setOnClickListener { settings.color = colors[i]; paintDots(); crosshair.refresh() }
            dotRow.addView(d, LinearLayout.LayoutParams(px(28f), px(28f)).apply { marginEnd = px(10f) })
        }
        paintDots()
        box.addView(dotRow)
        box.addView(tv("Transparansi", 10f, sub).apply { setPadding(0, px(6f), 0, 0) })
        box.addView(seek(20, 100, settings.alpha, { settings.alpha = it; crosshair.refresh() }))
        box.addView(tv("Beberapa game melarang overlay crosshair. Gunakan sesuai aturan game.", 10f, sub).apply { setPadding(0, px(6f), 0, 0) })
        return box
    }

    // ---------------- tab LAYAR ----------------

    private fun buildLayar(): View {
        val col = vbox()
        col.addView(section("KECERAHAN"))
        val cur = runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrDefault(128)
        col.addView(seek(1, 255, cur, {}, onStop = { v -> scope.launch { engine.setBrightness(v) } }))

        col.addView(section("VOLUME"))
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        col.addView(seek(0, max, audio.getStreamVolume(AudioManager.STREAM_MUSIC), { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) }))

        col.addView(section("LAYAR"))
        col.addView(grid(listOf(
            tile("Kunci terang", { pb(K.LBRIGHT) }, tap = { toggleShell(K.LBRIGHT) }),
            tile("Kunci rotasi", { pb(K.LROT) }, tap = { toggleShell(K.LROT) }),
            tile("Layar nyala", { pb(K.KEEPON) }, tap = { setKeepOn(flip(K.KEEPON)) }),
            tile("Filter mata", { pb(K.EYE) }, { "${pi(K.EYELV)}% • tahan: ganti" },
                tap = { if (flip(K.EYE)) eye.show(pi(K.EYELV)) else eye.hide() },
                long = {
                    val next = when (pi(K.EYELV)) { 15 -> 25; 25 -> 40; 40 -> 55; else -> 15 }
                    engine.profiles.setInt(pkg(), K.EYELV, next)
                    if (pb(K.EYE)) eye.show(next)
                }),
        )))
        return col
    }
}
