package com.wtx.aiagent.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.CheckBox
import android.widget.EditText
import com.wtx.aiagent.agent.Tools
import com.wtx.aiagent.data.Store

class SettingsActivity : Activity() {
    private lateinit var prompt: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (root, col) = Ui.page(this, "Pengaturan")
        col.addView(Ui.button(this, "Kelola provider", Ui.ACCENT) {
            startActivity(Intent(this, ProvidersActivity::class.java))
        }, Ui.lp(this, top = 12))

        col.addView(Ui.text(this, "Instruksi sistem", 13f, Ui.MUTED), Ui.lp(this, top = 16))
        prompt = Ui.input(this, "Instruksi sistem", Store.systemPrompt)
        col.addView(prompt, Ui.lp(this, top = 4))

        col.addView(Ui.text(this, "Alat agent (matikan semua untuk model tanpa dukungan tools)", 13f, Ui.MUTED), Ui.lp(this, top = 16))
        for (t in Tools.all) {
            val box = CheckBox(this).apply {
                text = t.label
                setTextColor(Ui.TEXT)
                isChecked = Store.toolOn(t.name, t.defaultOn)
                setOnCheckedChangeListener { _, on -> Store.setTool(t.name, on) }
            }
            col.addView(box, Ui.lp(this, top = 4))
        }
        col.addView(
            Ui.text(this, "Ambil halaman web mati secara bawaan: isi halaman bisa mencoba menipu model. Alamat lokal/privat selalu diblokir.", 12f, Ui.MUTED),
            Ui.lp(this, top = 8),
        )
        setContentView(root)
    }

    override fun onPause() {
        Store.systemPrompt = prompt.text.toString()
        super.onPause()
    }
}
