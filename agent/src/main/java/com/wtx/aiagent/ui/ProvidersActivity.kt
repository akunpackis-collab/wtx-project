package com.wtx.aiagent.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import com.wtx.aiagent.data.PRESETS
import com.wtx.aiagent.data.Store

class ProvidersActivity : Activity() {
    override fun onResume() {
        super.onResume()
        val (root, col) = Ui.page(this, "Provider")
        col.addView(Ui.button(this, "Tambah provider", Ui.ACCENT) { choose() }, Ui.lp(this, top = 12))
        val active = Store.active()?.id
        for (p in Store.providers()) {
            val mark = if (p.id == active) "  (aktif)" else ""
            val b = Ui.button(this, "${p.name}$mark\n${p.kind.label} · ${p.model}") {
                startActivity(Intent(this, ProviderEditActivity::class.java).putExtra("id", p.id))
            }
            b.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8))
            col.addView(b, Ui.lp(this, top = 8))
        }
        setContentView(root)
    }

    private fun choose() {
        AlertDialog.Builder(this)
            .setTitle("Pilih jenis")
            .setItems(PRESETS.map { it.name }.toTypedArray()) { _, i ->
                startActivity(Intent(this, ProviderEditActivity::class.java).putExtra("preset", i))
            }
            .show()
    }
}
