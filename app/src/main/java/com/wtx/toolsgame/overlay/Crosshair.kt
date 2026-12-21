package com.wtx.toolsgame.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.io.File
import kotlin.math.max

class CrosshairSettings(ctx: Context) {
    private val p = ctx.getSharedPreferences("wtx_crosshair", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = p.getBoolean("enabled", false)
        set(v) { p.edit().putBoolean("enabled", v).apply() }
    /** 0 titik, 1 plus, 2 cincin, 3 plus + titik, 4 gambar sendiri */
    var style: Int
        get() = p.getInt("style", 1)
        set(v) { p.edit().putInt("style", v).apply() }
    var sizeDp: Int
        get() = p.getInt("size", 24)
        set(v) { p.edit().putInt("size", v).apply() }
    var color: Int
        get() = p.getInt("color", 0xFF00E676.toInt())
        set(v) { p.edit().putInt("color", v).apply() }
    /** 20..100 */
    var alpha: Int
        get() = p.getInt("alpha", 90)
        set(v) { p.edit().putInt("alpha", v).apply() }
}

class CrosshairView(ctx: Context, private val s: CrosshairSettings) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var bmp: Bitmap? = null
    private var bmpStamp = 0L

    private fun image(): Bitmap? {
        val f = File(context.filesDir, "crosshair.png")
        if (!f.exists()) return null
        if (f.lastModified() != bmpStamp) { bmp = BitmapFactory.decodeFile(f.path); bmpStamp = f.lastModified() }
        return bmp
    }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val cx = width / 2f
        val cy = height / 2f
        val r = s.sizeDp * d
        paint.color = s.color
        paint.alpha = s.alpha * 255 / 100
        paint.strokeWidth = max(1.5f * d, r / 10f)
        paint.strokeCap = Paint.Cap.ROUND
        val dotR = max(2f * d, r / 7f)
        val img = if (s.style == 4) image() else null
        if (img != null) {
            paint.style = Paint.Style.FILL
            c.drawBitmap(img, null, RectF(cx - r, cy - r, cx + r, cy + r), paint)
            return
        }
        when (s.style) {
            0 -> { paint.style = Paint.Style.FILL; c.drawCircle(cx, cy, dotR, paint) }
            1 -> arms(c, cx, cy, r, 0f)
            2 -> {
                paint.style = Paint.Style.STROKE
                c.drawCircle(cx, cy, r * 0.6f, paint)
                paint.style = Paint.Style.FILL
                c.drawCircle(cx, cy, dotR * 0.8f, paint)
            }
            else -> {
                arms(c, cx, cy, r, r * 0.3f)
                paint.style = Paint.Style.FILL
                c.drawCircle(cx, cy, dotR * 0.8f, paint)
            }
        }
    }

    private fun arms(c: Canvas, cx: Float, cy: Float, r: Float, gap: Float) {
        paint.style = Paint.Style.STROKE
        c.drawLine(cx - r, cy, cx - gap, cy, paint)
        c.drawLine(cx + gap, cy, cx + r, cy, paint)
        c.drawLine(cx, cy - r, cx, cy - gap, paint)
        c.drawLine(cx, cy + gap, cx, cy + r, paint)
    }
}

/** Jendela overlay kecil di tengah layar; tidak menerima sentuhan sehingga tidak mengganggu game. */
class CrosshairOverlay(private val ctx: Context, private val s: CrosshairSettings) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: CrosshairView? = null

    private fun params(): WindowManager.LayoutParams {
        val px = ((s.sizeDp * 2 + 8) * ctx.resources.displayMetrics.density).toInt()
        return WindowManager.LayoutParams(
            px, px, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER }
    }

    fun refresh() {
        if (!s.enabled) { hide(); return }
        val v = view
        if (v == null) {
            view = CrosshairView(ctx, s).also { runCatching { wm.addView(it, params()) } }
        } else {
            runCatching { wm.updateViewLayout(v, params()) }
            v.invalidate()
        }
    }

    fun hide() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }
}
