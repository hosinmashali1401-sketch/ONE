package com.one.app.data

import android.content.Context
import com.one.domain.BackendConfig
import com.one.domain.Provider

class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val secureTokenStore = SecureTokenStore(context)

    fun load(): BackendConfig {
        val provider = Provider.values().firstOrNull {
            it.name == preferences.getString(KEY_PROVIDER, Provider.OPENAI.name)
        } ?: Provider.OPENAI
        return BackendConfig(
            baseUrl = preferences.getString(KEY_BASE_URL, "").orEmpty(),
            provider = provider,
            model = preferences.getString(KEY_MODEL, "").orEmpty(),
            backendAccessToken = secureTokenStore.load(),
        )
    }

    fun save(config: BackendConfig) {
        if (config.backendAccessToken.isNotBlank()) {
            secureTokenStore.save(config.backendAccessToken)
        }
        preferences.edit()
            .putString(KEY_BASE_URL, config.baseUrl.trim())
            .putString(KEY_PROVIDER, config.provider.name)
            .putString(KEY_MODEL, config.model.trim())
            .apply()
    }

    fun clearBackendAccessToken() {
        secureTokenStore.clear()
    }

    private companion object {
        const val PREFERENCES_NAME = "one-settings"
        const val KEY_BASE_URL = "backend_base_url"
        const val KEY_PROVIDER = "provider"
        const val KEY_MODEL = "model"
    }
}
