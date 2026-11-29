package com.example.localollama

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val engine = LocalLlmEngine(application.applicationContext)
    private val historyDb = ChatHistoryDatabase(application.applicationContext)
    private val attachmentProcessor = AttachmentProcessor(application.applicationContext)

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var generationJob: Job? = null
    private var sessionConversationId: String? = null

    init {
        initializeApp()
    }

    private fun initializeApp() {
        viewModelScope.launch {
            try {
                // 1. Charger l'historique des conversations locales
                var conversations = historyDb.listConversations()
                val activeConv = if (conversations.isEmpty()) {
                    val created = historyDb.createConversation("Nouvelle discussion")
                    conversations = listOf(created)
                    created
                } else {
                    conversations.first()
                }
                val initialMessages = historyDb.getMessages(activeConv.id)

                _uiState.update {
                    it.copy(
                        conversations = conversations,
                        currentConversationId = activeConv.id,
                        messages = initialMessages
                    )
                }

                // 2. Extraire et charger le modèle LLM hors-ligne
                engine.extractBundledAssetsIfNeeded { msg ->
                    _uiState.update { it.copy(statusText = msg) }
                }
                val models = engine.listInstalledModels()
                _uiState.update { it.copy(installedModels = models) }

                if (models.isNotEmpty()) {
                    selectModel(models.first(), clearMessages = false)
                } else {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            statusText = "Aucun modèle détecté"
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isBusy = false, error = "Erreur d'initialisation : ${e.localizedMessage}")
                }
            }
        }
    }

    fun selectModel(modelFile: File, clearMessages: Boolean = false) {
        viewModelScope.launch {
            stopGeneration()
            _uiState.update {
                it.copy(
                    isBusy = true,
                    statusText = "Chargement de ${modelFile.name}...",
                    error = null
                )
            }
            try {
                val state = _uiState.value
                engine.loadModel(modelFile, state.temperature, state.topK)
                // Forcer la réhydratation de l'historique au prochain message
                sessionConversationId = null
                _uiState.update {
                    it.copy(
                        activeModel = modelFile,
                        messages = if (clearMessages) emptyList() else it.messages,
                        isBusy = false,
                        statusText = "Hors-ligne • Prêt"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusText = "Échec du chargement",
                        error = "Impossible de charger ${modelFile.name} : ${e.localizedMessage}"
                    )
                }
            }
        }
    }

    fun createNewConversation() {
        viewModelScope.launch {
            stopGeneration()
            val current = _uiState.value
            // Si la conversation actuelle est déjà vide, inutile d'en recréer une autre
            if (current.messages.isEmpty() && current.currentConversationId != null) {
                _uiState.update { it.copy(error = null, pendingAttachment = null) }
                return@launch
            }
            val newConv = historyDb.createConversation("Nouvelle discussion")
            sessionConversationId = null
            if (current.activeModel != null) {
                engine.resetSession(current.temperature, current.topK)
            }
            _uiState.update {
                it.copy(
                    conversations = historyDb.listConversations(),
                    currentConversationId = newConv.id,
                    messages = emptyList(),
                    pendingAttachment = null,
                    error = null
                )
            }
        }
    }

    fun selectConversation(conversationId: String) {
        if (_uiState.value.currentConversationId == conversationId) return
        viewModelScope.launch {
            stopGeneration()
            val msgs = historyDb.getMessages(conversationId)
            sessionConversationId = null
            _uiState.update {
                it.copy(
                    currentConversationId = conversationId,
                    messages = msgs,
                    pendingAttachment = null,
                    error = null
                )
            }
        }
    }

    fun renameConversation(conversationId: String, newTitle: String) {
        historyDb.renameConversation(conversationId, newTitle)
        _uiState.update {
            it.copy(conversations = historyDb.listConversations())
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            if (_uiState.value.currentConversationId == conversationId) {
                stopGeneration()
                sessionConversationId = null
            }
            historyDb.deleteConversation(conversationId)
            var remaining = historyDb.listConversations()
            if (remaining.isEmpty()) {
                val fresh = historyDb.createConversation("Nouvelle discussion")
                remaining = listOf(fresh)
            }
            val nextId = if (_uiState.value.currentConversationId == conversationId) {
                remaining.first().id
            } else {
                _uiState.value.currentConversationId ?: remaining.first().id
            }
            _uiState.update {
                it.copy(
                    conversations = remaining,
                    currentConversationId = nextId,
                    messages = historyDb.getMessages(nextId),
                    error = null
                )
            }
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            stopGeneration()
            historyDb.clearAllConversations()
            val fresh = historyDb.createConversation("Nouvelle discussion")
            sessionConversationId = null
            val state = _uiState.value
            if (state.activeModel != null) {
                engine.resetSession(state.temperature, state.topK)
            }
            _uiState.update {
                it.copy(
                    conversations = listOf(fresh),
                    currentConversationId = fresh.id,
                    messages = emptyList(),
                    pendingAttachment = null,
                    error = null
                )
            }
        }
    }

    fun attachFile(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessingAttachment = true, error = null) }
            try {
                val processed = attachmentProcessor.processUri(uri)
                _uiState.update {
                    it.copy(
                        isProcessingAttachment = false,
                        pendingAttachment = processed
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isProcessingAttachment = false,
                        error = "Impossible d'analyser la pièce jointe : ${e.localizedMessage}"
                    )
                }
            }
        }
    }

    fun clearPendingAttachment() {
        val pending = _uiState.value.pendingAttachment
        if (pending?.localPreviewPath != null) {
            runCatching { File(pending.localPreviewPath).delete() }
        }
        _uiState.update { it.copy(pendingAttachment = null) }
    }

    fun importModel(uri: Uri) {
        viewModelScope.launch {
            stopGeneration()
            _uiState.update { it.copy(isBusy = true, statusText = "Copie du modèle (0%)...", error = null) }
            try {
                val importedFile = engine.importModelFromUri(uri) { percent ->
                    _uiState.update { it.copy(statusText = "Copie du modèle ($percent%)...") }
                }
                val updatedList = engine.listInstalledModels()
                _uiState.update { it.copy(installedModels = updatedList) }
                selectModel(importedFile, clearMessages = false)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isBusy = false, error = "Erreur d'import : ${e.localizedMessage}")
                }
            }
        }
    }

    fun deleteModel(file: File) {
        if (_uiState.value.activeModel == file) {
            stopGeneration()
            engine.close()
        }
        engine.deleteModel(file)
        val remaining = engine.listInstalledModels()
        _uiState.update {
            it.copy(
                installedModels = remaining,
                activeModel = if (it.activeModel == file) null else it.activeModel,
                statusText = if (remaining.isEmpty()) "Aucun modèle détecté" else it.statusText
            )
        }
        if (_uiState.value.activeModel == null && remaining.isNotEmpty()) {
            selectModel(remaining.first(), clearMessages = false)
        }
    }

    /**
     * Interrompt immédiatement la génération en cours (Bouton Stop).
     */
    fun stopGeneration() {
        if (!_uiState.value.isGenerating && generationJob == null) return
        engine.cancelGeneration()
        generationJob?.cancel()
        generationJob = null
        _uiState.update { it.copy(isGenerating = false) }
    }

    fun sendMessage(rawUserInput: String) {
        val state = _uiState.value
        val attachment = state.pendingAttachment
        val cleanInput = rawUserInput.trim().ifEmpty {
            when (attachment?.type) {
                AttachmentType.IMAGE -> "Analyse cette image en détail et réponds en français."
                AttachmentType.DOCUMENT -> "Analyse et résume les points clés de ce document en français."
                null -> ""
            }
        }

        if (cleanInput.isEmpty() || state.isBusy || state.isGenerating || state.activeModel == null) return

        val convId = state.currentConversationId ?: historyDb.createConversation("Nouvelle discussion").id
        val previousMessages = state.messages

        // Générer automatiquement un titre pertinent au 1er message de la discussion
        if (previousMessages.isEmpty()) {
            val baseTitle = if (rawUserInput.isNotBlank()) {
                rawUserInput.trim()
            } else {
                attachment?.name ?: cleanInput
            }
            val shortTitle = if (baseTitle.length > 38) baseTitle.take(38) + "…" else baseTitle
            historyDb.renameConversation(convId, shortTitle)
        }

        val userMsgTemp = ChatMessage(
            conversationId = convId,
            content = cleanInput,
            isUser = true,
            attachmentName = attachment?.name,
            attachmentType = attachment?.type,
            attachmentPreviewPath = attachment?.localPreviewPath,
            extractedContext = attachment?.extractedContext
        )
        val userDbId = historyDb.insertMessage(convId, userMsgTemp)
        val savedUserMsg = userMsgTemp.copy(id = userDbId, dbId = userDbId)

        val aiPlaceholderTemp = ChatMessage(
            conversationId = convId,
            content = "",
            isUser = false
        )
        val aiDbId = historyDb.insertMessage(convId, aiPlaceholderTemp)
        val assistantMsgId = aiDbId
        val savedAiPlaceholder = aiPlaceholderTemp.copy(id = assistantMsgId, dbId = aiDbId)

        _uiState.update {
            it.copy(
                currentConversationId = convId,
                conversations = historyDb.listConversations(),
                messages = it.messages + savedUserMsg + savedAiPlaceholder,
                pendingAttachment = null,
                isGenerating = true,
                error = null
            )
        }

        generationJob = viewModelScope.launch {
            val startTimeMs = System.currentTimeMillis()
            var chunkCount = 0
            val builder = StringBuilder()

            try {
                val currentTurnBlock = buildTurnInput(cleanInput, attachment?.extractedContext)
                val mustHydrate = sessionConversationId != convId ||
                        engine.needsHydrationOrRebuild(currentTurnBlock.length)

                val promptForEngine = if (mustHydrate) {
                    engine.resetSession(state.temperature, state.topK)
                    sessionConversationId = convId
                    buildHydratedPrompt(
                        systemPrompt = state.systemPrompt,
                        history = previousMessages,
                        currentTurn = currentTurnBlock
                    )
                } else {
                    currentTurnBlock
                }

                engine.generateStream(promptForEngine).collect { chunk ->
                    chunkCount++
                    builder.append(chunk)
                    val currentText = builder.toString()
                    _uiState.update { current ->
                        val updatedMessages = current.messages.map { msg ->
                            if (msg.id == assistantMsgId) msg.copy(content = currentText) else msg
                        }
                        current.copy(messages = updatedMessages)
                    }
                }

                val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.1)
                val tokPerSec = chunkCount / elapsedSec
                val finalContent = builder.toString().ifBlank { "(Aucune réponse générée)" }
                val statsLabel = String.format(Locale.US, "⚡ %.1f tok/s • %.1fs", tokPerSec, elapsedSec)

                historyDb.updateMessageContentAndStats(aiDbId, finalContent, statsLabel)

                _uiState.update { current ->
                    val updatedMessages = current.messages.map { msg ->
                        if (msg.id == assistantMsgId) {
                            msg.copy(content = finalContent, stats = statsLabel)
                        } else {
                            msg
                        }
                    }
                    current.copy(
                        messages = updatedMessages,
                        conversations = historyDb.listConversations(),
                        isGenerating = false
                    )
                }
            } catch (ce: CancellationException) {
                val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.1)
                val partialContent = builder.toString().ifBlank { "⏹ Génération interrompue." }
                val statsLabel = String.format(Locale.US, "⏹ Arrêté • %.1fs", elapsedSec)

                withContext(NonCancellable) {
                    historyDb.updateMessageContentAndStats(aiDbId, partialContent, statsLabel)
                    sessionConversationId = null
                    _uiState.update { current ->
                        val updatedMessages = current.messages.map { msg ->
                            if (msg.id == assistantMsgId) {
                                msg.copy(content = partialContent, stats = statsLabel)
                            } else {
                                msg
                            }
                        }
                        current.copy(
                            messages = updatedMessages,
                            conversations = historyDb.listConversations(),
                            isGenerating = false
                        )
                    }
                }
                throw ce
            } catch (e: Exception) {
                sessionConversationId = null
                val partial = builder.toString()
                val fallbackContent = partial.ifBlank { "⚠️ Erreur lors de la génération." }
                historyDb.updateMessageContentAndStats(aiDbId, fallbackContent, "⚠️ Interrompu")

                _uiState.update { current ->
                    val updatedMessages = current.messages.map { msg ->
                        if (msg.id == assistantMsgId) msg.copy(content = fallbackContent, stats = "⚠️ Erreur") else msg
                    }
                    current.copy(
                        messages = updatedMessages,
                        isGenerating = false,
                        error = "Erreur moteur LLM (contexte plein ou mémoire) : ${e.localizedMessage}"
                    )
                }
            } finally {
                generationJob = null
            }
        }
    }

    private fun buildTurnInput(userText: String, attachmentContext: String?): String {
        return if (!attachmentContext.isNullOrBlank()) {
            "$attachmentContext

Question de l'utilisateur : $userText"
        } else {
            userText
        }
    }

    private fun buildHydratedPrompt(
        systemPrompt: String,
        history: List<ChatMessage>,
        currentTurn: String
    ): String {
        val sb = StringBuilder()
        if (systemPrompt.isNotBlank()) {
            sb.append("Instructions système : ").append(systemPrompt.trim()).append("

")
        }

        // Garder une fenêtre glissante des échanges précédents (~1800 caractères max)
        if (history.isNotEmpty()) {
            val recentTurns = mutableListOf<String>()
            var usedChars = 0
            for (msg in history.asReversed()) {
                if (msg.content.isBlank()) continue
                val role = if (msg.isUser) "Utilisateur" else "Assistant"
                val extra = if (msg.isUser && !msg.extractedContext.isNullOrBlank()) {
                    "${msg.extractedContext.take(700)}
"
                } else {
                    ""
                }
                val entry = "$role : $extra${msg.content.take(700)}"
                if (usedChars + entry.length > 1800) break
                recentTurns.add(entry)
                usedChars += entry.length
            }
            if (recentTurns.isNotEmpty()) {
                sb.append("Historique récent de la conversation :
")
                for (turn in recentTurns.asReversed()) {
                    sb.append(turn).append("
")
                }
                sb.append("
")
            }
        }

        sb.append("Utilisateur : ").append(currentTurn)
        return sb.toString()
    }

    fun updateParameters(systemPrompt: String, temperature: Float, topK: Int) {
        viewModelScope.launch {
            stopGeneration()
            sessionConversationId = null
            _uiState.update {
                it.copy(systemPrompt = systemPrompt, temperature = temperature, topK = topK)
            }
            if (_uiState.value.activeModel != null) {
                engine.resetSession(temperature, topK)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        engine.close()
        historyDb.close()
    }
}
