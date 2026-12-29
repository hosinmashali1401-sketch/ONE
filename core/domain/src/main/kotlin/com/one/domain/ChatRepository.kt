package com.one.domain

interface ChatRepository {
    suspend fun loadMessages(): List<ChatMessage>

    suspend fun appendMessage(message: ChatMessage)

    suspend fun clearMessages()

    suspend fun complete(
        messages: List<ChatMessage>,
        config: BackendConfig,
    ): String
}
