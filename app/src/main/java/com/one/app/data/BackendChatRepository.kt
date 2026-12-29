package com.one.app.data

import com.one.domain.BackendConfig
import com.one.domain.ChatMessage
import com.one.domain.ChatRepository
import com.one.domain.ChatRole
import com.one.domain.validationError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class BackendChatRepository : BackendCompletion {
    override suspend fun complete(
        messages: List<ChatMessage>,
        config: BackendConfig,
    ): String = withContext(Dispatchers.IO) {
        val validationError = config.validationError()
        require(validationError == null) { validationError ?: "Invalid backend configuration." }

        val endpoint = URL("${config.baseUrl.trim().trimEnd('/')}/v1/chat/completions")
        val payload = JSONObject()
            .put("provider", config.provider.wireValue)
            .put("model", config.model.trim())
            .put(
                "messages",
                JSONArray().apply {
                    messages.forEach { message ->
                        put(
                            JSONObject()
                                .put("role", if (message.role == ChatRole.USER) "user" else "assistant")
                                .put("content", message.content),
                        )
                    }
                },
            )

        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (config.backendAccessToken.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${config.backendAccessToken}")
            }
        }

        try {
            connection.outputStream.use { output ->
                output.write(payload.toString().toByteArray(Charsets.UTF_8))
            }

            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                connection.errorStream?.close()
                throw IOException("Backend returned HTTP $statusCode.")
            }

            val responseBody = connection.inputStream.use(::readLimited)
            val content = JSONObject(responseBody)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
            require(content.isNotEmpty()) { "The backend returned an empty assistant response." }
            content
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(input: java.io.InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var totalBytes = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            totalBytes += count
            if (totalBytes > MAX_RESPONSE_BYTES) {
                throw IOException("Backend response exceeds the 1 MiB limit.")
            }
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_RESPONSE_BYTES = 1024 * 1024
    }
}

interface BackendCompletion {
    suspend fun complete(messages: List<ChatMessage>, config: BackendConfig): String
}

class StoredChatRepository(
    private val database: LocalDatabase,
    private val backend: BackendCompletion,
) : ChatRepository {
    override suspend fun loadMessages(): List<ChatMessage> =
        withContext(Dispatchers.IO) { database.readMessages() }

    override suspend fun appendMessage(message: ChatMessage) {
        withContext(Dispatchers.IO) { database.insertMessage(message) }
    }

    override suspend fun clearMessages() {
        withContext(Dispatchers.IO) { database.deleteMessages() }
    }

    override suspend fun complete(messages: List<ChatMessage>, config: BackendConfig): String =
        backend.complete(messages, config)
}
