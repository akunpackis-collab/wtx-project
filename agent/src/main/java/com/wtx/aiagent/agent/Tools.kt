package com.wtx.aiagent.agent

import com.wtx.aiagent.core.Native
import com.wtx.aiagent.data.Store
import com.wtx.aiagent.net.Api
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

class ToolDef(val name: String, val description: String, val schema: String, val label: String, val defaultOn: Boolean = true)

/** Alat bawaan. Hanya membaca waktu, menghitung, catatan di sandbox aplikasi, dan (opsional) GET publik. */
object Tools {
    val all = listOf(
        ToolDef(
            "get_current_time", "Get the current date and time. Optional IANA timezone.",
            """{"type":"object","properties":{"timezone":{"type":"string","description":"e.g. Asia/Jakarta"}}}""",
            "Waktu sekarang",
        ),
        ToolDef(
            "calculator", "Evaluate a math expression. Supports + - * / % ^, sqrt, abs, sin, cos, tan, ln, log, exp, floor, ceil, round, min, max, pow, pi, e.",
            """{"type":"object","properties":{"expression":{"type":"string"}},"required":["expression"]}""",
            "Kalkulator",
        ),
        ToolDef(
            "note_write", "Save or overwrite a note on the user's device.",
            """{"type":"object","properties":{"title":{"type":"string"},"content":{"type":"string"}},"required":["title","content"]}""",
            "Tulis catatan",
        ),
        ToolDef(
            "note_read", "Read a saved note by title.",
            """{"type":"object","properties":{"title":{"type":"string"}},"required":["title"]}""",
            "Baca catatan",
        ),
        ToolDef("note_list", "List titles of saved notes.", """{"type":"object","properties":{}}""", "Daftar catatan"),
        ToolDef(
            "http_get", "Fetch a public web page or API over HTTP GET. Returns at most 20000 characters.",
            """{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}""",
            "Ambil halaman web (HTTP GET)", defaultOn = false,
        ),
    )

    fun enabled(): List<ToolDef> = all.filter { Store.toolOn(it.name, it.defaultOn) }

    suspend fun execute(name: String, argsJson: String): String {
        if (enabled().none { it.name == name }) return "Galat: alat '$name' tidak tersedia"
        val args = try {
            JSONObject(argsJson.ifBlank { "{}" })
        } catch (e: org.json.JSONException) {
            return "Galat: argumen bukan JSON yang valid"
        }
        return try {
            runInterruptible(Dispatchers.IO) {
                when (name) {
                    "get_current_time" -> time(args.optString("timezone"))
                    "calculator" -> calc(args.optString("expression"))
                    "note_write" -> noteWrite(args.optString("title"), args.optString("content"))
                    "note_read" -> noteRead(args.optString("title"))
                    "note_list" -> noteList()
                    "http_get" -> httpGet(args.optString("url"))
                    else -> "Galat: alat tidak dikenal"
                }
            }
        } catch (e: java.io.IOException) {
            "Galat: ${e.message}"
        } catch (e: RuntimeException) {
            if (e is kotlin.coroutines.cancellation.CancellationException) throw e
            "Galat: ${e.message}"
        }
    }

    private fun time(tz: String): String {
        val zone = if (tz.isBlank()) ZoneId.systemDefault() else runCatching { ZoneId.of(tz) }.getOrNull()
            ?: return "Galat: zona waktu tidak dikenal"
        return ZonedDateTime.now(zone).format(DateTimeFormatter.ISO_ZONED_DATE_TIME)
    }

    private fun calc(expr: String): String {
        if (!Native.loaded) return "Galat: library native tidak termuat"
        val r = Native.calc(expr) ?: return "Galat: kalkulator gagal"
        return if (r.startsWith("=")) r.substring(1) else "Galat: " + r.removePrefix("!")
    }

    private fun noteDir() = File(Store.filesDir, "notes").apply { mkdirs() }

    private fun noteFile(title: String): File? {
        val safe = title.trim().replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(60)
        return if (safe.isBlank()) null else File(noteDir(), "$safe.txt")
    }

    private fun noteWrite(title: String, content: String): String {
        val f = noteFile(title) ?: return "Galat: judul kosong"
        if (content.length > 20_000) return "Galat: isi terlalu panjang (maks 20000)"
        if (!f.exists() && (noteDir().list()?.size ?: 0) >= 200) return "Galat: jumlah catatan sudah maksimal"
        f.writeText(content)
        return "Tersimpan: ${f.nameWithoutExtension}"
    }

    private fun noteRead(title: String): String {
        val f = noteFile(title) ?: return "Galat: judul kosong"
        return if (f.exists()) f.readText() else "Catatan tidak ditemukan"
    }

    private fun noteList(): String =
        noteDir().listFiles()?.map { it.nameWithoutExtension }?.sorted()?.joinToString("\n")
            ?.ifEmpty { null } ?: "Belum ada catatan"

    // ---- http_get: hanya alamat publik, termasuk pada setiap redirect ----
    private fun isPrivate(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return true
        val b = a.address
        if (b.size == 16 && (b[0].toInt() and 0xFE) == 0xFC) return true
        return b.size == 4 && ((b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64 || b[0].toInt() == 0)
    }

    private val publicDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val found = Dns.SYSTEM.lookup(hostname)
            if (found.any { isPrivate(it) }) throw UnknownHostException("alamat lokal/privat diblokir: $hostname")
            return found
        }
    }

    private val web by lazy {
        Api.client.newBuilder()
            .dns(publicDns)
            .proxy(java.net.Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun httpGet(url: String): String {
        var next = url.trim().toHttpUrlOrNull() ?: return "Galat: URL tidak valid (harus http/https)"
        repeat(5) {
            // OkHttp tidak memanggil Dns untuk host berupa IP literal, jadi diperiksa di sini.
            val host = next.host
            if (host.contains(':') || host.all { c -> c.isDigit() || c == '.' }) {
                if (isPrivate(InetAddress.getByName(host))) return "Galat: alamat lokal/privat diblokir"
            }
            val req = Request.Builder().url(next).header("User-Agent", "WTX-AI-Agent/0.1").build()
            web.newCall(req).execute().use { r ->
                if (!r.isRedirect) {
                    val raw = r.peekBody(200_000).string()
                    val html = r.header("Content-Type").orEmpty().contains("html")
                    val text = if (html) stripHtml(raw) else raw
                    return "HTTP ${r.code}\n${text.take(20_000)}"
                }
                next = r.header("Location")?.let { loc -> r.request.url.resolve(loc) }
                    ?: return "Galat: redirect tidak valid"
            }
        }
        return "Galat: terlalu banyak redirect"
    }

    private fun stripHtml(s: String): String = s
        .replace(Regex("(?is)<(script|style|noscript)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?s)<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
        .replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\s*\\n\\s*(\\n\\s*)+"), "\n\n")
        .trim()
}
