package com.example.gamebooster

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Hal yang dikerjakan service atas permintaan panel. */
interface PanelActions {
    fun changed()
    fun screenshot()
    fun toggleRecording()
    fun toggleWifi()
    fun toggleBluetooth()
    fun open(page: String)
    fun stop()
    fun cleanRam()
    fun cleanCache()
}

/**
 * Panel dua sayap: statistik di kiri, tombol di kanan, tengah layar tetap milik game.
 * Animasi hanya berjalan saat panel terbuka. Panggil dari main thread.
 */
class OverlayPanel(
    private val context: Context,
    private val booster: Booster,
    private val actions: PanelActions,
) {
    @Volatile var isOpen = false
        private set
    var fps: Float? = null
        set(value) {
            field = value
            updateMini()
        }
    var cpu: Int? = null
        set(value) {
            field = value
            updateMini()
        }
    var ping: Int? = null
        set(value) {
            field = value
            pingSamples.addLast(value)
            if (pingSamples.size > 20) pingSamples.removeFirst()
        }
    var wifiOn = false
    var bluetoothOn = false
    var recording = false
    var gameModeStatus = "-"
    var game: String? = null
    var category: Category = Category.GENERAL

    private val device = booster.device
    private val windows = context.getSystemService(WindowManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var handle: View? = null
    private val wings = mutableListOf<View>()
    private var crosshair: View? = null
    private var filter: View? = null
    private var mini: TextView? = null
    private var live: (() -> Unit)? = null
    private var tab = 0
    private var startedAt = 0L
    private var gridY = 0
    private var bodyRefresh: (() -> Unit)? = null
    private val pingSamples = ArrayDeque<Int?>()
    private var storageAt = 0L
    private var storageValue = 0L

    val isShown get() = handle != null || wings.isNotEmpty()

    private val ticker = object : Runnable {
        override fun run() {
            live?.invoke()
            handler.postDelayed(this, 1000)
        }
    }

    fun startSession() {
        pingSamples.clear()
        startedAt = SystemClock.elapsedRealtime()
    }

    fun show() {
        if (!isShown) showHandle()
        updateExtras()
    }

    fun hide() {
        removeMain()
        crosshair?.let { windows.removeView(it) }
        filter?.let { windows.removeView(it) }
        mini?.let { windows.removeView(it) }
        crosshair = null
        filter = null
        mini = null
    }

    /** Perbarui tombol setelah status Wi-Fi/Bluetooth/rekam berubah. */
    fun refresh() {
        if (isOpen && tab == 1) bodyRefresh?.invoke()
    }

    private fun removeMain() {
        handler.removeCallbacks(ticker)
        handle?.let { windows.removeView(it) }
        handle = null
        wings.forEach {
            it.animate().cancel()
            windows.removeView(it)
        }
        wings.clear()
        live = null
        bodyRefresh = null
        isOpen = false
    }

    private fun showHandle() {
        removeMain()
        var startY = 0f
        val bar = android.graphics.drawable.InsetDrawable(box(RED, 4), 0, dp(9), 0, dp(9))
        val strip = View(context).apply {
            background = bar
            alpha = 0.7f
            contentDescription = "Geser ke atas dari bawah untuk membuka panel Game Booster"
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> startY = event.rawY
                    MotionEvent.ACTION_UP -> {
                        val moved = startY - event.rawY
                        if (moved > dp(20) || abs(moved) < dp(6)) showPanel(true)
                    }
                }
                true
            }
            // Agar geseran tidak diambil gestur sistem Android.
            if (Build.VERSION.SDK_INT >= 29) {
                addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
                }
            }
        }
        // Sedikit di atas area gestur navigasi supaya tidak bentrok dengan gestur "home".
        add(strip, dp(160), dp(26), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(26))
        handle = strip
    }

    private fun showPanel(animate: Boolean) {
        removeMain()
        val screen = context.resources.displayMetrics
        val landscape = screen.widthPixels > screen.heightPixels
        val height = minOf(dp(400), screen.heightPixels)
        val leftWidth = if (landscape) minOf(dp(214), screen.widthPixels * 30 / 100) else 0
        val rightWidth = minOf(dp(348), screen.widthPixels - leftWidth)

        if (landscape) addWing(leftWing(), leftWidth, height, Gravity.START, animate)
        addWing(rightWing(landscape), rightWidth, height, Gravity.END, animate)
        isOpen = true
        handler.post(ticker)
    }

    private fun addWing(view: View, width: Int, height: Int, side: Int, animate: Boolean) {
        add(view, width, height, side or Gravity.CENTER_VERTICAL)
        wings.add(view)
        if (animate) {
            view.translationX = if (side == Gravity.START) -width.toFloat() else width.toFloat()
            view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            view.animate().translationX(0f).setDuration(200)
                .withEndAction { view.setLayerType(View.LAYER_TYPE_NONE, null) }.start()
        }
    }

    private fun wing() = LinearLayout(context).apply {
        background = AngledBox(PANEL, RED, dp(30).toFloat(), dp(2).toFloat())
        setPadding(dp(10), dp(8), dp(10), dp(6))
    }

    private fun leftWing(): View {
        val column = wing().apply { orientation = LinearLayout.VERTICAL }
        column.addView(text("GAME SPACE", 16f, Color.WHITE).apply { letterSpacing = 0.12f })
        column.addView(View(context).apply { setBackgroundColor(RED) }, LinearLayout.LayoutParams(dp(64), dp(2)))
        val gauge = Gauge(context, !device.lowEnd)
        column.addView(gauge, LinearLayout.LayoutParams(-1, 0, 1f))

        val values = listOf("RAM", "BAT", "SUHU", "PING", "CPU", "DISK", "JITTER", "LOSS").map { name ->
            val cell = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = AngledBox(CARD, EDGE, dp(5).toFloat(), dp(1).toFloat())
                setPadding(dp(8), dp(3), dp(6), dp(3))
            }
            cell.addView(text(name, 9f, PINK), LinearLayout.LayoutParams(0, -2, 1f))
            val value = text("--", 12f, Color.WHITE)
            cell.addView(value)
            cell to value
        }
        for (pair in values.chunked(2)) {
            val line = LinearLayout(context)
            pair.forEach { (cell, _) ->
                line.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { margin(dp(2)) })
            }
            column.addView(line)
        }
        column.addView(text("${device.name} · Android ${device.android} · ${device.maxHz}Hz", 9f, GREY))

        live = {
            val memory = ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
            val used = ((memory.totalMem - memory.availMem) * 100 / memory.totalMem).toInt()
            val level = battery()?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
            gauge.set(fps?.let { "%.0f".format(it) } ?: "--", used)
            values[0].second.text = "$used%"
            values[1].second.text = "$level%"
            values[2].second.text = "%.0f°".format(temperature())
            values[3].second.text = ping?.let { "${it}ms" } ?: "--"
            values[4].second.text = cpu?.let { "$it%" } ?: "--"
            values[5].second.text = "${storagePercent()}%"
            values[6].second.text = jitterMs()?.let { "${it}ms" } ?: "--"
            values[7].second.text = lossPercent()?.let { "$it%" } ?: "--"
        }
        return column
    }

    private fun rightWing(landscape: Boolean): View {
        val root = wing()
        val rail = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val railTiles = mutableListOf<LinearLayout>()
        listOf(
            "TURBO" to R.drawable.ic_bolt, "ALAT" to R.drawable.ic_aim,
            "LAYAR" to R.drawable.ic_sun, "SISTEM" to R.drawable.ic_gpu,
        ).forEachIndexed { index, (name, icon) ->
            val item = tile(icon, name, tab == index) {
                if (tab != index) {
                    tab = index
                    gridY = 0
                    railTiles.forEachIndexed { position, view -> restyle(view, position == tab) }
                    bodyRefresh?.invoke()
                }
            }
            railTiles.add(item)
            rail.addView(item, LinearLayout.LayoutParams(-1, dp(52)).apply { margin(dp(2)) })
        }
        rail.addView(tile(R.drawable.ic_pow, "OFF", false) { actions.stop() },
            LinearLayout.LayoutParams(-1, dp(52)).apply { margin(dp(2)) })
        root.addView(rail, LinearLayout.LayoutParams(dp(54), -1))

        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val badge = text("", 10f, OK)
        top.addView(badge)
        val clock = text("", 10f, GREY).apply { gravity = Gravity.END }
        top.addView(clock, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        top.addView(text("✕", 15f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            contentDescription = "Tutup panel"
            setOnClickListener { showHandle() }
        }, LinearLayout.LayoutParams(dp(36), dp(28)))
        body.addView(top)

        val stats = live
        live = {
            stats?.invoke()
            val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
            val now = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            var info = "$now  main %02d:%02d:%02d"
                .format(seconds / 3600, seconds / 60 % 60, seconds % 60)
            if (!landscape) info += "  ${fps?.let { "%.0f".format(it) } ?: "--"} FPS"
            clock.text = info
            badge.text = if (game != null) "● BOOST AKTIF" else "● SIAGA"
            badge.setTextColor(if (game != null) OK else GREY)
        }

        // Ganti isi tab tanpa membuat ulang jendela overlay: jauh lebih ringan.
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        bodyRefresh = {
            content.removeAllViews()
            when (tab) {
                0 -> turboTab(content)
                1 -> toolsTab(content)
                2 -> screenTab(content)
                else -> systemTab(content)
            }
        }
        bodyRefresh?.invoke()
        body.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(text("by ishaqq", 9f, GREY).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.3f
        })
        root.addView(body, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(6) })
        return root
    }

    private fun turboTab(parent: LinearLayout) {
        segments(parent, null, Mode.values().map { mode ->
            Triple(mode.label, booster.mode == mode) {
                booster.mode = mode
                changed()
            }
        })
        // Batas FPS hanya jika HP punya Android Game Mode.
        if (device.fpsLimits.isNotEmpty() && (!Caps.ready || Caps.gameMode)) {
            segments(parent, "BATAS FPS", device.fpsLimits.map { limit ->
                Triple("$limit", booster.fpsLimit == limit) {
                    // Ketuk lagi untuk melepas batas.
                    booster.fpsLimit = if (booster.fpsLimit == limit) 0 else limit
                    changed()
                }
            })
        }
        grid(parent, mutableListOf<View>(
            toggle(R.drawable.ic_net, "Ping boost", "pingboost"),
            toggle(R.drawable.ic_bolt, "Prioritas", "priority"),
            toggle(R.drawable.ic_trash, "Auto cache", "cache"),
            toggle(R.drawable.ic_kill, "Tutup paksa", "kill"),
            toggle(R.drawable.ic_fps, "Monitor", "mini") {
                booster.prefs.edit()
                    .putInt("mini_corner", (booster.prefs.getInt("mini_corner", 0) + 1) % 4).apply()
                mini?.let { windows.removeView(it) }
                mini = null
                updateExtras()
            },
            toggle(R.drawable.ic_user, "Profil game", "profile"),
            toggle(R.drawable.ic_rocket, "Jaga RAM", "ramguard"),
            toggle(R.drawable.ic_gpu, "Optimasi game", "dexopt"),
        ).also { list ->
            if (device.maxHz > 60) list.add(toggle(R.drawable.ic_hz, "Kunci ${device.maxHz}Hz", "hz"))
            list.add(tile(R.drawable.ic_rocket, "RAM Boost", false) { actions.cleanRam() })
        })
        val status = "Mode game: $gameModeStatus" + (thermalStatus()?.let { " · $it" } ?: "")
        parent.addView(text(status, 9f, GREY))
    }

    /** Hanya setelan yang benar-benar didukung HP ini yang ditampilkan. */
    private fun systemTab(parent: LinearLayout) {
        val items = mutableListOf(
            toggle(R.drawable.ic_hz, "Animasi 0", "anim"),
            toggle(R.drawable.ic_wifi, "Scan off", "scan"),
        )
        if (Caps.ready) {
            if (Caps.gpuDriver) items.add(toggle(R.drawable.ic_gpu, "Driver GPU", "driver"))
            if (Caps.wifiLowLatency) items.add(toggle(R.drawable.ic_wifi, "Wi-Fi cepat", "wifill"))
            if (Caps.haptic) items.add(toggle(R.drawable.ic_haptic, "Getar off", "haptic"))
            if (Caps.touchSounds) items.add(toggle(R.drawable.ic_sound, "Suara sentuh", "touchsound"))
            if (Caps.powerSaver) items.add(toggle(R.drawable.ic_batt, "Hemat daya off", "lowpower"))
            if (Caps.adaptiveBattery) items.add(toggle(R.drawable.ic_batt, "Adaptif off", "adaptive"))
            if (Caps.nightLight) items.add(toggle(R.drawable.ic_night, "Night light off", "night"))
        }
        grid(parent, items)
        parent.addView(text(
            if (Caps.ready) "Hanya setelan yang didukung HP ini yang tampil"
            else "Memeriksa dukungan HP (butuh Shizuku aktif)...",
            9f, GREY,
        ))
    }

    private fun toolsTab(parent: LinearLayout) {
        val items = mutableListOf<View>(
            tile(R.drawable.ic_cam, "Screenshot", false) { actions.screenshot() },
            tile(R.drawable.ic_rec, if (recording) "Stop rekam" else "Rekam", recording) {
                actions.toggleRecording()
            },
            toggle(R.drawable.ic_mute, "Senyap", "dnd"),
            toggle(R.drawable.ic_pop, "Blok popup", "popup"),
            toggle(R.drawable.ic_heat, "Suhu ${booster.prefs.getInt("heat_limit", 43)}°", "heat") {
                cycle("heat_limit", listOf(40, 43, 45), 43)
            },
            toggle(R.drawable.ic_batt, "Alarm baterai", "lowbat"),
            toggle(R.drawable.ic_time, "Rehat ${booster.prefs.getInt("break_min", 60)}m", "break") {
                cycle("break_min", listOf(30, 60, 90), 60)
            },
            tile(R.drawable.ic_hist, "Riwayat", false) { actions.open(ToolsActivity.HISTORY) },
        )
        // Crosshair hanya untuk game FPS.
        if (category == Category.FPS) {
            items.add(2, toggle(R.drawable.ic_aim, "Crosshair", "crosshair") {
                actions.open(ToolsActivity.CROSSHAIR)
            })
        }
        if (device.hasWifi) {
            items.add(tile(R.drawable.ic_wifi, "Wi-Fi", wifiOn) { actions.toggleWifi() })
        }
        if (device.hasBluetooth) {
            items.add(tile(R.drawable.ic_bt, "Bluetooth", bluetoothOn) { actions.toggleBluetooth() })
        }
        items.add(tile(R.drawable.ic_net, "Server ping", false) { actions.open(ToolsActivity.SERVER) })
        items.add(tile(R.drawable.ic_broom, "Kecualikan", false) { actions.open(ToolsActivity.EXCLUDE) })
        grid(parent, items)
    }

    private fun screenTab(parent: LinearLayout) {
        val scroll = ScrollView(context)
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(text("Kecerahan", 11f, GREY))
        val brightness = booster.brightness.takeIf { it >= 0 }
            ?: Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        column.addView(slider("Kecerahan", 255, brightness) {
            booster.brightness = maxOf(it, 5)
            booster.prefs.edit().putBoolean("brightness", true).apply()
            changed()
        }, LinearLayout.LayoutParams(-1, dp(36)))
        column.addView(text("Volume media", 11f, GREY))
        val stream = AudioManager.STREAM_MUSIC
        column.addView(
            slider("Volume", audio.getStreamMaxVolume(stream), audio.getStreamVolume(stream)) {
                audio.setStreamVolume(stream, it, 0)
            },
            LinearLayout.LayoutParams(-1, dp(36)),
        )
        val tiles = listOf(
            toggle(R.drawable.ic_sun, "Kunci terang", "brightness"),
            toggle(R.drawable.ic_rot, "Kunci rotasi", "rotation"),
            toggle(R.drawable.ic_on, "Layar nyala", "awake"),
            toggle(R.drawable.ic_eye, "Filter mata", "eye"),
        )
        for (pair in tiles.chunked(2)) {
            val line = LinearLayout(context)
            pair.forEach {
                line.addView(it, LinearLayout.LayoutParams(0, dp(62), 1f).apply { margin(dp(2)) })
            }
            column.addView(line)
        }
        scroll.addView(column)
        parent.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun changed() {
        actions.changed()
        bodyRefresh?.invoke()
    }

    private fun cycle(key: String, options: List<Int>, fallback: Int) {
        val current = booster.prefs.getInt(key, fallback)
        booster.prefs.edit().putInt(key, options[(options.indexOf(current) + 1) % options.size]).apply()
        bodyRefresh?.invoke()
    }

    private fun toggle(icon: Int, title: String, key: String, onHold: (() -> Unit)? = null): View {
        val view = tile(icon, title, booster.flag(key)) { tapped ->
            booster.toggle(key)
            if (key == "profile") {
                // Mode dan batas FPS ikut profil game, jadi tampilan perlu dimuat ulang.
                actions.changed()
                bodyRefresh?.invoke()
            } else {
                restyle(tapped, booster.flag(key))
                if (key in LOCAL_KEYS) updateExtras() else actions.changed()
            }
        }
        if (onHold != null) {
            view.setOnLongClickListener {
                onHold()
                true
            }
        }
        return view
    }

    private fun segments(
        parent: LinearLayout,
        title: String?,
        options: List<Triple<String, Boolean, () -> Unit>>,
    ) {
        val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        if (title != null) {
            line.addView(text(title, 10f, PINK), LinearLayout.LayoutParams(dp(68), -2))
        }
        for ((name, selected, action) in options) {
            val item = text(name, 11f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                background = gradient(selected)
                setOnClickListener { flash(it, action) }
            }
            line.addView(item, LinearLayout.LayoutParams(0, -1, 1f).apply { margin(dp(2)) })
        }
        parent.addView(line, LinearLayout.LayoutParams(-1, dp(34)))
    }

    /** Kisi 3 kolom yang mengisi sisa tinggi panel. */
    private fun grid(parent: LinearLayout, tiles: List<View>) {
        val scroll = ScrollView(context)
        val table = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        for (row in tiles.chunked(3)) {
            val line = LinearLayout(context)
            for (index in 0 until 3) {
                val cell = row.getOrNull(index) ?: View(context)
                line.addView(cell, LinearLayout.LayoutParams(0, -1, 1f).apply { margin(dp(2)) })
            }
            table.addView(line, LinearLayout.LayoutParams(-1, dp(64)))
        }
        scroll.addView(table)
        scroll.post { scroll.scrollTo(0, gridY) }
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> gridY = y }
        parent.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun tileBackground(selected: Boolean) = AngledBox(
        if (selected) RED else CARD,
        if (selected) GLOW else EDGE,
        dp(9).toFloat(),
        dp(1).toFloat(),
        if (selected) ACTIVE else CARD_DARK,
    )

    /** Ubah tampilan tombol di tempat, tanpa membangun ulang panel. */
    private fun restyle(view: LinearLayout, selected: Boolean) {
        view.background = tileBackground(selected)
        (view.getChildAt(0) as ImageView).imageTintList =
            ColorStateList.valueOf(if (selected) Color.WHITE else GREY)
        view.contentDescription = "${view.tag} ${if (selected) "aktif" else ""}"
    }

    private fun tile(icon: Int, title: String, selected: Boolean, onClick: (LinearLayout) -> Unit) =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            tag = title
            background = tileBackground(selected)
            contentDescription = "$title ${if (selected) "aktif" else ""}"
            val image = ImageView(context).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(if (selected) Color.WHITE else GREY)
            }
            addView(image, LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(text(title, 10f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            setOnClickListener { view -> flash(view) { onClick(this) } }
        }

    private fun flash(view: View, action: () -> Unit) {
        view.alpha = 0.4f
        view.animate().alpha(1f).setDuration(90).start()
        handler.postDelayed({ if (isOpen) action() }, 90)
    }

    private fun slider(label: String, maximum: Int, current: Int, onDone: (Int) -> Unit) =
        SeekBar(context).apply {
            max = maximum
            progress = current
            contentDescription = label
            progressTintList = ColorStateList.valueOf(RED)
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) = Unit
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = onDone(bar.progress)
            })
        }

    // ---- Lapisan tambahan: crosshair, filter mata, mini FPS ----

    private fun updateExtras() {
        crosshair?.let { windows.removeView(it) }
        crosshair = null
        if (booster.flag("crosshair") && category == Category.FPS) addCrosshair()

        if (booster.flag("eye") && filter == null) {
            val shade = View(context).apply { setBackgroundColor(Color.argb(55, 255, 140, 0)) }
            addPassive(shade, -1, -1, Gravity.CENTER, 0.8f)
            filter = shade
        } else if (!booster.flag("eye")) {
            filter?.let { windows.removeView(it) }
            filter = null
        }

        if (booster.flag("mini") && mini == null) {
            val label = text("-- FPS", 10f, Color.WHITE).apply {
                background = box(PANEL, 4)
                setPadding(dp(6), dp(2), dp(6), dp(2))
            }
            val corners = listOf(
                Gravity.TOP or Gravity.END, Gravity.BOTTOM or Gravity.END,
                Gravity.BOTTOM or Gravity.START, Gravity.TOP or Gravity.START,
            )
            addPassive(label, -2, -2, corners[booster.prefs.getInt("mini_corner", 0)], 0.8f)
            mini = label
            updateMini()
        } else if (!booster.flag("mini")) {
            mini?.let { windows.removeView(it) }
            mini = null
        }
    }

    private fun addCrosshair() {
        val colors = listOf(RED, Color.GREEN, Color.CYAN, Color.YELLOW)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors[booster.prefs.getInt("cross_color", 0) % colors.size]
            strokeWidth = dp(2).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        val strokes = decodeStrokes(booster.prefs.getString("cross_draw", "")!!)
        val mark = object : View(context) {
            override fun onDraw(canvas: Canvas) {
                if (strokes.isNotEmpty()) {
                    drawStrokes(canvas, strokes, width.toFloat(), paint)
                    return
                }
                val x = width / 2f
                val y = height / 2f
                val arm = dp(12).toFloat()
                val gap = dp(3).toFloat()
                canvas.drawLine(x - arm, y, x - gap, y, paint)
                canvas.drawLine(x + gap, y, x + arm, y, paint)
                canvas.drawLine(x, y - arm, x, y - gap, paint)
                canvas.drawLine(x, y + gap, x, y + arm, paint)
            }
        }
        addPassive(mark, dp(44), dp(44), Gravity.CENTER, 0.8f)
        crosshair = mark
    }

    private fun updateMini() {
        val label = mini ?: return
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val ram = (memory.totalMem - memory.availMem) * 100 / memory.totalMem
        val level = battery()?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val parts = mutableListOf("FPS ${fps?.let { "%.0f".format(it) } ?: "--"}")
        cpu?.let { parts.add("CPU $it%") }
        parts.add("RAM $ram%")
        parts.add("%.0f°".format(temperature()))
        parts.add("BAT $level%")
        label.text = parts.joinToString("  ")
    }

    private fun storagePercent(): Long {
        val now = SystemClock.elapsedRealtime()
        if (now - storageAt > 10_000) {
            storageAt = now
            val disk = StatFs(Environment.getDataDirectory().path)
            storageValue = (disk.totalBytes - disk.availableBytes) * 100 / disk.totalBytes
        }
        return storageValue
    }

    private fun jitterMs(): Int? {
        val values = pingSamples.filterNotNull()
        if (values.size < 3) return null
        return values.zipWithNext { a, b -> abs(a - b) }.average().toInt()
    }

    private fun lossPercent(): Int? =
        if (pingSamples.size < 3) null else pingSamples.count { it == null } * 100 / pingSamples.size

    /** Status panas resmi Android 10+; null jika tidak tersedia. */
    private fun thermalStatus(): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        val power = context.getSystemService(PowerManager::class.java)
        return when (power.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "Suhu normal"
            PowerManager.THERMAL_STATUS_LIGHT -> "Mulai hangat"
            PowerManager.THERMAL_STATUS_MODERATE -> "Hangat"
            else -> "Panas, performa dibatasi"
        }
    }

    // ---- Utilitas ----

    fun temperature(): Float =
        (battery()?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f

    private fun battery(): Intent? =
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    private fun params(width: Int, height: Int, extraFlags: Int) = WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or extraFlags,
        PixelFormat.TRANSLUCENT,
    )

    private fun add(view: View, width: Int, height: Int, place: Int, x: Int = 0, y: Int = 0) {
        val params = params(width, height, 0)
        params.gravity = place
        params.x = x
        params.y = y
        windows.addView(view, params)
    }

    /** Lapisan yang tidak menerima sentuhan; alpha 0.8 agar sentuhan tembus di Android 12+. */
    private fun addPassive(view: View, width: Int, height: Int, place: Int, opacity: Float) {
        val params = params(width, height, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        params.gravity = place
        params.alpha = opacity
        windows.addView(view, params)
    }

    private fun text(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        includeFontPadding = false
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun box(fill: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
    }

    private fun gradient(selected: Boolean) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        if (selected) intArrayOf(RED, ACTIVE) else intArrayOf(CARD, CARD),
    ).apply {
        setStroke(dp(1), if (selected) GLOW else EDGE)
        cornerRadius = dp(3).toFloat()
    }

    private fun LinearLayout.LayoutParams.margin(value: Int) = setMargins(value, value, value, value)

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        val LOCAL_KEYS = setOf("crosshair", "eye", "mini", "heat", "break", "cache", "kill", "profile", "lowbat", "ramguard", "dexopt")
        val RED = Color.parseColor("#FF2337")
        val ACTIVE = Color.parseColor("#8B0B1B")
        val GLOW = Color.parseColor("#FF6673")
        val CARD = Color.parseColor("#26121A")
        val CARD_DARK = Color.parseColor("#12080C")
        val OK = Color.parseColor("#4ADE80")
        val EDGE = Color.parseColor("#4A1A24")
        val PANEL = Color.parseColor("#EE100A0E")
        val GREY = Color.parseColor("#B99AA1")
        val PINK = Color.parseColor("#FF8A94")
    }
}
