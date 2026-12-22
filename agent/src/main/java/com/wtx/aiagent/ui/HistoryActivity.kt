package com.wtx.aiagent.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import com.wtx.aiagent.data.Conversation
import com.wtx.aiagent.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

class HistoryActivity : Activity() {
    private val scope = MainScope()
    private lateinit var col: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (root, c) = Ui.page(this, "Riwayat")
        col = c
        setContentView(root)
        col.addView(Ui.text(this, "Ketuk untuk membuka, tahan untuk menghapus.", 12f, Ui.MUTED))
        scope.launch {
            val items = withContext(Dispatchers.IO) { Store.history() }
            for (item in items) addRow(item)
        }
    }

    private fun addRow(item: Conversation) {
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(item.updated))
        val b = Ui.button(this, "${item.title}\n$date") {
            setResult(RESULT_OK, Intent().putExtra("id", item.id))
            finish()
        }
        b.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8))
        b.setOnLongClickListener {
            AlertDialog.Builder(this)
                .setMessage("Hapus \"${item.title}\"?")
                .setPositiveButton("Hapus") { _, _ ->
                    Store.delete(item.id)
                    col.removeView(b)
                }
                .setNegativeButton("Batal", null)
                .show()
            true
        }
        col.addView(b, Ui.lp(this, top = 8))
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
