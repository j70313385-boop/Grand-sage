package com.arena.assistantia.api

enum class ApiProvider(
    val title: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val requiresApiKey: Boolean
) {
    OPENAI("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", true),
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1", "claude-3-5-sonnet-latest", true),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-2.0-flash", true),
    OPENAI_COMPATIBLE("OpenAI-compatible / personnalisé", "", "", false),
    OLLAMA("Ollama local", "http://10.0.2.2:11434/v1", "", false);

    val usesOpenAiChatFormat: Boolean
        get() = this == OPENAI || this == OPENAI_COMPATIBLE || this == OLLAMA

    companion object {
        fun fromId(id: String?): ApiProvider =
            entries.firstOrNull { it.name == id } ?: OPENAI
    }
}

data class ApiConfiguration(
    val provider: ApiProvider,
    val baseUrl: String,
    val model: String
)

data class ChatMessage(
    val role: String,
    val content: String
)
