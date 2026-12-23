package com.example.gamebooster

/** Pengurai keluaran shell. Tanpa API Android agar bisa dites terpisah. */
object Parsers {
    private val COMPONENT = Regex(" ([A-Za-z0-9_.]+)/")

    /** Paket yang punya foreground service (musik, navigasi, panggilan, unduhan). */
    fun foregroundServices(dump: String): Set<String> {
        val result = mutableSetOf<String>()
        var current: String? = null
        for (line in dump.lineSequence().map { it.trim() }) {
            if (line.startsWith("* ServiceRecord{")) {
                current = COMPONENT.find(line)?.groupValues?.get(1)
            } else if (line.startsWith("isForeground=true")) {
                current?.let { result.add(it) }
            }
        }
        return result
    }

    /** Paket yang activity-nya sedang tampil (termasuk layar terbagi). */
    fun resumedApps(dump: String): Set<String> = dump.lineSequence()
        .filter { it.contains("ResumedActivity") }
        .mapNotNull { COMPONENT.find(it)?.groupValues?.get(1) }
        .toSet()

    /** Baris pertama /proc/stat menjadi pasangan (total, idle). */
    fun cpuTimes(line: String): Pair<Long, Long>? {
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 6 || parts[0] != "cpu") return null
        val values = parts.drop(1).take(8).map { it.toLongOrNull() ?: return null }
        return values.sum() to values[3] + values[4]
    }

    fun cpuPercent(before: Pair<Long, Long>, after: Pair<Long, Long>): Int? {
        val total = after.first - before.first
        if (total <= 0) return null
        val busy = total - (after.second - before.second)
        return (busy * 100 / total).toInt().coerceIn(0, 100)
    }

    /** Nama paket dari keluaran `ps -A -o NAME`; proses "pkg:service" dihitung sebagai pkg. */
    fun runningPackages(ps: String): Set<String> = ps.lineSequence()
        .map { it.trim().substringBefore(':') }
        .filter { Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+").matches(it) }
        .toSet()

    /** Angka KB pada baris "total" dari du -skc. */
    fun totalKilobytes(output: String): Long? = output.lineSequence()
        .lastOrNull { it.trim().endsWith("total") }
        ?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toLongOrNull()
}
