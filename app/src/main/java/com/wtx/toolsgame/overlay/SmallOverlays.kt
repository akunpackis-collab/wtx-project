package com.wtx.toolsgame.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView

private fun flags() = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

/** Monitor melayang kecil (FPS, CPU, RAM, suhu, baterai). Pojok dapat dipindah: 0 kiri-atas, 1 kanan-atas, 2 kiri-bawah, 3 kanan-bawah. */
class MiniMonitor(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = ctx.getSharedPreferences("wtx_panel", Context.MODE_PRIVATE)
    private var view: TextView? = null
    var corner: Int
        get() = prefs.getInt("mini_corner", 1)
        private set(v) { prefs.edit().putInt("mini_corner", v).apply() }

    private fun params(): WindowManager.LayoutParams {
        val g = when (corner) {
            0 -> Gravity.TOP or Gravity.START
            1 -> Gravity.TOP or Gravity.END
            2 -> Gravity.BOTTOM or Gravity.START
            else -> Gravity.BOTTOM or Gravity.END
        }
        val m = (6 * ctx.resources.displayMetrics.density).toInt()
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags(), PixelFormat.TRANSLUCENT,
        ).apply { gravity = g; x = m; y = m }
    }

    fun show() {
        if (view != null) return
        val d = ctx.resources.displayMetrics.density
        val v = TextView(ctx).apply {
            textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#99000000"))
            setPadding((6 * d).toInt(), (3 * d).toInt(), (6 * d).toInt(), (3 * d).toInt())
            text = "…"
        }
        runCatching { wm.addView(v, params()) }
        view = v
    }

    fun update(t: String) { view?.text = t }

    fun nextCorner(): Int {
        corner = (corner + 1) % 4
        view?.let { runCatching { wm.updateViewLayout(it, params()) } }
        return corner
    }

    fun hide() { view?.let { runCatching { wm.removeView(it) } }; view = null }
}

/** Filter mata: lapisan oranye hangat transparan di atas layar; tidak menerima sentuhan. */
class EyeFilter(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: View? = null

    fun show(levelPercent: Int) {
        val a = (levelPercent.coerceIn(5, 70) * 255 / 100)
        val color = Color.argb(a, 255, 140, 0)
        val v = view
        if (v != null) { v.setBackgroundColor(color); return }
        val nv = View(ctx).apply { setBackgroundColor(color) }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags() or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
        )
        runCatching { wm.addView(nv, p) }
        view = nv
    }

    fun hide() { view?.let { runCatching { wm.removeView(it) } }; view = null }
}
