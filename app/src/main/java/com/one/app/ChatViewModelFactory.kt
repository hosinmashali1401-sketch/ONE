package com.one.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.one.app.data.SettingsStore
import com.one.domain.ChatRepository

class ChatViewModelFactory(
    private val repository: ChatRepository,
    private val settingsStore: SettingsStore,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(ChatViewModel::class.java)) {
            return ChatViewModel(repository, settingsStore) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
