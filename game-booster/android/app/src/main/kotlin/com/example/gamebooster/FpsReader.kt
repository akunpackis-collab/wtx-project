package com.example.gamebooster

/**
 * FPS asli dari statistik SurfaceFlinger. Mengembalikan null bila ROM atau
 * game tidak menyediakan datanya; tidak pernah menebak angka.
 */
class FpsReader(private val exec: (String) -> String) {
    private var running = false

    fun read(pkg: String): Float? {
        if (!running) {
            exec("dumpsys SurfaceFlinger --timestats -clear -enable")
            running = true
            return null
        }
        // Satu proses shell saja (dump lalu clear), bukan dua.
        val dump = exec("dumpsys SurfaceFlinger --timestats -dump; dumpsys SurfaceFlinger --timestats -clear")
        return parse(dump, pkg)
    }

    fun stop() {
        if (!running) return
        exec("dumpsys SurfaceFlinger --timestats -disable -clear")
        running = false
    }

    /** Ambil layer milik game dengan jumlah frame terbanyak. */
    private fun parse(dump: String, pkg: String): Float? {
        var matches = false
        var frames = 0
        var bestFrames = 0
        var best: Float? = null
        for (line in dump.lineSequence()) {
            val key = line.substringBefore('=').trim()
            val value = line.substringAfter('=', "").trim()
            when (key) {
                "layerName" -> {
                    matches = value.contains(pkg)
                    frames = 0
                }
                "totalFrames" -> frames = value.toIntOrNull() ?: 0
                "averageFPS" -> if (matches && frames > bestFrames) {
                    bestFrames = frames
                    best = value.toFloatOrNull()
                }
            }
        }
        return best
    }
}
