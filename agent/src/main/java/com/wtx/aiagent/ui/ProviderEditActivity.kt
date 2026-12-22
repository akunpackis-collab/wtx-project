package com.wtx.aiagent.ui

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.wtx.aiagent.data.Kind
import com.wtx.aiagent.data.PRESETS
import com.wtx.aiagent.data.Provider
import com.wtx.aiagent.data.Store
import com.wtx.aiagent.net.Api
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProviderEditActivity : Activity() {
    private val scope = MainScope()
    private lateinit var original: Provider
    private var isNew = false

    private lateinit var name: EditText
    private lateinit var kind: Spinner
    private lateinit var url: EditText
    private lateinit var key: EditText
    private lateinit var model: EditText
    private lateinit var headers: EditText
    private lateinit var maxTokens: EditText
    private lateinit var temperature: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val existing = Store.providers().firstOrNull { it.id == intent.getStringExtra("id") }
        isNew = existing == null
        original = existing ?: PRESETS[intent.getIntExtra("preset", 0).coerceIn(0, PRESETS.size - 1)].let {
            Provider(name = it.name, kind = it.kind, baseUrl = it.baseUrl, model = it.model)
        }

        val (root, col) = Ui.page(this, if (isNew) "Provider baru" else "Ubah provider")
        name = field(col, "Nama", original.name)
        col.addView(Ui.text(this, "Jenis API", 13f, Ui.MUTED), Ui.lp(this, top = 12))
        kind = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Kind.values().map { it.label })
            setSelection(original.kind.ordinal)
            background = Ui.round(context, Ui.SURFACE, 10)
        }
        col.addView(kind, Ui.lp(this, h = Ui.dp(this, 48), top = 4))
        url = field(col, "Base URL (atau URL lengkap /chat/completions)", original.baseUrl)
        url.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        key = field(col, if (Store.vault.has(original.id)) "API key (tersimpan; kosongkan untuk tetap)" else "API key (boleh kosong untuk server lokal)", "")
        key.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        model = field(col, "Model", original.model)
        col.addView(Ui.button(this, "Ambil daftar model / tes koneksi") { fetch() }, Ui.lp(this, top = 8))
        status = Ui.text(this, "", 13f, Ui.MUTED)
        col.addView(status, Ui.lp(this, top = 4))
        headers = field(col, "Header tambahan (Nama: nilai per baris; {key} = API key)", original.headers)
        headers.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        maxTokens = field(col, "Batas token jawaban (kosong = bawaan)", if (original.maxTokens > 0) "${original.maxTokens}" else "")
        maxTokens.inputType = InputType.TYPE_CLASS_NUMBER
        temperature = field(col, "Temperature (kosong = bawaan)", if (original.temperature >= 0) "${original.temperature}" else "")
        temperature.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL

        col.addView(Ui.button(this, "Simpan", Ui.ACCENT) { save() }, Ui.lp(this, top = 16))
        if (!isNew) col.addView(Ui.button(this, "Hapus provider", Ui.DANGER) { confirmDelete() }, Ui.lp(this, top = 8))
        setContentView(root)
    }

    private fun field(col: LinearLayout, label: String, value: String): EditText {
        col.addView(Ui.text(this, label, 13f, Ui.MUTED), Ui.lp(this, top = 12))
        val e = Ui.input(this, "", value)
        col.addView(e, Ui.lp(this, top = 4))
        return e
    }

    private fun current() = original.copy(
        name = name.text.toString().trim().ifEmpty { "Tanpa nama" },
        kind = Kind.values()[kind.selectedItemPosition.coerceAtLeast(0)],
        baseUrl = url.text.toString().trim(),
        model = model.text.toString().trim(),
        headers = headers.text.toString().trim(),
        maxTokens = maxTokens.text.toString().toIntOrNull() ?: 0,
        temperature = temperature.text.toString().toDoubleOrNull() ?: -1.0,
    )

    /** Kunci tersimpan hanya dipakai ulang bila tujuan tidak berubah, agar tidak terkirim ke server lain. */
    private fun keyFor(p: Provider): String {
        val typed = key.text.toString().trim()
        if (typed.isNotEmpty()) return typed
        return if (p.baseUrl == original.baseUrl) Store.vault.get(p.id) else ""
    }

    private fun fetch() {
        val p = current()
        val secret = keyFor(p)
        status.text = "Menghubungi…"
        scope.launch {
            try {
                val models = withContext(Dispatchers.IO) { Api.listModels(p, secret) }
                status.text = "Terhubung. ${models.size} model."
                if (models.isNotEmpty()) {
                    AlertDialog.Builder(this@ProviderEditActivity)
                        .setTitle("Pilih model")
                        .setItems(models.toTypedArray()) { _, i -> model.setText(models[i]) }
                        .show()
                }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                status.text = "Gagal: ${e.message}. Model tetap bisa diketik manual."
            }
        }
    }

    private fun save() {
        val p = current()
        if (!p.baseUrl.startsWith("http://") && !p.baseUrl.startsWith("https://") || p.baseUrl.length < 10) {
            toast("Base URL harus diawali http:// atau https://")
            return
        }
        val typed = key.text.toString().trim()
        try {
            if (typed.isNotEmpty()) {
                Store.vault.put(p.id, typed)
            } else if (!isNew && p.baseUrl != original.baseUrl && Store.vault.has(p.id)) {
                Store.vault.put(p.id, "")
                toast("URL berubah: masukkan ulang API key")
                key.requestFocus()
                return
            }
        } catch (e: Exception) {
            toast("Keystore gagal, API key tidak disimpan")
            return
        }
        Store.saveProvider(p)
        if (isNew) Store.activeId = p.id
        finish()
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setMessage("Hapus provider \"${original.name}\" beserta API key-nya?")
            .setPositiveButton("Hapus") { _, _ ->
                Store.deleteProvider(original.id)
                finish()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
