package com.wtx.aiagent.data

/** Titik awal saja; semua field bisa diubah. Model kosong = pilih lewat "Ambil daftar model". */
data class Preset(val name: String, val kind: Kind, val baseUrl: String, val model: String = "")

val PRESETS = listOf(
    Preset("OpenAI", Kind.OPENAI, "https://api.openai.com/v1", "gpt-4o-mini"),
    Preset("Anthropic", Kind.ANTHROPIC, "https://api.anthropic.com"),
    Preset("Google Gemini", Kind.GEMINI, "https://generativelanguage.googleapis.com", "gemini-2.5-flash"),
    Preset("OpenRouter", Kind.OPENAI, "https://openrouter.ai/api/v1"),
    Preset("Groq", Kind.OPENAI, "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
    Preset("DeepSeek", Kind.OPENAI, "https://api.deepseek.com", "deepseek-chat"),
    Preset("Mistral", Kind.OPENAI, "https://api.mistral.ai/v1", "mistral-small-latest"),
    Preset("Together", Kind.OPENAI, "https://api.together.xyz/v1"),
    Preset("xAI", Kind.OPENAI, "https://api.x.ai/v1"),
    Preset("Ollama (Termux di HP ini)", Kind.OPENAI, "http://127.0.0.1:11434/v1"),
    Preset("LM Studio (LAN, ganti IP)", Kind.OPENAI, "http://192.168.1.2:1234/v1"),
    Preset("Kustom: OpenAI-compatible", Kind.OPENAI, "https://"),
    Preset("Kustom: Anthropic-compatible", Kind.ANTHROPIC, "https://"),
    Preset("Kustom: Gemini-compatible", Kind.GEMINI, "https://"),
)
