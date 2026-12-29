package com.one.app

import android.app.Application
import com.one.app.data.BackendChatRepository
import com.one.app.data.LocalDatabase
import com.one.app.data.SettingsStore
import com.one.app.data.StoredChatRepository

class OneApplication : Application() {
    lateinit var chatRepository: StoredChatRepository
        private set

    lateinit var settingsStore: SettingsStore
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        chatRepository = StoredChatRepository(
            database = LocalDatabase(this),
            backend = BackendChatRepository(),
        )
    }
}
