package com.wtx.aiagent.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.wtx.aiagent.agent.RunSink
import com.wtx.aiagent.agent.Runner
import com.wtx.aiagent.data.Conversation
import com.wtx.aiagent.data.Kind
import com.wtx.aiagent.data.Msg
import com.wtx.aiagent.data.Store
import com.wtx.aiagent.net.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

class ChatActivity : Activity(), RunSink {
    private val scope = MainScope()
    private val handler = Handler(Looper.getMainLooper())
    private val pending = AtomicBoolean(false)

    private var conv = Conversation()
    private var job: Job? = null

    private lateinit var list: RecyclerView
    private lateinit var adapter: ChatAdapter
    private lateinit var input: EditText
    private lateinit var send: Button
    private lateinit var model: TextView
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.load(Store.lastConversation)?.let { conv = it }

        val root = Ui.column(this).apply { setBackgroundColor(Ui.BG) }
        val top = Ui.row(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(context, 12), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 4))
        }
        val titles = Ui.column(this)
        model = Ui.text(this, "", 16f)
        status = Ui.text(this, "", 12f, Ui.MUTED).apply { maxLines = 1 }
        titles.addView(model)
        titles.addView(status)
        titles.setOnClickListener { pickProvider() }
        top.addView(titles, Ui.lp(this, 0, weight = 1f))
        top.addView(Ui.button(this, "Riwayat") { openHistory() }, Ui.lp(this, Ui.WRAP, start = 6))
        top.addView(Ui.button(this, "Baru") { newChat() }, Ui.lp(this, Ui.WRAP, start = 6))
        top.addView(Ui.button(this, "Atur") { startActivity(Intent(this, SettingsActivity::class.java)) }, Ui.lp(this, Ui.WRAP, start = 6))
        root.addView(top)

        adapter = ChatAdapter { conv.msgs }
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            this.adapter = this@ChatActivity.adapter
            (itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false // tanpa kedip saat stream
        }
        // Saat keyboard muncul daftar mengecil; geser agar pesan terbawah tetap terlihat.
        list.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
            if (bottom < oldBottom) list.post { list.scrollBy(0, oldBottom - bottom) }
        }
        root.addView(list, Ui.lp(this, Ui.MATCH, 0, weight = 1f))

        val bar = Ui.row(this).apply {
            gravity = Gravity.BOTTOM
            setPadding(Ui.dp(context, 8), Ui.dp(context, 6), Ui.dp(context, 8), Ui.dp(context, 8))
        }
        input = Ui.input(this, "Tulis pesan").apply { maxLines = 6 }
        send = Ui.button(this, "Kirim", Ui.ACCENT) { if (job?.isActive == true) job?.cancel() else submit() }
        bar.addView(input, Ui.lp(this, 0, weight = 1f))
        bar.addView(send, Ui.lp(this, Ui.WRAP, start = 8))
        root.addView(bar)
        setContentView(root)
        scrollEnd()
    }

    override fun onResume() {
        super.onResume()
        val p = Store.active()
        model.text = if (p == null) "Ketuk untuk menambah provider" else "${p.name} · ${p.model.ifBlank { "(pilih model)" }}"
    }

    override fun onDestroy() {
        scope.cancel()
        handler.removeCallbacksAndMessages(null)
        save()
        super.onDestroy()
    }

    // ---- aksi ----
    private fun submit() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        val p = Store.active() ?: return pickProvider()
        val key = Store.vault.get(p.id)
        if (key.isEmpty() && (p.kind != Kind.OPENAI || Store.vault.has(p.id))) {
            toast(if (Store.vault.has(p.id)) "API key tidak bisa dibuka, masukkan ulang" else "API key belum diisi")
            return pickProvider()
        }
        input.setText("")
        if (conv.msgs.isEmpty()) conv.title = text.take(48)
        append(Msg("user", text))
        save()
        setRunning(true)
        val history = conv.msgs
        job = scope.launch {
            try {
                Runner.run(history, p, key, Store.systemPrompt, this@ChatActivity)
            } catch (e: CancellationException) {
                status.text = "dihentikan"
                throw e
            } catch (e: ApiException) {
                fail(e.message)
            } catch (e: Exception) {
                fail("${e.javaClass.simpleName}: ${e.message}")
            } finally {
                adapter.streaming?.let { redraw(it) }
                adapter.streaming = null
                setRunning(false)
                save()
            }
        }
    }

    private fun fail(msg: String?) {
        status.text = "gagal"
        append(Msg("error", msg ?: "Galat tidak diketahui"))
    }

    private fun setRunning(running: Boolean) {
        send.text = if (running) "Stop" else "Kirim"
        send.background = Ui.round(this, if (running) Ui.DANGER else Ui.ACCENT, 10)
    }

    private fun busy(): Boolean {
        val b = job?.isActive == true
        if (b) toast("Hentikan dulu jawaban yang sedang berjalan")
        return b
    }

    private fun newChat() {
        if (busy()) return
        show(Conversation())
    }

    @Suppress("NotifyDataSetChanged")
    private fun show(c: Conversation) {
        conv = c
        Store.lastConversation = c.id
        status.text = ""
        adapter.notifyDataSetChanged()
        scrollEnd()
    }

    private fun openHistory() {
        if (busy()) return
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, HistoryActivity::class.java), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val id = data?.getStringExtra("id")
        if (requestCode == 1 && resultCode == RESULT_OK && id != null) {
            Store.load(id)?.let { show(it) }
        } else if (conv.msgs.isNotEmpty() && Store.lastConversation != conv.id) {
            show(Conversation()) // percakapan aktif dihapus dari riwayat
        }
    }

    private fun pickProvider() {
        if (busy()) return
        val all = Store.providers()
        if (all.isEmpty()) {
            startActivity(Intent(this, ProvidersActivity::class.java))
            return
        }
        val names = all.map { "${it.name} · ${it.model}" } + "Kelola provider…"
        AlertDialog.Builder(this)
            .setTitle("Pilih provider")
            .setItems(names.toTypedArray()) { _, i ->
                if (i < all.size) {
                    Store.activeId = all[i].id
                    onResume()
                } else {
                    startActivity(Intent(this, ProvidersActivity::class.java))
                }
            }
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun save() {
        if (conv.msgs.isEmpty()) return
        conv.updated = System.currentTimeMillis()
        val id = conv.id
        val json = Store.snapshot(conv)
        Store.lastConversation = id
        Store.saveLater(id, json)
    }

    // ---- daftar ----
    private fun atEnd() = !list.canScrollVertically(1)

    private fun scrollEnd() {
        list.post {
            if (conv.msgs.isNotEmpty()) {
                list.scrollToPosition(conv.msgs.size - 1)
                list.post { list.scrollBy(0, 1_000_000) }
            }
        }
    }

    private fun append(m: Msg) {
        val follow = atEnd() || m.role == "user"
        conv.msgs.add(m)
        adapter.notifyItemInserted(conv.msgs.size - 1)
        if (follow) scrollEnd()
    }

    private fun redraw(m: Msg) {
        adapter.forget(m)
        val i = conv.msgs.lastIndexOf(m)
        if (i >= 0) {
            val follow = atEnd()
            adapter.notifyItemChanged(i)
            if (follow) list.post { list.scrollBy(0, 1_000_000) }
        }
    }

    // ---- RunSink ----
    override suspend fun added(m: Msg) = withContext(Dispatchers.Main) {
        if (m.role == "assistant") {
            adapter.streaming = m
            status.text = "menjawab…"
        }
        append(m)
    }

    /** Dibatasi: paling sering tiap 80 ms (200 ms untuk teks panjang). */
    override fun changed(m: Msg) {
        if (!pending.compareAndSet(false, true)) return
        handler.postDelayed({
            pending.set(false)
            if (adapter.streaming === m) redraw(m)
        }, if (m.length() > 8_000) 200L else 80L)
    }

    override suspend fun finished(m: Msg) = withContext(Dispatchers.Main) {
        adapter.streaming = null
        redraw(m)
    }

    override fun status(s: String) {
        handler.post { status.text = s }
    }
}
