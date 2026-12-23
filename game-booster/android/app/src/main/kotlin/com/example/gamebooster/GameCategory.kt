package com.example.gamebooster

/** Kategori game, dicocokkan dari nama paket. Tidak dikenal = UMUM. */
enum class Category(val label: String) {
    FPS("FPS / BATTLE ROYALE"),
    MOBA("MOBA"),
    RACING("RACING"),
    SPORTS("SPORTS"),
    OPEN_WORLD("OPEN WORLD / SANDBOX"),
    RHYTHM("RHYTHM"),
    GENERAL("GAME");

    companion object {
        private val KEYWORDS = listOf(
            FPS to listOf("pubg", "tencent.ig", "freefireth", "freefiremax", "garena.free", "activision.callofduty",
                "codm", "bloodstrike", "netease.newspike", "valorant", "standoff"),
            MOBA to listOf("mobilelegends", "moonton", "honor.of", "proxima.hok", "lolm", "riotgames.league",
                "garena.game.kgid", "arenaofvalor", "vainglory"),
            RACING to listOf("asphalt", "carx", "realracing", "gameloft.android.ANMP.GloftA9", "needforspeed", "csr", "gt.racing"),
            SPORTS to listOf("efootball", "pes", "easports.fcmobile", "fcmobile", "nba2k", "2k.", "dreamleague", "fifa"),
            OPEN_WORLD to listOf("genshin", "mihoyo", "wutheringwaves", "kurogame", "minecraft", "roblox", "honkai", "zenless"),
            RHYTHM to listOf("sekai", "phigros", "osudroid", "ru.nsu.ccfit.zuev.osuplus", "deemo", "cytus", "rayark", "bandori", "dancemania"),
        )

        fun of(pkg: String): Category {
            val lower = pkg.lowercase()
            return KEYWORDS.firstOrNull { (_, words) -> words.any { lower.contains(it.lowercase()) } }?.first
                ?: GENERAL
        }
    }
}
