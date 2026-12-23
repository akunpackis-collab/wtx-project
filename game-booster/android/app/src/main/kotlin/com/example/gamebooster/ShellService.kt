package com.example.gamebooster

import kotlin.system.exitProcess

/** Berjalan di proses Shizuku (hak akses shell/ADB). */
class ShellService : IShell.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String): String = try {
        val process = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor()
        output.trim()
    } catch (e: Exception) {
        "Error: ${e.message}"
    }
}
