package com.wtx.toolsgame.core

/**
 * Jembatan ke library Rust (rust/wtx-jni). Jika library tidak dapat dimuat (mis. ABI tidak didukung),
 * [loaded] false dan pemanggil memakai implementasi Kotlin sebagai cadangan.
 */
object NativeCore {
    val loaded: Boolean = runCatching { System.loadLibrary("wtx_jni") }.isSuccess

    @JvmStatic private external fun cpuPercent(prev: String, cur: String): Int
    @JvmStatic private external fun fpsFromLatency(text: String): Float
    @JvmStatic private external fun sha256Hex(data: ByteArray): String?

    /** 0..100, atau null bila tidak dapat dihitung / native tidak tersedia. */
    fun cpu(prevLine: String, curLine: String): Int? =
        if (loaded) cpuPercent(prevLine, curLine).takeIf { it >= 0 } else null

    fun fps(dump: String): Float? =
        if (loaded) fpsFromLatency(dump).takeIf { it >= 0f } else null

    fun sha256(data: ByteArray): String? = if (loaded) sha256Hex(data) else null
}
