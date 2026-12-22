package com.wtx.aiagent.agent

import com.wtx.aiagent.core.Ev
import com.wtx.aiagent.data.Kind
import com.wtx.aiagent.data.Msg
import com.wtx.aiagent.data.Provider
import com.wtx.aiagent.data.ToolCall
import com.wtx.aiagent.net.Api
import com.wtx.aiagent.net.ApiException

/** Penghubung runner ke UI. Fungsi suspend berjalan di thread UI. */
interface RunSink {
    suspend fun added(m: Msg)
    /** Dipanggil dari thread jaringan untuk tiap potongan teks. */
    fun changed(m: Msg)
    suspend fun finished(m: Msg)
    fun status(s: String)
}

/** Loop agent: model -> alat -> model, sampai model selesai atau batas langkah. */
object Runner {
    private const val MAX_STEPS = 8
    private const val CONTEXT_CHARS = 120_000

    private class CallBuild(var id: String, var name: String) {
        val args = StringBuilder()
    }

    /** Buang pesan tertua bila terlalu panjang; potongan selalu dimulai dari pesan user. */
    fun window(msgs: List<Msg>): List<Msg> {
        val usable = msgs.filter { it.role != "error" }
        var total = 0
        var start = usable.size
        while (start > 0) {
            val m = usable[start - 1]
            total += m.length() + m.calls.sumOf { it.args.length }
            if (total > CONTEXT_CHARS) break
            start--
        }
        while (start < usable.size && usable[start].role != "user") start++
        if (start >= usable.size) {
            start = usable.indexOfLast { it.role == "user" }.coerceAtLeast(0)
        }
        return repair(usable.subList(start, usable.size))
    }

    /** Jika run dibatalkan saat alat berjalan, lengkapi hasil yang hilang agar API tidak menolak riwayat. */
    private fun repair(msgs: List<Msg>): List<Msg> {
        val out = ArrayList<Msg>(msgs.size)
        var i = 0
        while (i < msgs.size) {
            val m = msgs[i++]
            out.add(m)
            if (m.calls.isEmpty()) continue
            val answered = HashSet<String>()
            while (i < msgs.size && msgs[i].role == "tool") {
                answered.add(msgs[i].toolCallId)
                out.add(msgs[i++])
            }
            for (c in m.calls) {
                if (c.id !in answered) out.add(Msg("tool", "Dibatalkan sebelum selesai", c.id, c.name))
            }
        }
        return out
    }

    suspend fun run(history: MutableList<Msg>, provider: Provider, key: String, system: String, sink: RunSink) {
        val tools = Tools.enabled()
        var usageOption = true
        var step = 0
        while (step < MAX_STEPS) {
            step++
            sink.status("menunggu ${provider.model}…")
            val reply = Msg("assistant")
            val calls = LinkedHashMap<Int, CallBuild>()
            var shown = false
            var done = ""
            var usage = ""

            val request = Api.chatRequest(provider, key, window(history), system, tools, usageOption)
            try {
                Api.stream(request, provider.kind) { e ->
                    if (!shown && (e is Ev.Text || e is Ev.Reasoning || e is Ev.ToolStart)) {
                        shown = true
                        sink.added(reply)
                    }
                    when (e) {
                        is Ev.Text -> { reply.append(e.s); sink.changed(reply) }
                        is Ev.Reasoning -> { reply.appendThought(e.s); sink.changed(reply) }
                        is Ev.ToolStart -> {
                            val c = calls.getOrPut(e.index) { CallBuild("", "") }
                            if (e.id.isNotEmpty()) c.id = e.id
                            if (e.name.isNotEmpty()) c.name = e.name
                        }
                        is Ev.ToolArgs -> calls.getOrPut(e.index) { CallBuild("", "") }.args.append(e.frag)
                        is Ev.Done -> done = e.reason
                        is Ev.Usage -> {
                            // Anthropic mengirim input di awal dan output di akhir.
                            usage = "token keluar ${e.output}" + if (e.input > 0) ", masuk ${e.input}" else ""
                        }
                        is Ev.Err -> throw ApiException(e.msg)
                    }
                    Unit
                }
            } catch (e: ApiException) {
                // Sebagian server OpenAI-compatible menolak stream_options: ulang sekali tanpanya.
                if (usageOption && provider.kind == Kind.OPENAI && !shown && e.status == 400 &&
                    e.message.orEmpty().contains("stream_options")
                ) {
                    usageOption = false
                    step--
                    continue
                }
                if (shown) sink.finished(reply)
                throw e
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e // teks parsial sudah ada di daftar pesan
            }

            reply.calls = calls.values.filter { it.name.isNotEmpty() }.mapIndexed { i, c ->
                ToolCall(c.id.ifEmpty { "call_${step}_$i" }, c.name, c.args.toString())
            }
            if (shown) sink.finished(reply)
            sink.status(usage)

            if (reply.calls.isEmpty()) {
                if (!shown) throw ApiException("Server menutup stream tanpa jawaban (periksa URL, model, dan jenis provider)")
                if (done == "length" || done == "max_tokens") sink.status("jawaban terpotong: batas token tercapai")
                return
            }
            for (c in reply.calls) {
                sink.status("menjalankan alat: ${c.name}")
                val result = Tools.execute(c.name, c.args)
                sink.added(Msg("tool", result.take(20_000), toolCallId = c.id, toolName = c.name))
            }
        }
        throw ApiException("Batas $MAX_STEPS langkah agent tercapai")
    }
}
