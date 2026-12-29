package com.one.app

import android.Manifest
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.one.app.data.SettingsStore
import com.one.app.notifications.OneNotificationListenerService
import com.one.app.overlay.FloatingBubbleService
import com.one.domain.BackendConfig
import com.one.domain.ChatMessage
import com.one.domain.ChatRole
import com.one.domain.Provider
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect

class MainActivity : ComponentActivity() {
    private lateinit var viewModel: ChatViewModel
    private lateinit var backendStatus: TextView
    private lateinit var localFeaturesStatus: TextView
    private lateinit var errorStatus: TextView
    private lateinit var messagesContainer: LinearLayout
    private lateinit var backendUrlInput: EditText
    private lateinit var backendTokenInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var providerInput: Spinner
    private lateinit var composer: EditText
    private lateinit var sendButton: Button
    private lateinit var speakButton: Button
    private lateinit var clearHistoryButton: Button
    private lateinit var bubbleButton: Button
    private lateinit var textToSpeech: TextToSpeech
    private var ttsReady = false
    private var faTtsAvailable = false
    private var settingsReadError: String? = null
    private var voiceTurnPending = false
    private var assistantBeforeVoiceTurn: String? = null
    private var queuedSpeech: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as OneApplication
        viewModel = ViewModelProvider(
            this,
            ChatViewModelFactory(app.chatRepository, app.settingsStore),
        )[ChatViewModel::class.java]

        setContentView(createContent(app.settingsStore))
        settingsReadError?.let { errorStatus.text = it }
        textToSpeech = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                val languageStatus = textToSpeech.setLanguage(Locale("fa", "IR"))
                faTtsAvailable = languageStatus >= TextToSpeech.LANG_AVAILABLE
                if (faTtsAvailable) {
                    queuedSpeech?.let(::speakText)
                } else {
                    queuedSpeech = null
                    errorStatus.text = getString(R.string.tts_unavailable)
                }
            } else {
                queuedSpeech = null
                errorStatus.text = getString(R.string.tts_unavailable)
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect(::render)
            }
        }
        updateLocalFeaturesStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::localFeaturesStatus.isInitialized) updateLocalFeaturesStatus()
    }

    override fun onDestroy() {
        if (::textToSpeech.isInitialized) textToSpeech.shutdown()
        super.onDestroy()
    }

    @Deprecated("Speech input uses the platform activity result contract.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SPEECH || resultCode != RESULT_OK) return
        val recognizedText = data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
        if (recognizedText.isNullOrBlank()) {
            errorStatus.text = getString(R.string.speech_error)
        } else {
            composer.setText(recognizedText)
            assistantBeforeVoiceTurn = viewModel.uiState.value.messages
                .lastOrNull { it.role == ChatRole.ASSISTANT }
                ?.id
            voiceTurnPending = true
            if (viewModel.sendMessage(recognizedText)) {
                composer.text.clear()
            } else {
                voiceTurnPending = false
            }
        }
    }

    @Deprecated("Permission callback retained for the minimum supported API level.")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MICROPHONE &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        ) {
            launchSpeechRecognizer()
        } else if (requestCode == REQUEST_MICROPHONE) {
            errorStatus.text = getString(R.string.speech_permission_required)
        }
    }

    private fun createContent(settingsStore: SettingsStore): View {
        val config = try {
            settingsStore.load()
        } catch (exception: Exception) {
            settingsReadError = "خواندن تنظیمات امن ناموفق بود: ${exception.message}"
            BackendConfig()
        }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(0xFFF7F6FC.toInt())
        }
        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            addView(
                page,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        page.addView(text(getString(R.string.app_name), 30f, bold = true))
        page.addView(text(getString(R.string.app_subtitle), 14f, color = 0xFF666274.toInt()))

        val settingsCard = card()
        settingsCard.addView(text(getString(R.string.settings_title), 18f, bold = true))
        providerInput = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf(getString(R.string.provider_openai), getString(R.string.provider_gemini)),
            )
            setSelection(if (config.provider == Provider.GEMINI) 1 else 0)
        }
        settingsCard.addView(providerInput)
        backendUrlInput = editText(getString(R.string.backend_url_hint), config.baseUrl)
        settingsCard.addView(backendUrlInput)
        backendTokenInput = editText(getString(R.string.backend_token_hint), "").apply {
            hint = getString(R.string.backend_token_saved)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            textDirection = View.TEXT_DIRECTION_LTR
        }
        settingsCard.addView(backendTokenInput)
        modelInput = editText(getString(R.string.model_hint), config.model).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.START
        }
        settingsCard.addView(modelInput)
        settingsCard.addView(button(getString(R.string.save_settings)) {
            val provider = if (providerInput.selectedItemPosition == 1) Provider.GEMINI else Provider.OPENAI
            val saved = viewModel.saveSettings(
                BackendConfig(
                    baseUrl = backendUrlInput.text.toString(),
                    provider = provider,
                    model = modelInput.text.toString(),
                    backendAccessToken = backendTokenInput.text.toString(),
                ),
            )
            if (saved) backendTokenInput.text.clear()
        })
        settingsCard.addView(button(getString(R.string.clear_backend_token)) {
            viewModel.clearBackendAccessToken()
        })
        settingsCard.addView(text(getString(R.string.backend_auth_warning), 12f, color = 0xFF666274.toInt()))
        backendStatus = text("", 13f, color = 0xFF484554.toInt())
        settingsCard.addView(backendStatus)
        errorStatus = text("", 13f, color = 0xFFB3261E.toInt())
        settingsCard.addView(errorStatus)
        page.addView(settingsCard, matchWidth())

        val chatCard = card()
        chatCard.addView(text(getString(R.string.chat_title), 18f, bold = true))
        messagesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        chatCard.addView(
            messagesContainer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
        clearHistoryButton = button(getString(R.string.clear_history)) { confirmClearHistory() }
        chatCard.addView(clearHistoryButton)
        page.addView(
            chatCard,
            matchWidth().apply { topMargin = dp(12) },
        )

        composer = EditText(this).apply {
            hint = getString(R.string.message_hint)
            minLines = 1
            maxLines = 4
            gravity = Gravity.TOP or Gravity.END
            setSingleLine(false)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        page.addView(composer, matchWidth().apply { topMargin = dp(12) })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        sendButton = button(getString(R.string.send_message)) { sendMessage() }
        actions.addView(sendButton, weightedWidth())
        actions.addView(
            button(getString(R.string.voice_input)) { requestSpeechInput() },
            weightedWidth().apply { marginStart = dp(8) },
        )
        actions.addView(
            button(getString(R.string.speak_latest)) { speakLatestReply() },
            weightedWidth().apply { marginStart = dp(8) },
        )
        page.addView(actions, matchWidth())
        speakButton = actions.getChildAt(2) as Button

        val localCard = card()
        localCard.addView(text(getString(R.string.local_features_title), 18f, bold = true))
        bubbleButton = button(getString(R.string.enable_bubble)) { toggleBubble() }
        localCard.addView(bubbleButton)
        localCard.addView(button(getString(R.string.open_accessibility_settings)) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        localCard.addView(button(getString(R.string.open_notification_settings)) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        localCard.addView(button(getString(R.string.choose_notification)) { chooseNotification() })
        localFeaturesStatus = text("", 13f, color = 0xFF484554.toInt())
        localCard.addView(localFeaturesStatus)
        localCard.addView(
            text(getString(R.string.bubble_capability_note), 12f, color = 0xFF666274.toInt()),
        )
        localCard.addView(
            text(getString(R.string.accessibility_privacy_note), 12f, color = 0xFF666274.toInt()),
        )
        localCard.addView(
            text(getString(R.string.notification_privacy_note), 12f, color = 0xFF666274.toInt()),
        )
        page.addView(localCard, matchWidth().apply { topMargin = dp(12) })
        return scrollView
    }

    private fun render(state: ChatUiState) {
        backendStatus.text = state.statusMessage
        errorStatus.text = state.errorMessage.orEmpty()
        sendButton.isEnabled = !state.isSending
        clearHistoryButton.isEnabled = !state.isSending
        renderMessages(state.messages)
        speakButton.isEnabled = state.messages.any { it.role == ChatRole.ASSISTANT }
        if (voiceTurnPending && !state.isSending) {
            if (state.errorMessage != null) {
                voiceTurnPending = false
            } else {
                val reply = state.messages.lastOrNull { it.role == ChatRole.ASSISTANT }
                if (reply != null && reply.id != assistantBeforeVoiceTurn) {
                    voiceTurnPending = false
                    speakText(reply.content)
                }
            }
        }
    }

    private fun renderMessages(messages: List<ChatMessage>) {
        messagesContainer.removeAllViews()
        if (messages.isEmpty()) {
            messagesContainer.addView(text(getString(R.string.empty_chat), 14f, color = 0xFF666274.toInt()))
            return
        }
        messages.forEach { message ->
            val isUser = message.role == ChatRole.USER
            val bubble = TextView(this).apply {
                text = "${getString(if (isUser) R.string.role_you else R.string.role_one)}\n${message.content}"
                textSize = 15f
                setTextColor(0xFF201F26.toInt())
                gravity = Gravity.END
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(if (isUser) 0xFFEAE7FF.toInt() else 0xFFF0EFF4.toInt())
                }
            }
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(8)
                if (isUser) marginStart = dp(24) else marginEnd = dp(24)
            }
            messagesContainer.addView(bubble, params)
        }
    }

    private fun sendMessage() {
        if (viewModel.sendMessage(composer.text.toString())) {
            composer.text.clear()
        }
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setMessage(R.string.clear_confirmation)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> viewModel.clearHistory() }
            .show()
    }

    private fun toggleBubble() {
        if (FloatingBubbleService.isRunning) {
            stopService(Intent(this, FloatingBubbleService::class.java))
            window.decorView.postDelayed(::updateLocalFeaturesStatus, 300)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            errorStatus.text = getString(R.string.bubble_permission_required)
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
            return
        }
        startService(Intent(this, FloatingBubbleService::class.java))
        window.decorView.postDelayed(::updateLocalFeaturesStatus, 300)
    }

    private fun requestSpeechInput() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MICROPHONE)
        } else {
            launchSpeechRecognizer()
        }
    }

    private fun launchSpeechRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.message_hint))
        }
        try {
            startActivityForResult(intent, REQUEST_SPEECH)
        } catch (_: android.content.ActivityNotFoundException) {
            errorStatus.text = getString(R.string.speech_unavailable)
        }
    }

    private fun speakLatestReply() {
        val message = viewModel.uiState.value.messages.lastOrNull { it.role == ChatRole.ASSISTANT }
        if (message == null) {
            errorStatus.text = getString(R.string.tts_unavailable)
            return
        }
        speakText(message.content)
    }

    private fun speakText(text: String) {
        if (!ttsReady) {
            queuedSpeech = text
            return
        }
        if (!faTtsAvailable) {
            errorStatus.text = getString(R.string.tts_unavailable)
            return
        }
        queuedSpeech = null
        if (textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "one-reply") ==
            TextToSpeech.ERROR
        ) {
            errorStatus.text = getString(R.string.tts_unavailable)
        }
    }

    private fun chooseNotification() {
        if (!isNotificationListenerEnabled()) {
            errorStatus.text = getString(R.string.notification_access_required)
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            return
        }
        val notifications = OneNotificationListenerService.readActiveNotifications()
        if (notifications == null) {
            errorStatus.text = getString(R.string.notification_service_disconnected)
            return
        }
        if (notifications.isEmpty()) {
            errorStatus.text = getString(R.string.no_active_notifications)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.choose_notification)
            .setItems(notifications.map { it.asPickerLabel() }.toTypedArray()) { _, index ->
                val prompt = notifications[index].asPromptText()
                composer.setText(prompt)
                composer.setSelection(composer.text.length)
                errorStatus.text = getString(R.string.notification_added_to_message)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updateLocalFeaturesStatus() {
        val bubbleStatus = if (FloatingBubbleService.isRunning) {
            getString(R.string.bubble_running)
        } else {
            getString(R.string.bubble_stopped)
        }
        val accessibilityEnabled = isServiceEnabled(
            Settings.Secure.ACCESSIBILITY_ENABLED,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ComponentName(this, com.one.app.accessibility.OneAccessibilityService::class.java),
        )
        val notificationsEnabled = isNotificationListenerEnabled()
        localFeaturesStatus.text = buildString {
            append(bubbleStatus)
            append('\n')
            append("دسترس‌پذیری: ")
            append(if (accessibilityEnabled) {
                getString(R.string.accessibility_enabled_status)
            } else {
                getString(R.string.accessibility_disabled_status)
            })
            append('\n')
            append("اعلان‌ها: ")
            append(if (notificationsEnabled) {
                getString(R.string.notification_enabled_status)
            } else {
                getString(R.string.notification_disabled_status)
            })
        }
        bubbleButton.text = getString(
            if (FloatingBubbleService.isRunning) R.string.stop_bubble else R.string.enable_bubble,
        )
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners",
        ).orEmpty()
        val expected = ComponentName(this, com.one.app.notifications.OneNotificationListenerService::class.java)
        return enabledListeners.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }

    private fun isServiceEnabled(
        enabledFlag: String,
        servicesSetting: String,
        component: ComponentName,
    ): Boolean {
        if (Settings.Secure.getInt(contentResolver, enabledFlag, 0) != 1) return false
        val enabledServices = Settings.Secure.getString(contentResolver, servicesSetting).orEmpty()
        return enabledServices.split(':').any { ComponentName.unflattenFromString(it) == component }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0xFFFFFFFF.toInt())
        }
    }

    private fun text(
        value: String,
        sizeSp: Float,
        color: Int = 0xFF201F26.toInt(),
        bold: Boolean = false,
    ) = TextView(this).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        gravity = Gravity.END
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun editText(hintText: String, value: String) = EditText(this).apply {
        hint = hintText
        setText(value)
        textDirection = View.TEXT_DIRECTION_LTR
        gravity = Gravity.START
        setSingleLine(true)
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_VARIATION_URI
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { action() }
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    )

    private fun weightedWidth() = LinearLayout.LayoutParams(
        0,
        ViewGroup.LayoutParams.WRAP_CONTENT,
        1f,
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val REQUEST_SPEECH = 101
        const val REQUEST_MICROPHONE = 102
    }
}
