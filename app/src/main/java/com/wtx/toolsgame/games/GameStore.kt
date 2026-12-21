package com.wtx.toolsgame.games

import android.content.Context

/** Daftar game = terdeteksi otomatis + ditambah manual - dihapus manual. Plus daftar aplikasi yang dikecualikan. */
object GameStore {
    private fun p(ctx: Context) = ctx.getSharedPreferences("wtx_games", Context.MODE_PRIVATE)
    private fun set(ctx: Context, k: String): MutableSet<String> = p(ctx).getStringSet(k, emptySet())!!.toMutableSet()

    fun games(ctx: Context, auto: Set<String>): Set<String> = (auto + set(ctx, "added")) - set(ctx, "removed")

    fun setGame(ctx: Context, pkg: String, isGame: Boolean, auto: Set<String>) {
        val added = set(ctx, "added"); val removed = set(ctx, "removed")
        if (isGame) { removed.remove(pkg); if (pkg !in auto) added.add(pkg) }
        else { added.remove(pkg); if (pkg in auto) removed.add(pkg) }
        p(ctx).edit().putStringSet("added", added).putStringSet("removed", removed).apply()
    }

    fun excluded(ctx: Context): Set<String> = set(ctx, "excluded")

    fun setExcluded(ctx: Context, pkg: String, on: Boolean) {
        val s = set(ctx, "excluded")
        if (on) s.add(pkg) else s.remove(pkg)
        p(ctx).edit().putStringSet("excluded", s).apply()
    }
}
