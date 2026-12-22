package com.wtx.aiagent.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class Kind(val code: Int, val label: String) {
    OPENAI(0, "OpenAI-compatible"),
    ANTHROPIC(1, "Anthropic"),
    GEMINI(2, "Google Gemini"),
}

data class Provider(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val kind: Kind,
    val baseUrl: String,
    val model: String,
    /** Header tambahan, satu per baris "Nama: nilai"; {key} diganti API key. */
    val headers: String = "",
    /** 0 = tidak dikirim (Anthropic memakai 4096). */
    val maxTokens: Int = 0,
    /** Negatif = tidak dikirim. */
    val temperature: Double = -1.0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("kind", kind.name).put("baseUrl", baseUrl)
        .put("model", model).put("headers", headers).put("maxTokens", maxTokens).put("temperature", temperature)

    companion object {
        fun fromJson(o: JSONObject) = Provider(
            id = o.getString("id"),
            name = o.optString("name"),
            kind = runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.OPENAI),
            baseUrl = o.optString("baseUrl"),
            model = o.optString("model"),
            headers = o.optString("headers"),
            maxTokens = o.optInt("maxTokens", 0),
            temperature = o.optDouble("temperature", -1.0),
        )
    }
}

data class ToolCall(val id: String, val name: String, val args: String)

/**
 * Pesan percakapan. role: user | assistant | tool | error.
 * Teks ditulis thread jaringan dan dibaca thread UI, karena itu disinkronkan.
 */
class Msg(
    val role: String,
    text: String = "",
    val toolCallId: String = "",
    val toolName: String = "",
) {
    private val body = StringBuilder(text)
    private val thought = StringBuilder()

    @Volatile var calls: List<ToolCall> = emptyList()

    @Synchronized fun append(s: String) { body.append(s) }
    @Synchronized fun appendThought(s: String) { thought.append(s) }
    @Synchronized fun text(): String = body.toString()
    @Synchronized fun thought(): String = thought.toString()
    @Synchronized fun length(): Int = body.length

    fun toJson(): JSONObject {
        val arr = JSONArray()
        for (c in calls) arr.put(JSONObject().put("id", c.id).put("name", c.name).put("args", c.args))
        return JSONObject().put("role", role).put("text", text()).put("thought", thought())
            .put("calls", arr).put("toolCallId", toolCallId).put("toolName", toolName)
    }

    companion object {
        fun fromJson(o: JSONObject): Msg {
            val m = Msg(o.optString("role", "user"), o.optString("text"), o.optString("toolCallId"), o.optString("toolName"))
            m.appendThought(o.optString("thought"))
            val arr = o.optJSONArray("calls") ?: JSONArray()
            m.calls = (0 until arr.length()).map {
                val c = arr.getJSONObject(it)
                ToolCall(c.optString("id"), c.optString("name"), c.optString("args"))
            }
            return m
        }
    }
}

class Conversation(
    val id: String = UUID.randomUUID().toString(),
    var title: String = "Percakapan baru",
    val msgs: MutableList<Msg> = ArrayList(),
    var updated: Long = System.currentTimeMillis(),
)
