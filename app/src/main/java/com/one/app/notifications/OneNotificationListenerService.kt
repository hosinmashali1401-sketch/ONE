package com.one.app.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

data class ActiveNotificationSummary(
    val packageName: String,
    val title: String,
    val text: String,
    val postedAtMillis: Long,
) {
    fun asPromptText(): String = buildString {
        append("برنامه: ")
        append(packageName)
        if (title.isNotBlank()) {
            append("\nعنوان: ")
            append(title)
        }
        if (text.isNotBlank()) {
            append("\nمتن اعلان: ")
            append(text)
        }
    }

    fun asPickerLabel(): String = listOf(title, text.ifBlank { packageName })
        .filter(String::isNotBlank)
        .joinToString(" — ")
        .take(MAX_LABEL_CHARACTERS)

    companion object {
        private const val MAX_LABEL_CHARACTERS = 240
        private const val MAX_FIELD_CHARACTERS = 2_000

        internal fun from(statusBarNotification: StatusBarNotification): ActiveNotificationSummary? {
            val extras = statusBarNotification.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                .take(MAX_FIELD_CHARACTERS)
            val text = (
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                    ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                )?.toString().orEmpty().take(MAX_FIELD_CHARACTERS)
            if (title.isBlank() && text.isBlank()) return null
            return ActiveNotificationSummary(
                packageName = statusBarNotification.packageName,
                title = title,
                text = text,
                postedAtMillis = statusBarNotification.postTime,
            )
        }
    }
}

class OneNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        activeService = this
    }

    override fun onListenerDisconnected() {
        if (activeService === this) activeService = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var activeService: OneNotificationListenerService? = null

        fun readActiveNotifications(): List<ActiveNotificationSummary>? {
            val service = activeService ?: return null
            return service.activeNotifications
                .asSequence()
                .sortedByDescending { it.postTime }
                .mapNotNull(ActiveNotificationSummary::from)
                .take(MAX_NOTIFICATIONS)
                .toList()
        }

        private const val MAX_NOTIFICATIONS = 20
    }
}
