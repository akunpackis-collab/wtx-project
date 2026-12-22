package com.wtx.aiagent.ui

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan

/** Markdown ringkas: blok kode, judul, daftar, tebal, miring, kode inline. Dirender sekali setelah stream selesai. */
object Markdown {
    private const val CODE_BG = 0x33FFFFFF
    private val inline = Regex("`([^`\\n]+)`|\\*\\*([^*\\n]+)\\*\\*|(?<![*\\w])\\*([^*\\s][^*\\n]*?)\\*(?![*\\w])")
    private val heading = Regex("^(#{1,6})\\s+(.*)$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")

    fun render(src: String): CharSequence {
        val out = SpannableStringBuilder()
        var inCode = false
        var codeStart = 0
        val lines = src.split('\n')
        for ((i, line) in lines.withIndex()) {
            if (line.trimStart().startsWith("```")) {
                if (inCode) code(out, codeStart, out.length) else codeStart = out.length
                inCode = !inCode
                continue
            }
            if (inCode) {
                out.append(line)
            } else {
                val h = heading.find(line)
                val b = bullet.find(line)
                when {
                    h != null -> {
                        val start = out.length
                        appendInline(out, h.groupValues[2])
                        span(out, StyleSpan(Typeface.BOLD), start)
                        span(out, RelativeSizeSpan(if (h.groupValues[1].length <= 2) 1.25f else 1.1f), start)
                    }
                    b != null -> {
                        out.append(b.groupValues[1]).append("•  ")
                        appendInline(out, b.groupValues[2])
                    }
                    else -> appendInline(out, line)
                }
            }
            if (i < lines.size - 1) out.append('\n')
        }
        if (inCode) code(out, codeStart, out.length)
        return out
    }

    private fun span(out: SpannableStringBuilder, what: Any, start: Int, end: Int = out.length) {
        if (end > start) out.setSpan(what, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun code(out: SpannableStringBuilder, start: Int, end: Int) {
        span(out, TypefaceSpan("monospace"), start, end)
        span(out, BackgroundColorSpan(CODE_BG), start, end)
    }

    private fun appendInline(out: SpannableStringBuilder, s: String) {
        var last = 0
        for (m in inline.findAll(s)) {
            out.append(s, last, m.range.first)
            val start = out.length
            val g = m.groups
            when {
                g[1] != null -> { out.append(g[1]!!.value); code(out, start, out.length) }
                g[2] != null -> { out.append(g[2]!!.value); span(out, StyleSpan(Typeface.BOLD), start) }
                else -> { out.append(g[3]!!.value); span(out, StyleSpan(Typeface.ITALIC), start) }
            }
            last = m.range.last + 1
        }
        out.append(s, last, s.length)
    }
}
