package com.wtx.toolsgame.core

/**
 * Jembatan ke Rust (rust/wtx-jni). Semua parser dan keputusan boost ada di Rust.
 * Jika library tidak termuat, setiap fungsi mengembalikan hasil KOSONG/aman:
 * tidak ada aplikasi yang ditutup, tidak ada mode performa yang diaktifkan.
 */
object NativeCore {
    val loaded: Boolean = runCatching { System.loadLibrary("wtx_jni") }.isSuccess

    @JvmStatic private external fun cpuPercent(prev: String, cur: String): Int
    @JvmStatic private external fun fpsFromLatency(text: String): Float
    @JvmStatic private external fun sha256Hex(data: ByteArray): String?
    @JvmStatic private external fun lruCached(text: String): String
    @JvmStatic private external fun lruActive(text: String): String
    @JvmStatic private external fun fgServices(text: String): String
    @JvmStatic private external fun selectForceClose(
        cached: String, active: String, fg: String, recent: String, protected: String, limit: Int,
    ): String
    @JvmStatic private external fun parseUid(text: String, pkg: String): Int
    @JvmStatic private external fun cacheScript(skip: String): String
    @JvmStatic private external fun shouldThrottle(temp: Float, mode: Int): Boolean
    @JvmStatic private external fun fixedPerfAllowed(temp: Float, battery: Int): Boolean

    private fun list(s: String?): List<String> = s.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }

    fun cpu(prevLine: String, curLine: String): Int? =
        if (loaded) cpuPercent(prevLine, curLine).takeIf { it >= 0 } else null

    fun fps(dump: String): Float? =
        if (loaded) fpsFromLatency(dump).takeIf { it >= 0f } else null

    fun sha256(data: ByteArray): String? = if (loaded) sha256Hex(data) else null

    fun cachedPackages(dump: String): List<String> = if (loaded) list(lruCached(dump)) else emptyList()
    fun activePackages(dump: String): List<String> = if (loaded) list(lruActive(dump)) else emptyList()
    fun foregroundServicePackages(dump: String): List<String> = if (loaded) list(fgServices(dump)) else emptyList()

    fun chooseForceClose(
        cached: List<String>, active: List<String>, fg: List<String>,
        recent: List<String>, protectedPkgs: Collection<String>, limit: Int,
    ): List<String> = if (!loaded) emptyList() else list(
        selectForceClose(
            cached.joinToString("\n"), active.joinToString("\n"), fg.joinToString("\n"),
            recent.joinToString("\n"), protectedPkgs.joinToString("\n"), limit,
        )
    )

    fun uidOf(listing: String, pkg: String): Int? = if (loaded) parseUid(listing, pkg).takeIf { it >= 0 } else null

    /** Skrip shell hapus-cache; null bila native tidak tersedia (tidak ada fallback yang tidak tervalidasi). */
    fun cacheCleanScript(skip: Collection<String>): String? =
        if (loaded) cacheScript(skip.joinToString("\n")).takeIf { it.isNotBlank() } else null

    fun throttle(tempC: Float?, mode: Int): Boolean = loaded && tempC != null && shouldThrottle(tempC, mode)
    fun fixedPerfOk(tempC: Float?, batteryPct: Int?): Boolean =
        loaded && tempC != null && fixedPerfAllowed(tempC, batteryPct ?: -1)
}
