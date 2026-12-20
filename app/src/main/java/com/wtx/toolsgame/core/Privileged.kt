package com.wtx.toolsgame.core

import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import rikka.shizuku.Shizuku

enum class AccessMethod { ROOT, SHIZUKU, NONE }

data class ShellResult(val ok: Boolean, val out: String, val err: String, val method: AccessMethod)

/**
 * Menjalankan perintah shell dengan akses terbaik yang tersedia.
 * Root diutamakan; Shizuku sebagai alternatif. Tanpa keduanya, perintah ditolak
 * (tidak ada fallback diam-diam) supaya pemanggil bisa menonaktifkan fitur dengan aman.
 */
object Privileged {

    @Volatile private var rootCache: Boolean? = null

    fun hasRoot(forceCheck: Boolean = false): Boolean {
        if (!forceCheck) rootCache?.let { return it }
        val r = runCatching {
            val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor() == 0 && out.contains("uid=0")
        }.getOrDefault(false)
        rootCache = r
        return r
    }

    fun shizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun shizukuGranted(): Boolean = runCatching {
        shizukuRunning() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestShizuku(requestCode: Int = 1001) {
        runCatching { if (shizukuRunning() && !Shizuku.shouldShowRequestPermissionRationale()) Shizuku.requestPermission(requestCode) }
    }

    fun best(): AccessMethod = when {
        hasRoot() -> AccessMethod.ROOT
        shizukuGranted() -> AccessMethod.SHIZUKU
        else -> AccessMethod.NONE
    }

    suspend fun exec(command: String, timeoutMs: Long = 5_000): ShellResult = withContext(Dispatchers.IO) {
        when (val m = best()) {
            AccessMethod.ROOT -> run(m, arrayOf("su", "-c", command), timeoutMs)
            AccessMethod.SHIZUKU -> runShizuku(command, timeoutMs)
            AccessMethod.NONE -> ShellResult(false, "", "no privileged access", m)
        }
    }

    private suspend fun runShizuku(command: String, timeoutMs: Long): ShellResult {
        // Shizuku.newProcess bersifat private di API 13; dipanggil via refleksi.
        // Belum diuji di perangkat. Jika gagal, fitur yang bergantung padanya dilewati.
        return runCatching {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            m.isAccessible = true
            val proc = m.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            collect(proc, AccessMethod.SHIZUKU, timeoutMs)
        }.getOrElse { ShellResult(false, "", it.message.orEmpty(), AccessMethod.SHIZUKU) }
    }

    private suspend fun run(m: AccessMethod, argv: Array<String>, timeoutMs: Long): ShellResult =
        runCatching { collect(ProcessBuilder(*argv).start(), m, timeoutMs) }
            .getOrElse { ShellResult(false, "", it.message.orEmpty(), m) }

    /** Membaca stdout/stderr secara paralel; watchdog menghentikan proses bila melewati batas waktu. */
    private suspend fun collect(p: Process, m: AccessMethod, timeoutMs: Long): ShellResult = coroutineScope {
        val timedOut = AtomicBoolean(false)
        val watchdog = launch { delay(timeoutMs); timedOut.set(true); p.destroyForcibly() }
        val errJob = async(Dispatchers.IO) { runCatching { p.errorStream.bufferedReader().readText() }.getOrDefault("") }
        val out = withContext(Dispatchers.IO) { runCatching { p.inputStream.bufferedReader().readText() }.getOrDefault("") }
        val err = errJob.await()
        val code = withContext(Dispatchers.IO) { runCatching { p.waitFor() }.getOrDefault(-1) }
        watchdog.cancel()
        if (timedOut.get()) ShellResult(false, out.trim(), "timeout", m)
        else ShellResult(code == 0, out.trim(), err.trim(), m)
    }
}
