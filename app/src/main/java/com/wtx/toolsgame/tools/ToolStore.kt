package com.wtx.toolsgame.tools

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ToolEntry(
    val id: String,
    val name: String,
    val version: Int,
    val description: String,
    val minSdk: Int,
    val games: List<String>, // kosong = semua game
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
)

enum class Compat { OK, SDK_TOO_OLD, WRONG_GAME }

/**
 * Tool Store. Modul adalah DATA deklaratif (JSON), bukan kode yang dieksekusi. Dengan begitu
 * tidak ada eksekusi kode unduhan; fungsinya dibatasi pada tipe yang sudah tertanam di APK
 * (mis. crosshair, filter layar, timer). Setiap unduhan diverifikasi SHA-256 terhadap indeks.
 *
 * Catatan keamanan: hash di indeks hanya membuktikan file cocok dengan indeks. Keaslian indeks sendiri
 * bergantung pada HTTPS ke host tepercaya. Penandatanganan indeks (mis. Ed25519) belum diimplementasikan.
 */
object ToolStore {

    private fun dir(ctx: Context) = File(ctx.filesDir, "tools").also { it.mkdirs() }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("wtx_tools", Context.MODE_PRIVATE)

    fun parseIndex(json: String): List<ToolEntry> {
        val arr = JSONObject(json).getJSONArray("tools")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            ToolEntry(
                o.getString("id"), o.getString("name"), o.getInt("version"),
                o.optString("description"), o.optInt("minSdk", 29),
                o.optJSONArray("games")?.let { g -> (0 until g.length()).map { g.getString(it) } } ?: emptyList(),
                o.getString("url"), o.getString("sha256").lowercase(), o.optLong("size", -1),
            )
        }
    }

    fun compatibility(t: ToolEntry, gamePkg: String? = null): Compat = when {
        Build.VERSION.SDK_INT < t.minSdk -> Compat.SDK_TOO_OLD
        gamePkg != null && t.games.isNotEmpty() && gamePkg !in t.games -> Compat.WRONG_GAME
        else -> Compat.OK
    }

    fun sha256(bytes: ByteArray): String =
        com.wtx.toolsgame.core.NativeCore.sha256(bytes)
            ?: MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Unduh indeks. Hanya HTTPS. */
    suspend fun fetchIndex(indexUrl: String): List<ToolEntry> = withContext(Dispatchers.IO) {
        require(indexUrl.startsWith("https://")) { "Indeks harus HTTPS" }
        parseIndex(httpGet(indexUrl).toString(Charsets.UTF_8))
    }

    /**
     * Unduh + verifikasi + simpan. Mengembalikan null jika sukses, atau pesan error.
     * File ditulis ke berkas sementara dan baru dipindah setelah hash cocok.
     */
    suspend fun install(ctx: Context, t: ToolEntry, onProgress: (Float) -> Unit = {}): String? = withContext(Dispatchers.IO) {
        if (!t.url.startsWith("https://")) return@withContext "URL bukan HTTPS"
        if (compatibility(t) != Compat.OK) return@withContext "Tidak kompatibel dengan perangkat ini"
        runCatching {
            val bytes = httpGet(t.url, onProgress, t.sizeBytes)
            if (t.sizeBytes > 0 && bytes.size.toLong() != t.sizeBytes) return@withContext "Ukuran file tidak sesuai"
            if (sha256(bytes) != t.sha256) return@withContext "Verifikasi integritas gagal (SHA-256 tidak cocok)"
            JSONObject(bytes.toString(Charsets.UTF_8)) // pastikan JSON valid
            val tmp = File(dir(ctx), "${t.id}.tmp"); tmp.writeBytes(bytes)
            if (!tmp.renameTo(File(dir(ctx), "${t.id}.json"))) return@withContext "Gagal menyimpan"
            prefs(ctx).edit().putInt("v_${t.id}", t.version).putString("n_${t.id}", t.name).putBoolean("e_${t.id}", true).apply()
            null
        }.getOrElse { it.message ?: "Unduhan gagal" }
    }

    fun uninstall(ctx: Context, id: String) {
        File(dir(ctx), "$id.json").delete()
        prefs(ctx).edit().remove("v_$id").remove("n_$id").remove("e_$id").apply()
    }

    fun setEnabled(ctx: Context, id: String, on: Boolean) = prefs(ctx).edit().putBoolean("e_$id", on).apply()

    fun installedIds(ctx: Context): List<String> =
        prefs(ctx).all.keys.filter { it.startsWith("v_") }.map { it.removePrefix("v_") }

    fun installedVersion(ctx: Context, id: String): Int? =
        prefs(ctx).getInt("v_$id", -1).takeIf { it >= 0 }

    fun isEnabled(ctx: Context, id: String) = prefs(ctx).getBoolean("e_$id", false)

    fun enabledNames(ctx: Context): List<String> =
        installedIds(ctx).filter { isEnabled(ctx, it) }.map { prefs(ctx).getString("n_$it", it) ?: it }

    fun hasUpdate(ctx: Context, t: ToolEntry): Boolean {
        val v = installedVersion(ctx, t.id) ?: return false
        return v < t.version
    }

    fun exportState(ctx: Context): JSONArray = JSONArray().also { a ->
        installedIds(ctx).forEach { id ->
            a.put(JSONObject().put("id", id).put("version", installedVersion(ctx, id)).put("enabled", isEnabled(ctx, id)))
        }
    }

    private fun httpGet(url: String, onProgress: (Float) -> Unit = {}, expected: Long = -1): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 20_000
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            val total = if (c.contentLengthLong > 0) c.contentLengthLong else expected
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192); var read = 0L
            c.inputStream.use { ins ->
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    out.write(buf, 0, n); read += n
                    if (read > 5_000_000) error("File terlalu besar")
                    if (total > 0) onProgress(read.toFloat() / total)
                }
            }
            return out.toByteArray()
        } finally { c.disconnect() }
    }
}
