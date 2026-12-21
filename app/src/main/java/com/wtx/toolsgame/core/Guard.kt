package com.wtx.toolsgame.core

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Setiap perubahan sistem dicatat bersama perintah pengembaliannya SEBELUM dijalankan, dan disimpan
 * ke disk. Dengan begitu pengaturan bisa dipulihkan saat game ditutup, setelah crash, atau setelah reboot.
 */
class Guard(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("wtx_guard", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val safe = Regex("^[A-Za-z0-9_.,:+\\-]+$")

    private fun load(): LinkedHashMap<String, String> {
        val j = JSONObject(prefs.getString("pending", "{}") ?: "{}")
        val m = LinkedHashMap<String, String>()
        for (k in j.keys()) m[k] = j.getString(k)
        return m
    }

    private fun save(m: Map<String, String>) {
        prefs.edit().putString("pending", JSONObject(m).toString()).apply()
    }

    fun hasPending(): Boolean = load().isNotEmpty()

    /** Jalankan [doCmd]; [undoCmd] disimpan lebih dulu (hanya yang pertama per [key] yang dipakai). */
    suspend fun change(key: String, doCmd: String, undoCmd: String): Boolean = lock.withLock {
        if (Privileged.best() == AccessMethod.NONE) return@withLock false
        val m = load()
        if (key !in m) { m[key] = undoCmd; save(m) }
        Privileged.exec(doCmd, 20_000).ok
    }

    /** `settings put` dengan nilai awal disimpan. Nilai awal yang tidak aman dikutip membuat perubahan dibatalkan. */
    suspend fun putSetting(ns: String, key: String, value: String): Boolean {
        val old = Privileged.exec("settings get $ns $key")
        if (!old.ok) return false
        val o = old.out.trim()
        val unset = o.isEmpty() || o == "null"
        if (!unset && !safe.matches(o)) return false
        val undo = if (unset) "settings delete $ns $key" else "settings put $ns $key $o"
        return change("$ns:$key", "settings put $ns $key $value", undo)
    }

    suspend fun restoreKey(key: String): Boolean = lock.withLock {
        val m = load()
        val u = m[key] ?: return@withLock true
        val ok = Privileged.exec(u, 20_000).ok
        if (ok) { m.remove(key); save(m) }
        ok
    }

    suspend fun restoreAll(): Boolean = lock.withLock {
        val m = load()
        var all = true
        for ((k, u) in m.entries.toList().asReversed()) {
            if (Privileged.exec(u, 20_000).ok) m.remove(k) else all = false
        }
        save(m)
        all
    }
}
