package com.wtx.toolsgame.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class LogEntry(
    val time: Long,
    val action: String,
    val reason: String,
    val success: Boolean,
    val change: String = "",
)

/** Log aktivitas Agent. Hanya di memori; dihapus saat sesi game berakhir (kebijakan privasi). */
object ActivityLog {
    private const val MAX = 300
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries

    fun add(action: String, reason: String, success: Boolean, change: String = "") {
        val e = LogEntry(System.currentTimeMillis(), action, reason, success, change)
        _entries.value = (listOf(e) + _entries.value).take(MAX)
    }

    fun clear() { _entries.value = emptyList() }
}
