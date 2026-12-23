package com.example.gamebooster

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.LinearGradient
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.LinearInterpolator

/** Kotak dengan sudut kiri atas dan kanan bawah terpotong miring; isian bisa gradasi atas-bawah. */
class AngledBox(
    private val fill: Int,
    private val edge: Int,
    private val cut: Float,
    private val stroke: Float,
    private val fillEnd: Int = fill,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var shader: Shader? = null

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val half = stroke / 2
        val left = bounds.left + half
        val top = bounds.top + half
        val right = bounds.right - half
        val bottom = bounds.bottom - half
        path.reset()
        path.moveTo(left + cut, top)
        path.lineTo(right, top)
        path.lineTo(right, bottom - cut)
        path.lineTo(right - cut, bottom)
        path.lineTo(left, bottom)
        path.lineTo(left, top + cut)
        path.close()
        shader = if (fillEnd != fill && bounds.height() > 0) {
            LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(), fill, fillEnd, Shader.TileMode.CLAMP)
        } else null
    }

    override fun draw(canvas: Canvas) {
        if (path.isEmpty) return
        paint.style = Paint.Style.FILL
        paint.shader = shader
        paint.color = fill
        canvas.drawPath(path, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = edge
        canvas.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Reaktor FPS: cincin pemakaian RAM, busur berputar, angka FPS di tengah. */
class Gauge(context: Context, private val animated: Boolean) : View(context) {
    private val density = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val area = RectF()
    private val hexagon = Path()
    private var fps = "--"
    private var percent = 0
    private var spin = 0f
    private var lastDrawn = 0f
    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 4000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        // Gambar ulang ~10 kali per detik saja agar ringan; animasi tetap terlihat halus.
        addUpdateListener {
            val value = it.animatedValue as Float
            if (value < lastDrawn || value - lastDrawn >= 9f) {
                lastDrawn = value
                spin = value
                invalidate()
            }
        }
    }

    fun set(newFps: String, ramPercent: Int) {
        fps = newFps
        percent = ramPercent
        contentDescription = "FPS $newFps, RAM $ramPercent persen"
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animated) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = minOf(width, height) / 2f - 4 * density
        if (radius <= 0) return
        val x = width / 2f
        val y = height / 2f

        line.color = RED
        line.strokeWidth = 2 * density
        area.set(x - radius, y - radius, x + radius, y + radius)
        for (i in 0 until 3) canvas.drawArc(area, spin + i * 120, 34f, false, line)

        val ring = radius * 0.78f
        area.set(x - ring, y - ring, x + ring, y + ring)
        line.strokeWidth = 5 * density
        line.color = DIM
        canvas.drawArc(area, 135f, 270f, false, line)
        line.color = RED
        line.setShadowLayer(6 * density, 0f, 0f, RED)
        canvas.drawArc(area, 135f, 270f * percent / 100, false, line)

        val core = radius * 0.6f
        hexagon.reset()
        for (i in 0 until 6) {
            val angle = Math.toRadians(60.0 * i - 90)
            val px = x + core * Math.cos(angle).toFloat()
            val py = y + core * Math.sin(angle).toFloat()
            if (i == 0) hexagon.moveTo(px, py) else hexagon.lineTo(px, py)
        }
        hexagon.close()
        fill.color = Color.parseColor("#3D0912")
        canvas.drawPath(hexagon, fill)
        line.strokeWidth = 1.5f * density
        canvas.drawPath(hexagon, line)
        line.clearShadowLayer()

        words.color = Color.WHITE
        words.textSize = radius * 0.5f
        canvas.drawText(fps, x, y + radius * 0.12f, words)
        words.color = Color.parseColor("#FF8A94")
        words.textSize = radius * 0.15f
        canvas.drawText("FPS", x, y + radius * 0.36f, words)
    }

    private companion object {
        val RED = Color.parseColor("#FF2337")
        val DIM = Color.parseColor("#3A141B")
    }
}
