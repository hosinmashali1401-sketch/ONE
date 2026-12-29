package com.one.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.one.app.data.SettingsStore
import com.one.domain.BackendConfig
import com.one.domain.ChatMessage
import com.one.domain.ChatRepository
import com.one.domain.ChatRole
import com.one.domain.validationError
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val config: BackendConfig = BackendConfig(),
    val statusMessage: String = "",
    val errorMessage: String? = null,
    val isSending: Boolean = false,
)

class ChatViewModel(
    private val repository: ChatRepository,
    private val settingsStore: SettingsStore,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val config = settingsStore.load()
                val messages = repository.loadMessages()
                _uiState.value = ChatUiState(
                    messages = messages,
                    config = config,
                    statusMessage = if (config.validationError() == null) {
                        "تنظیمات ذخیره شده؛ اتصال هنگام ارسال پیام آزمایش می‌شود."
                    } else {
                        "اتصال بک‌اند تنظیم نشده است."
                    },
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.value = _uiState.value.copy(
                    errorMessage = "خواندن تنظیمات یا تاریخچه ناموفق بود: ${exception.message}",
                )
            }
        }
    }

    fun saveSettings(config: BackendConfig): Boolean {
        val error = config.validationError()
        if (error != null) {
            _uiState.value = _uiState.value.copy(errorMessage = translateValidationError(error))
            return false
        }

        val savedConfig = config.copy(
            backendAccessToken = config.backendAccessToken.ifBlank {
                _uiState.value.config.backendAccessToken
            },
        )
        try {
            settingsStore.save(savedConfig)
        } catch (exception: Exception) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "ذخیرهٔ امن تنظیمات ناموفق بود: ${exception.message}",
            )
            return false
        }
        _uiState.value = _uiState.value.copy(
            config = savedConfig,
            statusMessage = "تنظیمات ذخیره شد؛ اتصال هنگام ارسال پیام آزمایش می‌شود.",
            errorMessage = null,
        )
        return true
    }

    fun sendMessage(text: String): Boolean {
        val current = _uiState.value
        if (current.isSending) return false
        if (current.config.validationError() != null) {
            _uiState.value = current.copy(
                statusMessage = "اتصال بک‌اند تنظیم نشده است.",
                errorMessage = "ابتدا نشانی HTTPS و نام مدل را در تنظیمات وارد کنید.",
            )
            return false
        }

        val content = text.trim()
        if (content.isEmpty()) return false
        val userMessage = newMessage(ChatRole.USER, content)
        _uiState.value = current.copy(
            messages = current.messages + userMessage,
            isSending = true,
            errorMessage = null,
            statusMessage = "در حال ارسال از طریق بک‌اند…",
        )
        viewModelScope.launch {
            try {
                repository.appendMessage(userMessage)
                val reply = repository.complete(_uiState.value.messages, current.config)
                val assistantMessage = newMessage(ChatRole.ASSISTANT, reply)
                repository.appendMessage(assistantMessage)
                _uiState.value = _uiState.value.copy(
                    messages = _uiState.value.messages + assistantMessage,
                    isSending = false,
                    errorMessage = null,
                    statusMessage = "پاسخ دریافت شد.",
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSending = false,
                    errorMessage = "خطای ارتباط با بک‌اند: ${exception.message ?: "خطای نامشخص"}",
                    statusMessage = "پاسخی از بک‌اند دریافت نشد.",
                )
            }
        }
        return true
    }

    fun clearHistory() {
        if (_uiState.value.isSending) return
        viewModelScope.launch {
            try {
                repository.clearMessages()
                _uiState.value = _uiState.value.copy(messages = emptyList(), errorMessage = null)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.value = _uiState.value.copy(
                    errorMessage = "پاک کردن تاریخچه ناموفق بود: ${exception.message}",
                )
            }
        }
    }

    fun clearBackendAccessToken() {
        try {
            settingsStore.clearBackendAccessToken()
            _uiState.value = _uiState.value.copy(
                config = _uiState.value.config.copy(backendAccessToken = ""),
                statusMessage = "توکن دسترسی بک‌اند حذف شد.",
                errorMessage = null,
            )
        } catch (exception: Exception) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "حذف توکن بک‌اند ناموفق بود: ${exception.message}",
            )
        }
    }

    private fun translateValidationError(error: String): String = when (error) {
        "Enter a model name." -> "نام مدل را وارد کنید."
        "Enter a valid HTTPS backend URL." -> "نشانی معتبر HTTPS برای بک‌اند وارد کنید."
        "The backend URL must use HTTPS and include a host." ->
            "نشانی بک‌اند باید HTTPS باشد و نام میزبان داشته باشد."
        "The backend URL must not contain credentials, a query, or a fragment." ->
            "نشانی بک‌اند نباید شامل اطلاعات ورود، پارامتر پرس‌وجو یا بخش fragment باشد."
        "The backend token must be printable ASCII without whitespace and at most 4096 characters." ->
            "توکن بک‌اند باید بدون فاصله، از نویسه‌های ASCII قابل‌چاپ باشد و حداکثر ۴۰۹۶ نویسه داشته باشد."
        else -> error
    }

    private fun newMessage(role: ChatRole, content: String) = ChatMessage(
        id = UUID.randomUUID().toString(),
        role = role,
        content = content,
        createdAtMillis = System.currentTimeMillis(),
    )
}
