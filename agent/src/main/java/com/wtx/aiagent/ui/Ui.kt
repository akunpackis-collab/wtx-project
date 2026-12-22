package com.wtx.aiagent.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object Ui {
    const val BG = 0xFF0F1115.toInt()
    const val SURFACE = 0xFF1A1D24.toInt()
    const val USER = 0xFF2B4C7E.toInt()
    const val ACCENT = 0xFF4C8DFF.toInt()
    const val TEXT = 0xFFE6E8EB.toInt()
    const val MUTED = 0xFF8B93A1.toInt()
    const val DANGER = 0xFFFF6B6B.toInt()

    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    fun round(c: Context, color: Int, radius: Int = 12) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(c, radius).toFloat()
    }

    fun text(c: Context, s: String, size: Float = 15f, color: Int = TEXT) = TextView(c).apply {
        text = s
        textSize = size
        setTextColor(color)
    }

    fun button(c: Context, s: String, color: Int = SURFACE, onClick: () -> Unit) = Button(c).apply {
        text = s
        isAllCaps = false
        setTextColor(TEXT)
        background = round(c, color, 10)
        minWidth = dp(c, 48)
        minimumWidth = dp(c, 48)
        minHeight = dp(c, 44)
        setPadding(dp(c, 12), 0, dp(c, 12), 0)
        setOnClickListener { onClick() }
    }

    fun input(c: Context, hint: String, value: String = "") = EditText(c).apply {
        this.hint = hint
        setText(value)
        textSize = 15f
        setTextColor(TEXT)
        setHintTextColor(MUTED)
        background = round(c, SURFACE, 10)
        setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10))
    }

    fun column(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    fun row(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }

    fun lp(c: Context, w: Int = MATCH, h: Int = WRAP, top: Int = 0, start: Int = 0, weight: Float = 0f) =
        LinearLayout.LayoutParams(w, h, weight).apply {
            topMargin = dp(c, top)
            marginStart = dp(c, start)
        }

    /** Halaman formulir/daftar yang bisa digulir. Mengembalikan (root, kolom isi). */
    fun page(c: Context, title: String): Pair<ScrollView, LinearLayout> {
        val col = column(c).apply { setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 24)) }
        col.addView(text(c, title, 22f))
        val scroll = ScrollView(c).apply {
            setBackgroundColor(BG)
            addView(col)
        }
        return scroll to col
    }
}
