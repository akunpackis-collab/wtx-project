package com.wtx.aiagent.core

/**
 * Jembatan ke Rust (rust/agent-jni): decoder stream untuk tiga protokol, kalkulator, ekstraksi galat HTTP.
 */
object Native {
    val loaded: Boolean = runCatching { System.loadLibrary("agent_jni") }.isSuccess

    @JvmStatic external fun streamNew(kind: Int): Long
    @JvmStatic external fun streamFeed(h: Long, data: ByteArray, len: Int): String?
    @JvmStatic external fun streamFinish(h: Long): String?
    @JvmStatic external fun streamFree(h: Long)
    @JvmStatic external fun calc(expr: String): String?
    @JvmStatic external fun extractError(body: String): String?
}

/** Event stream seragam dari Rust. */
sealed class Ev {
    data class Text(val s: String) : Ev()
    data class Reasoning(val s: String) : Ev()
    data class ToolStart(val index: Int, val id: String, val name: String) : Ev()
    data class ToolArgs(val index: Int, val frag: String) : Ev()
    data class Done(val reason: String) : Ev()
    data class Usage(val input: Long, val output: Long) : Ev()
    data class Err(val msg: String) : Ev()
}

object Wire {
    private fun unesc(s: String): String {
        if (s.indexOf('\\') < 0) return s
        val o = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> o.append('\t')
                    'n' -> o.append('\n')
                    'r' -> o.append('\r')
                    else -> o.append(s[i + 1])
                }
                i += 2
            } else {
                o.append(c)
                i++
            }
        }
        return o.toString()
    }

    fun parse(text: String?): List<Ev> {
        if (text.isNullOrEmpty()) return emptyList()
        val out = ArrayList<Ev>()
        for (line in text.split('\n')) {
            if (line.isEmpty()) continue
            val f = line.split('\t')
            val ev: Ev? = when (f[0]) {
                "T" -> Ev.Text(unesc(f.getOrElse(1) { "" }))
                "R" -> Ev.Reasoning(unesc(f.getOrElse(1) { "" }))
                "S" -> Ev.ToolStart(f.getOrElse(1) { "0" }.toIntOrNull() ?: 0, unesc(f.getOrElse(2) { "" }), unesc(f.getOrElse(3) { "" }))
                "A" -> Ev.ToolArgs(f.getOrElse(1) { "0" }.toIntOrNull() ?: 0, unesc(f.getOrElse(2) { "" }))
                "D" -> Ev.Done(unesc(f.getOrElse(1) { "" }))
                "U" -> Ev.Usage(f.getOrElse(1) { "0" }.toLongOrNull() ?: 0, f.getOrElse(2) { "0" }.toLongOrNull() ?: 0)
                "E" -> Ev.Err(unesc(f.getOrElse(1) { "" }))
                else -> null
            }
            if (ev != null) out.add(ev)
        }
        return out
    }
}

/** Satu decoder stream; tutup setelah selesai. Dipakai satu thread. */
class NativeStream(kind: Int) : java.io.Closeable {
    private var h: Long

    init {
        check(Native.loaded) { "Library native (agent_jni) tidak termuat di perangkat ini" }
        h = Native.streamNew(kind)
    }

    fun feed(buf: ByteArray, n: Int): List<Ev> = if (h == 0L) emptyList() else Wire.parse(Native.streamFeed(h, buf, n))
    fun finish(): List<Ev> = if (h == 0L) emptyList() else Wire.parse(Native.streamFinish(h))

    override fun close() {
        if (h != 0L) {
            Native.streamFree(h)
            h = 0L
        }
    }
}
