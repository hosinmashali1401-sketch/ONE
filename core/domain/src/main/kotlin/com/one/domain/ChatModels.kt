package com.one.domain

enum class ChatRole {
    USER,
    ASSISTANT,
}

enum class Provider(val wireValue: String) {
    OPENAI("openai"),
    GEMINI("gemini"),
}

data class ChatMessage(
    val id: String,
    val role: ChatRole,
    val content: String,
    val createdAtMillis: Long,
)

data class BackendConfig(
    val baseUrl: String = "",
    val provider: Provider = Provider.OPENAI,
    val model: String = "",
    val backendAccessToken: String = "",
)
