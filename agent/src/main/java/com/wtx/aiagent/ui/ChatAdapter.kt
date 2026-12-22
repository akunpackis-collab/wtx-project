package com.wtx.aiagent.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import com.wtx.aiagent.data.Msg
import java.util.WeakHashMap

class ChatAdapter(private val items: () -> List<Msg>) : RecyclerView.Adapter<ChatAdapter.Holder>() {
    /** Pesan yang sedang di-stream: tampil sebagai teks polos agar tidak parse ulang tiap potongan. */
    var streaming: Msg? = null
    private val rendered = WeakHashMap<Msg, CharSequence>()

    class Holder(val root: LinearLayout, val bubble: LinearLayout, val thought: TextView, val body: TextView) :
        RecyclerView.ViewHolder(root)

    override fun getItemCount() = items().size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val c = parent.context
        val root = Ui.row(c).apply {
            layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 4))
        }
        val bubble = Ui.column(c).apply { setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8)) }
        val thought = Ui.text(c, "", 12f, Ui.MUTED).apply { maxWidth = width(c) }
        val body = Ui.text(c, "").apply { maxWidth = width(c) }
        bubble.addView(thought)
        bubble.addView(body)
        root.addView(bubble, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        val holder = Holder(root, bubble, thought, body)
        bubble.setOnLongClickListener { copy(holder) }
        body.setOnLongClickListener { copy(holder) }
        return holder
    }

    private fun width(c: Context) = (c.resources.displayMetrics.widthPixels * 0.84f).toInt()

    private fun copy(h: Holder): Boolean {
        val m = items().getOrNull(h.bindingAdapterPosition) ?: return false
        val c = h.root.context
        val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("pesan", m.text()))
        Toast.makeText(c, "Disalin", Toast.LENGTH_SHORT).show()
        return true
    }

    override fun onBindViewHolder(h: Holder, position: Int) {
        val m = items()[position]
        val c = h.root.context
        h.root.gravity = if (m.role == "user") Gravity.END else Gravity.START
        val color = when (m.role) {
            "user" -> Ui.USER
            "tool", "error" -> Ui.BG
            else -> Ui.SURFACE
        }
        h.bubble.background = Ui.round(c, color)

        val thought = m.thought()
        h.thought.visibility = if (thought.isEmpty()) View.GONE else View.VISIBLE
        if (thought.isNotEmpty()) h.thought.text = "Berpikir: …" + thought.takeLast(300)

        h.body.setTextColor(
            when (m.role) {
                "tool" -> Ui.MUTED
                "error" -> Ui.DANGER
                else -> Ui.TEXT
            },
        )
        h.body.textSize = if (m.role == "tool") 12f else 15f
        h.body.text = when {
            m.role == "tool" -> "Alat ${m.toolName} → " + m.text().take(300)
            m.role == "assistant" && m !== streaming -> rendered.getOrPut(m) {
                if (m.length() == 0 && m.calls.isNotEmpty()) {
                    "Memanggil: " + m.calls.joinToString { it.name }
                } else {
                    Markdown.render(m.text())
                }
            }
            else -> m.text()
        }
    }

    fun forget(m: Msg) {
        rendered.remove(m)
    }
}
