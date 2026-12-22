package com.wtx.aiagent.net

import com.wtx.aiagent.agent.ToolDef
import com.wtx.aiagent.core.Ev
import com.wtx.aiagent.core.Native
import com.wtx.aiagent.core.NativeStream
import com.wtx.aiagent.data.Kind
import com.wtx.aiagent.data.Msg
import com.wtx.aiagent.data.Provider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(message: String, val status: Int = 0) : Exception(message)

object Api {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS) // model lokal bisa lama sebelum token pertama
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val JSON = "application/json; charset=utf-8".toMediaType()

    private fun base(p: Provider) = p.baseUrl.trim().trimEnd('/')

    private fun chatUrl(p: Provider): String {
        val b = base(p)
        return when (p.kind) {
            // URL lengkap (mis. Azure dengan ?api-version=) dipakai apa adanya.
            Kind.OPENAI -> if (b.contains("/chat/completions")) b else "$b/chat/completions"
            Kind.ANTHROPIC -> when {
                b.endsWith("/messages") -> b
                b.endsWith("/v1") -> "$b/messages"
                else -> "$b/v1/messages"
            }
            Kind.GEMINI -> {
                val model = p.model.trim().removePrefix("models/")
                val root = if (b.endsWith("/v1beta") || b.endsWith("/v1")) b else "$b/v1beta"
                "$root/models/$model:streamGenerateContent?alt=sse"
            }
        }
    }

    private fun modelsUrl(p: Provider): String {
        val b = base(p)
        return when (p.kind) {
            Kind.OPENAI -> b.substringBefore("/chat/completions") + "/models"
            Kind.ANTHROPIC -> {
                val root = b.removeSuffix("/messages")
                (if (root.endsWith("/v1")) "$root/models" else "$root/v1/models") + "?limit=100"
            }
            Kind.GEMINI -> (if (b.endsWith("/v1beta") || b.endsWith("/v1")) b else "$b/v1beta") + "/models?pageSize=200"
        }
    }

    private fun builder(p: Provider, key: String, url: String): Request.Builder {
        val parsed = url.toHttpUrlOrNull() ?: throw ApiException("URL tidak valid: $url")
        val b = Request.Builder().url(parsed)
        try {
            if (key.isNotEmpty()) {
                when (p.kind) {
                    Kind.OPENAI -> b.header("Authorization", "Bearer $key")
                    Kind.ANTHROPIC -> b.header("x-api-key", key)
                    Kind.GEMINI -> b.header("x-goog-api-key", key)
                }
            }
            if (p.kind == Kind.ANTHROPIC) b.header("anthropic-version", "2023-06-01")
            for (line in p.headers.lines()) {
                val i = line.indexOf(':')
                if (i <= 0) continue
                b.header(line.substring(0, i).trim(), line.substring(i + 1).trim().replace("{key}", key))
            }
        } catch (e: IllegalArgumentException) {
            // Pesan asli OkHttp bisa memuat nilai header (API key), jadi tidak diteruskan.
            throw ApiException("Header atau API key mengandung karakter tidak valid")
        }
        return b
    }

    private fun parseArgs(s: String): JSONObject = runCatching { JSONObject(s) }.getOrDefault(JSONObject())

    fun chatRequest(
        p: Provider, key: String, msgs: List<Msg>, system: String, tools: List<ToolDef>, usageOption: Boolean,
    ): Request {
        if (p.model.isBlank()) throw ApiException("Model belum diisi")
        val body = when (p.kind) {
            Kind.OPENAI -> openAiBody(p, msgs, system, tools, usageOption)
            Kind.ANTHROPIC -> anthropicBody(p, msgs, system, tools)
            Kind.GEMINI -> geminiBody(p, msgs, system, tools)
        }
        return builder(p, key, chatUrl(p))
            .header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody(JSON))
            .build()
    }

    private fun openAiBody(p: Provider, msgs: List<Msg>, system: String, tools: List<ToolDef>, usage: Boolean): JSONObject {
        val arr = JSONArray()
        if (system.isNotBlank()) arr.put(JSONObject().put("role", "system").put("content", system))
        for (m in msgs) {
            when (m.role) {
                "user" -> arr.put(JSONObject().put("role", "user").put("content", m.text()))
                "assistant" -> {
                    if (m.length() == 0 && m.calls.isEmpty()) continue
                    val o = JSONObject().put("role", "assistant").put("content", m.text())
                    if (m.calls.isNotEmpty()) {
                        val calls = JSONArray()
                        for (c in m.calls) {
                            calls.put(
                                JSONObject().put("id", c.id).put("type", "function")
                                    .put("function", JSONObject().put("name", c.name).put("arguments", c.args.ifBlank { "{}" })),
                            )
                        }
                        o.put("tool_calls", calls)
                    }
                    arr.put(o)
                }
                "tool" -> arr.put(
                    JSONObject().put("role", "tool").put("tool_call_id", m.toolCallId).put("content", m.text()),
                )
            }
        }
        val o = JSONObject().put("model", p.model.trim()).put("messages", arr).put("stream", true)
        if (usage) o.put("stream_options", JSONObject().put("include_usage", true))
        if (p.maxTokens > 0) o.put("max_tokens", p.maxTokens)
        if (p.temperature >= 0) o.put("temperature", p.temperature)
        if (tools.isNotEmpty()) {
            val t = JSONArray()
            for (d in tools) {
                t.put(
                    JSONObject().put("type", "function").put(
                        "function",
                        JSONObject().put("name", d.name).put("description", d.description).put("parameters", JSONObject(d.schema)),
                    ),
                )
            }
            o.put("tools", t)
        }
        return o
    }

    private fun anthropicBody(p: Provider, msgs: List<Msg>, system: String, tools: List<ToolDef>): JSONObject {
        val arr = JSONArray()
        var toolBlocks: JSONArray? = null // hasil alat berurutan digabung jadi satu pesan user
        for (m in msgs) {
            if (m.role == "tool") {
                val blocks = toolBlocks ?: JSONArray().also {
                    toolBlocks = it
                    arr.put(JSONObject().put("role", "user").put("content", it))
                }
                blocks.put(JSONObject().put("type", "tool_result").put("tool_use_id", m.toolCallId).put("content", m.text()))
                continue
            }
            if (m.role == "error") continue
            toolBlocks = null
            if (m.role == "user") {
                arr.put(JSONObject().put("role", "user").put("content", m.text()))
            } else if (m.role == "assistant") {
                val blocks = JSONArray()
                if (m.text().isNotBlank()) blocks.put(JSONObject().put("type", "text").put("text", m.text()))
                for (c in m.calls) {
                    blocks.put(JSONObject().put("type", "tool_use").put("id", c.id).put("name", c.name).put("input", parseArgs(c.args)))
                }
                if (blocks.length() > 0) arr.put(JSONObject().put("role", "assistant").put("content", blocks))
            }
        }
        val o = JSONObject().put("model", p.model.trim()).put("messages", arr).put("stream", true)
            .put("max_tokens", if (p.maxTokens > 0) p.maxTokens else 4096)
        if (system.isNotBlank()) o.put("system", system)
        if (p.temperature >= 0) o.put("temperature", p.temperature)
        if (tools.isNotEmpty()) {
            val t = JSONArray()
            for (d in tools) {
                t.put(JSONObject().put("name", d.name).put("description", d.description).put("input_schema", JSONObject(d.schema)))
            }
            o.put("tools", t)
        }
        return o
    }

    private fun geminiBody(p: Provider, msgs: List<Msg>, system: String, tools: List<ToolDef>): JSONObject {
        val contents = JSONArray()
        var toolParts: JSONArray? = null
        for (m in msgs) {
            if (m.role == "tool") {
                val parts = toolParts ?: JSONArray().also {
                    toolParts = it
                    contents.put(JSONObject().put("role", "user").put("parts", it))
                }
                parts.put(
                    JSONObject().put(
                        "functionResponse",
                        JSONObject().put("name", m.toolName).put("response", JSONObject().put("result", m.text())),
                    ),
                )
                continue
            }
            if (m.role == "error") continue
            toolParts = null
            val parts = JSONArray()
            if (m.text().isNotBlank()) parts.put(JSONObject().put("text", m.text()))
            for (c in m.calls) {
                parts.put(JSONObject().put("functionCall", JSONObject().put("name", c.name).put("args", parseArgs(c.args))))
            }
            if (parts.length() > 0) {
                contents.put(JSONObject().put("role", if (m.role == "assistant") "model" else "user").put("parts", parts))
            }
        }
        val o = JSONObject().put("contents", contents)
        if (system.isNotBlank()) {
            o.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        }
        if (tools.isNotEmpty()) {
            val decls = JSONArray()
            for (d in tools) {
                val decl = JSONObject().put("name", d.name).put("description", d.description)
                val schema = JSONObject(d.schema)
                // Gemini menolak objek tanpa properti.
                if ((schema.optJSONObject("properties")?.length() ?: 0) > 0) decl.put("parameters", schema)
                decls.put(decl)
            }
            o.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
        }
        val gen = JSONObject()
        if (p.maxTokens > 0) gen.put("maxOutputTokens", p.maxTokens)
        if (p.temperature >= 0) gen.put("temperature", p.temperature)
        if (gen.length() > 0) o.put("generationConfig", gen)
        return o
    }

    private fun httpError(code: Int, body: String): ApiException {
        val detail = if (Native.loaded) Native.extractError(body).orEmpty() else body.take(300)
        return ApiException("HTTP $code: $detail", code)
    }

    /** Jalankan request streaming; dibatalkan seketika bila coroutine dibatalkan. */
    suspend fun stream(request: Request, kind: Kind, onEvent: suspend (Ev) -> Unit) {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val call = client.newCall(request)
            coroutineScope {
                val watcher = launch {
                    try { awaitCancellation() } finally { call.cancel() }
                }
                try {
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) throw httpError(resp.code, resp.peekBody(16_384).string())
                        val source = resp.body?.source() ?: throw ApiException("Respons kosong")
                        NativeStream(kind.code).use { ns ->
                            val buf = ByteArray(8192)
                            while (isActive) {
                                val n = source.read(buf)
                                if (n < 0) break
                                for (e in ns.feed(buf, n)) onEvent(e)
                            }
                            for (e in ns.finish()) onEvent(e)
                        }
                    }
                } catch (e: IOException) {
                    if (!isActive) throw CancellationException("dibatalkan")
                    throw ApiException("Jaringan: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    watcher.cancel()
                }
            }
        }
    }

    /** Blocking; panggil dari Dispatchers.IO. */
    fun listModels(p: Provider, key: String): List<String> {
        val req = builder(p, key, modelsUrl(p)).get().build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw httpError(resp.code, text)
            return try {
                val arr = if (text.trimStart().startsWith("[")) JSONArray(text) else {
                    val o = JSONObject(text)
                    o.optJSONArray("data") ?: o.optJSONArray("models") ?: JSONArray()
                }
                (0 until arr.length()).mapNotNull { i ->
                    val m = arr.optJSONObject(i) ?: return@mapNotNull null
                    val methods = m.optJSONArray("supportedGenerationMethods")
                    if (methods != null && !methods.toString().contains("generateContent")) return@mapNotNull null
                    m.optString("id").ifEmpty { m.optString("name").removePrefix("models/") }.ifEmpty { null }
                }.sorted()
            } catch (e: org.json.JSONException) {
                throw ApiException("Daftar model bukan JSON yang dikenali")
            }
        }
    }
}
