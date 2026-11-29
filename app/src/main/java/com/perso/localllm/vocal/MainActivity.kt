package com.perso.localllm.vocal

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioGroup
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
import java.io.File
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var chatTitleText: TextView
    private lateinit var modelSubtitleText: TextView
    private lateinit var listeningBanner: TextView
    private lateinit var loadingModelBanner: TextView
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
    private lateinit var llmEngine: TaskLlmEngine

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var generationJob: Job? = null
    private var modelLoadJob: Job? = null
    private var textBeforeDictation: String = ""

    // Reference vers le champ de chemin lorsque la boite de dialogue Parametres est ouverte
    private var activeDialogPathInput: EditText? = null

    private val pickTaskFileLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                Toast.makeText(this, "Préparation du fichier .task…", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val res = llmEngine.resolveOrImportPickedUri(uri)
                    res.onSuccess { resolvedPath ->
                        activeDialogPathInput?.setText(resolvedPath)
                        Toast.makeText(
                            this@MainActivity,
                            "Chemin sélectionné : ${File(resolvedPath).name}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }.onFailure { err ->
                        Toast.makeText(
                            this@MainActivity,
                            "Erreur fichier : ${err.localizedMessage}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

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

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                beginDictationSession()
            } else {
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
        llmEngine = TaskLlmEngine(applicationContext)

        tts = TextToSpeech(this, this)

        bindViews()
        setupAdapters()
        setupVoiceDictation()
        refreshConversationView()

        if (settings.modelPath.isNotBlank()) {
            triggerModelLoadInBackground()
        }
    }

    private fun bindViews() {
        drawerLayout = findViewById(R.id.drawerLayout)
        chatTitleText = findViewById(R.id.chatTitleText)
        modelSubtitleText = findViewById(R.id.modelSubtitleText)
        listeningBanner = findViewById(R.id.listeningBanner)
        loadingModelBanner = findViewById(R.id.loadingModelBanner)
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

        findViewById<LinearLayout>(R.id.headerTitleContainer).setOnClickListener {
            showSettingsDialog()
        }

        findViewById<MaterialButton>(R.id.emptyConfigureButton).setOnClickListener {
            showSettingsDialog()
        }

        findViewById<MaterialButton>(R.id.newChatButton).setOnClickListener {
            generationJob?.cancel()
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

    private fun triggerModelLoadInBackground() {
        modelLoadJob?.cancel()
        val normalized = llmEngine.normalizePath(settings.modelPath)
        if (normalized.isEmpty()) {
            modelSubtitleText.text = getString(R.string.no_model_subtitle)
            loadingModelBanner.visibility = View.GONE
            return
        }

        val shortName = File(normalized).name
        modelSubtitleText.text = "Chargement : $shortName…"
        loadingModelBanner.visibility = View.VISIBLE

        modelLoadJob = lifecycleScope.launch {
            val res = llmEngine.loadOrReloadModel(settings)
            loadingModelBanner.visibility = View.GONE
            res.onSuccess { loadedName ->
                modelSubtitleText.text = "✅ $loadedName (${settings.backend})"
                Toast.makeText(this@MainActivity, "Modèle $loadedName prêt !", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                modelSubtitleText.text = "⚠️ Modèle non chargé ($shortName) — voir ⚙️"
                Toast.makeText(
                    this@MainActivity,
                    err.localizedMessage ?: "Impossible de charger le fichier .task",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun refreshConversationView() {
        chatTitleText.text = currentConversation.title
        updateSubtitleText()
        messageAdapter = MessageAdapter(currentConversation.messages)
        messagesRecyclerView.adapter = messageAdapter
        updateEmptyState()
        if (currentConversation.messages.isNotEmpty()) {
            messagesRecyclerView.scrollToPosition(currentConversation.messages.size - 1)
        }
    }

    private fun updateSubtitleText() {
        val normalized = llmEngine.normalizePath(settings.modelPath)
        if (normalized.isEmpty()) {
            modelSubtitleText.text = getString(R.string.no_model_subtitle)
        } else {
            val shortName = File(normalized).name
            if (llmEngine.isModelReady(settings)) {
                modelSubtitleText.text = "✅ $shortName (${settings.backend})"
            } else {
                modelSubtitleText.text = "$shortName (appuyez sur ⚙️ pour vérifier)"
            }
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

        if (settings.modelPath.isBlank()) {
            Toast.makeText(
                this,
                "Veuillez d'abord indiquer le chemin de votre fichier .task.",
                Toast.LENGTH_LONG
            ).show()
            showSettingsDialog()
            return
        }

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
        val convId = currentConversation.id

        generationJob = lifecycleScope.launch {
            if (!llmEngine.isModelReady(settings)) {
                loadingModelBanner.visibility = View.VISIBLE
            }
            val result = llmEngine.generateStreamingReply(
                settings = settings,
                conversationId = convId,
                historyIncludingLatestUser = historySnapshot,
                onPartialToken = { chunk ->
                    runOnUiThread {
                        loadingModelBanner.visibility = View.GONE
                        assistantMsg.content += chunk
                        messageAdapter.notifyItemChanged(assistantIndex)
                        messagesRecyclerView.scrollToPosition(assistantIndex)
                    }
                }
            )
            loadingModelBanner.visibility = View.GONE
            updateSubtitleText()

            result.onFailure { err ->
                if (assistantMsg.content.isBlank()) {
                    val detail = err.localizedMessage ?: "Erreur d'exécution MediaPipe"
                    assistantMsg.content =
                        "⚠️ Impossible d'exécuter le modèle .task.\n" +
                        "$detail\n\n" +
                        "Vérifiez le chemin du fichier .task et l'accélération (Auto / GPU / CPU) via l'icône ⚙️."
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
        val pathInput = dialogView.findViewById<EditText>(R.id.modelPathInput)
        val browseBtn = dialogView.findViewById<MaterialButton>(R.id.browseTaskButton)
        val grantStorageBtn = dialogView.findViewById<MaterialButton>(R.id.grantStorageButton)
        val backendGroup = dialogView.findViewById<RadioGroup>(R.id.backendRadioGroup)
        val maxTokensInput = dialogView.findViewById<EditText>(R.id.maxTokensInput)
        val tempInput = dialogView.findViewById<EditText>(R.id.temperatureInput)
        val sysInput = dialogView.findViewById<EditText>(R.id.systemPromptInput)
        val ttsSwitch = dialogView.findViewById<MaterialSwitch>(R.id.ttsSwitch)

        activeDialogPathInput = pathInput

        val defaultSuggestedPath = if (settings.modelPath.isNotBlank()) {
            settings.modelPath
        } else {
            "/storage/emulated/0/Download/"
        }
        pathInput.setText(defaultSuggestedPath)
        pathInput.setSelection(pathInput.text.length)

        when (settings.backend) {
            "GPU" -> backendGroup.check(R.id.radioBackendGpu)
            "CPU" -> backendGroup.check(R.id.radioBackendCpu)
            else -> backendGroup.check(R.id.radioBackendAuto)
        }

        maxTokensInput.setText(settings.maxTokens.toString())
        tempInput.setText(settings.temperature.toString())
        sysInput.setText(settings.systemPrompt)
        ttsSwitch.isChecked = settings.speakResponses

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            grantStorageBtn.visibility = View.VISIBLE
            grantStorageBtn.setOnClickListener {
                try {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } catch (_: Exception) {
                    val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    startActivity(fallback)
                }
            }
        } else {
            grantStorageBtn.visibility = View.GONE
        }

        browseBtn.setOnClickListener {
            pickTaskFileLauncher.launch(arrayOf("*/*"))
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setView(dialogView)
            .setPositiveButton(R.string.save_and_load_btn) { _, _ ->
                val selectedBackend = when (backendGroup.checkedRadioButtonId) {
                    R.id.radioBackendGpu -> "GPU"
                    R.id.radioBackendCpu -> "CPU"
                    else -> "AUTO"
                }
                val parsedTokens = maxTokensInput.text.toString().trim().toIntOrNull() ?: 1024
                val parsedTemp = tempInput.text.toString().trim().replace(',', '.').toFloatOrNull() ?: 0.7f

                settings = LlmSettings(
                    modelPath = pathInput.text.toString().trim(),
                    backend = selectedBackend,
                    maxTokens = parsedTokens.coerceIn(128, 8192),
                    temperature = parsedTemp.coerceIn(0.0f, 2.0f),
                    systemPrompt = sysInput.text.toString().trim(),
                    speakResponses = ttsSwitch.isChecked
                )
                storage.saveSettings(settings)
                triggerModelLoadInBackground()
            }
            .setNegativeButton(R.string.cancel_btn, null)
            .create()

        dialog.setOnDismissListener {
            if (activeDialogPathInput === pathInput) {
                activeDialogPathInput = null
            }
        }
        dialog.show()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale.getDefault())
            ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    override fun onDestroy() {
        generationJob?.cancel()
        modelLoadJob?.cancel()
        voiceHelper.release()
        llmEngine.release()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
