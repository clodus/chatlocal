package com.perso.localllm.vocal

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var chatTitleText: TextView
    private lateinit var modelSubtitleText: TextView
    private lateinit var listeningBanner: TextView
    private lateinit var emptyStateLayout: LinearLayout
    private lateinit var messagesRecyclerView: RecyclerView
    private lateinit var conversationsRecyclerView: RecyclerView
    private lateinit var promptInput: EditText
    private lateinit var micButton: ImageButton
    private lateinit var sendButton: ImageButton

    private lateinit var storage: ConversationStorage
    private lateinit var settings: LlmSettings
    private lateinit var conversations: MutableList<Conversation>
    private lateinit var currentConversation: Conversation

    private lateinit var messageAdapter: MessageAdapter
    private lateinit var conversationAdapter: ConversationAdapter
    private lateinit var voiceHelper: VoiceDictationHelper

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var generationJob: Job? = null
    private var textBeforeDictation: String = ""

    // Fallback boite de dialogue vocale systeme (si SpeechRecognizer direct indisponible)
    private val systemSpeechDialogLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                val spoken = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    ?.trim()
                if (!spoken.isNullOrEmpty()) {
                    applyTranscriptToInput(spoken)
                }
            }
        }

    // Demande de permission RECORD_AUDIO a l'execution
    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                beginDictationSession()
            } else {
                // Meme sans permission micro directe, l'intent systeme peut fonctionner
                launchSystemSpeechDialog()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        storage = ConversationStorage(this)
        settings = storage.loadSettings()
        conversations = storage.loadConversations()
        currentConversation = conversations.first()

        tts = TextToSpeech(this, this)

        bindViews()
        setupAdapters()
        setupVoiceDictation()
        refreshConversationView()
    }

    private fun bindViews() {
        drawerLayout = findViewById(R.id.drawerLayout)
        chatTitleText = findViewById(R.id.chatTitleText)
        modelSubtitleText = findViewById(R.id.modelSubtitleText)
        listeningBanner = findViewById(R.id.listeningBanner)
        emptyStateLayout = findViewById(R.id.emptyStateLayout)
        messagesRecyclerView = findViewById(R.id.messagesRecyclerView)
        conversationsRecyclerView = findViewById(R.id.conversationsRecyclerView)
        promptInput = findViewById(R.id.promptInput)
        micButton = findViewById(R.id.micButton)
        sendButton = findViewById(R.id.sendButton)

        findViewById<ImageButton>(R.id.menuButton).setOnClickListener {
            drawerLayout.openDrawer(GravityCompat.START)
        }

        findViewById<ImageButton>(R.id.settingsButton).setOnClickListener {
            showSettingsDialog()
        }

        findViewById<MaterialButton>(R.id.newChatButton).setOnClickListener {
            val fresh = storage.createBlankConversation()
            conversations.add(0, fresh)
            currentConversation = fresh
            storage.saveConversations(conversations)
            conversationAdapter.setActiveConversation(fresh.id)
            refreshConversationView()
            drawerLayout.closeDrawer(GravityCompat.START)
        }

        micButton.setOnClickListener {
            toggleVoiceDictation()
        }

        sendButton.setOnClickListener {
            if (generationJob?.isActive == true) {
                generationJob?.cancel()
                updateSendButtonState(isGenerating = false)
            } else {
                sendCurrentPrompt()
            }
        }
    }

    private fun setupAdapters() {
        messagesRecyclerView.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        messageAdapter = MessageAdapter(currentConversation.messages)
        messagesRecyclerView.adapter = messageAdapter

        conversationsRecyclerView.layoutManager = LinearLayoutManager(this)
        conversationAdapter = ConversationAdapter(
            conversations = conversations,
            activeId = currentConversation.id,
            onSelect = { selected ->
                generationJob?.cancel()
                currentConversation = selected
                conversationAdapter.setActiveConversation(selected.id)
                refreshConversationView()
                drawerLayout.closeDrawer(GravityCompat.START)
            },
            onDelete = { toDelete ->
                conversations.remove(toDelete)
                if (conversations.isEmpty()) {
                    conversations.add(storage.createBlankConversation())
                }
                if (currentConversation.id == toDelete.id) {
                    currentConversation = conversations.first()
                }
                storage.saveConversations(conversations)
                conversationAdapter.setActiveConversation(currentConversation.id)
                refreshConversationView()
            }
        )
        conversationsRecyclerView.adapter = conversationAdapter
    }

    private fun setupVoiceDictation() {
        voiceHelper = VoiceDictationHelper(
            context = this,
            onListeningStateChanged = { active ->
                listeningBanner.visibility = if (active) View.VISIBLE else View.GONE
                micButton.setBackgroundResource(
                    if (active) R.drawable.bg_mic_button_active else R.drawable.bg_mic_button
                )
            },
            onPartialTranscript = { partial ->
                applyTranscriptToInput(partial)
            },
            onFinalTranscript = { finalSpoken ->
                applyTranscriptToInput(finalSpoken)
                textBeforeDictation = promptInput.text.toString().trimEnd()
            },
            onFallbackToDialogRequired = {
                launchSystemSpeechDialog()
            },
            onErrorMessage = { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun toggleVoiceDictation() {
        if (voiceHelper.isListening) {
            voiceHelper.stopListening()
            return
        }

        val hasAudioPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (hasAudioPerm) {
            beginDictationSession()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun beginDictationSession() {
        textBeforeDictation = promptInput.text.toString().trimEnd()
        voiceHelper.startDirectListening()
    }

    private fun launchSystemSpeechDialog() {
        textBeforeDictation = promptInput.text.toString().trimEnd()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.dictation_prompt))
        }
        try {
            systemSpeechDialogLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.speech_unavailable), Toast.LENGTH_LONG).show()
        }
    }

    private fun applyTranscriptToInput(spokenSegment: String) {
        val combined = if (textBeforeDictation.isBlank()) {
            spokenSegment
        } else {
            "$textBeforeDictation $spokenSegment"
        }
        promptInput.setText(combined)
        promptInput.setSelection(combined.length)
    }

    private fun refreshConversationView() {
        chatTitleText.text = currentConversation.title
        modelSubtitleText.text = "${settings.modelName} • ${settings.serverUrl}"
        messageAdapter = MessageAdapter(currentConversation.messages)
        messagesRecyclerView.adapter = messageAdapter
        updateEmptyState()
        if (currentConversation.messages.isNotEmpty()) {
            messagesRecyclerView.scrollToPosition(currentConversation.messages.size - 1)
        }
    }

    private fun updateEmptyState() {
        val isEmpty = currentConversation.messages.isEmpty()
        emptyStateLayout.visibility = if (isEmpty) View.VISIBLE else View.GONE
        messagesRecyclerView.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    private fun updateSendButtonState(isGenerating: Boolean) {
        sendButton.setImageResource(if (isGenerating) R.drawable.ic_stop else R.drawable.ic_send)
    }

    private fun sendCurrentPrompt() {
        if (voiceHelper.isListening) {
            voiceHelper.stopListening()
        }

        val text = promptInput.text.toString().trim()
        if (text.isEmpty()) return

        promptInput.setText("")
        textBeforeDictation = ""

        if (currentConversation.messages.isEmpty()) {
            currentConversation.title = text.take(36)
            chatTitleText.text = currentConversation.title
        }

        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = "user",
            content = text
        )
        currentConversation.messages.add(userMsg)

        val assistantMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = "assistant",
            content = ""
        )
        currentConversation.messages.add(assistantMsg)
        val assistantIndex = currentConversation.messages.lastIndex

        updateEmptyState()
        messageAdapter.notifyDataSetChanged()
        messagesRecyclerView.scrollToPosition(assistantIndex)
        conversationAdapter.notifyDataSetChanged()

        updateSendButtonState(isGenerating = true)

        val historySnapshot = currentConversation.messages.dropLast(1)

        generationJob = lifecycleScope.launch {
            val result = LocalLlmClient.streamChat(
                settings = settings,
                history = historySnapshot,
                onToken = { token ->
                    runOnUiThread {
                        assistantMsg.content += token
                        messageAdapter.notifyItemChanged(assistantIndex)
                        messagesRecyclerView.scrollToPosition(assistantIndex)
                    }
                }
            )

            result.onFailure { err ->
                if (assistantMsg.content.isBlank()) {
                    assistantMsg.content =
                        "⚠️ Connexion au modèle local impossible (${settings.serverUrl}).
" +
                        "Détail : ${err.localizedMessage ?: "Serveur injoignable"}.

" +
                        "Vérifiez l'adresse et le modèle via l'icône ⚙️ en haut à droite."
                    messageAdapter.notifyItemChanged(assistantIndex)
                }
            }

            if (settings.speakResponses && ttsReady && assistantMsg.content.isNotBlank() && result.isSuccess) {
                tts?.speak(assistantMsg.content, TextToSpeech.QUEUE_FLUSH, null, assistantMsg.id)
            }

            storage.saveConversations(conversations)
            conversationAdapter.notifyDataSetChanged()
            updateSendButtonState(isGenerating = false)
        }
    }

    private fun showSettingsDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val urlInput = dialogView.findViewById<EditText>(R.id.serverUrlInput)
        val modelInput = dialogView.findViewById<EditText>(R.id.modelNameInput)
        val sysInput = dialogView.findViewById<EditText>(R.id.systemPromptInput)
        val ttsSwitch = dialogView.findViewById<MaterialSwitch>(R.id.ttsSwitch)
        val detectBtn = dialogView.findViewById<MaterialButton>(R.id.detectModelsButton)

        urlInput.setText(settings.serverUrl)
        modelInput.setText(settings.modelName)
        sysInput.setText(settings.systemPrompt)
        ttsSwitch.isChecked = settings.speakResponses

        detectBtn.setOnClickListener {
            val candidateUrl = urlInput.text.toString().trim()
            detectBtn.isEnabled = false
            detectBtn.text = "Recherche en cours…"
            lifecycleScope.launch {
                val res = LocalLlmClient.fetchAvailableModels(candidateUrl)
                detectBtn.isEnabled = true
                detectBtn.text = getString(R.string.fetch_models_btn)
                res.onSuccess { models ->
                    if (models.isEmpty()) {
                        Toast.makeText(this@MainActivity, "Aucun modèle trouvé sur ce serveur.", Toast.LENGTH_SHORT).show()
                    } else {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Choisir un modèle détecté")
                            .setItems(models.toTypedArray()) { _, which ->
                                modelInput.setText(models[which])
                            }
                            .show()
                    }
                }.onFailure { err ->
                    Toast.makeText(
                        this@MainActivity,
                        "Serveur injoignable : ${err.localizedMessage}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setView(dialogView)
            .setPositiveButton(R.string.save_btn) { _, _ ->
                settings = LlmSettings(
                    serverUrl = urlInput.text.toString().trim().ifEmpty { "http://127.0.0.1:11434" },
                    modelName = modelInput.text.toString().trim().ifEmpty { "llama3.2" },
                    systemPrompt = sysInput.text.toString().trim(),
                    speakResponses = ttsSwitch.isChecked
                )
                storage.saveSettings(settings)
                modelSubtitleText.text = "${settings.modelName} • ${settings.serverUrl}"
            }
            .setNegativeButton(R.string.cancel_btn, null)
            .show()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale.getDefault())
            ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    override fun onDestroy() {
        generationJob?.cancel()
        voiceHelper.release()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
