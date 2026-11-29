package com.example.localollama

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

data class ChatMessage(
    val id: Long = System.nanoTime(),
    val content: String,
    val isUser: Boolean,
    val stats: String? = null
)

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val installedModels: List<File> = emptyList(),
    val activeModel: File? = null,
    val isBusy: Boolean = true,
    val statusText: String = "Initialisation...",
    val isGenerating: Boolean = false,
    val systemPrompt: String = "Tu es un assistant IA local fonctionnant 100% hors-ligne sur Android. Réponds de façon claire, concise et en français.",
    val temperature: Float = 0.7f,
    val topK: Int = 40,
    val error: String? = null
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val engine = LocalLlmEngine(application.applicationContext)
    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var isFirstTurnInSession = true

    init {
        initializeOfflineModels()
    }

    private fun initializeOfflineModels() {
        viewModelScope.launch {
            try {
                engine.extractBundledAssetsIfNeeded { msg ->
                    _uiState.update { it.copy(statusText = msg) }
                }
                val models = engine.listInstalledModels()
                _uiState.update { it.copy(installedModels = models) }

                if (models.isNotEmpty()) {
                    selectModel(models.first())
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

    fun selectModel(modelFile: File) {
        viewModelScope.launch {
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
                isFirstTurnInSession = true
                _uiState.update {
                    it.copy(
                        activeModel = modelFile,
                        messages = emptyList(),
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

    fun importModel(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusText = "Copie du modèle (0%)...", error = null) }
            try {
                val importedFile = engine.importModelFromUri(uri) { percent ->
                    _uiState.update { it.copy(statusText = "Copie du modèle ($percent%)...") }
                }
                val updatedList = engine.listInstalledModels()
                _uiState.update { it.copy(installedModels = updatedList) }
                selectModel(importedFile)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isBusy = false, error = "Erreur d'import : ${e.localizedMessage}")
                }
            }
        }
    }

    fun deleteModel(file: File) {
        if (_uiState.value.activeModel == file) {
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
            selectModel(remaining.first())
        }
    }

    fun sendMessage(userInput: String) {
        val cleanInput = userInput.trim()
        val state = _uiState.value
        if (cleanInput.isEmpty() || state.isBusy || state.isGenerating || state.activeModel == null) return

        val promptForEngine = if (isFirstTurnInSession && state.systemPrompt.isNotBlank()) {
            "Instructions système : ${state.systemPrompt}\n\nUtilisateur : $cleanInput"
        } else {
            cleanInput
        }
        isFirstTurnInSession = false

        val userMsg = ChatMessage(content = cleanInput, isUser = true)
        val assistantMsgId = System.nanoTime()
        val placeholderAiMsg = ChatMessage(id = assistantMsgId, content = "", isUser = false)

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg + placeholderAiMsg,
                isGenerating = true,
                error = null
            )
        }

        viewModelScope.launch {
            val startTimeMs = System.currentTimeMillis()
            var chunkCount = 0
            val builder = StringBuilder()

            engine.generateStream(promptForEngine)
                .catch { e ->
                    _uiState.update {
                        it.copy(
                            isGenerating = false,
                            error = "Limite de contexte atteinte ou erreur moteur : ${e.localizedMessage}"
                        )
                    }
                }
                .collect { chunk ->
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
            val statsLabel = String.format(Locale.US, "⚡ %.1f tok/s • %.1fs", tokPerSec, elapsedSec)

            _uiState.update { current ->
                val updatedMessages = current.messages.map { msg ->
                    if (msg.id == assistantMsgId) msg.copy(stats = statsLabel) else msg
                }
                current.copy(messages = updatedMessages, isGenerating = false)
            }
        }
    }

    fun resetChat() {
        viewModelScope.launch {
            val state = _uiState.value
            if (state.activeModel == null || state.isGenerating) return@launch
            engine.resetSession(state.temperature, state.topK)
            isFirstTurnInSession = true
            _uiState.update { it.copy(messages = emptyList(), error = null) }
        }
    }

    fun updateParameters(systemPrompt: String, temperature: Float, topK: Int) {
        _uiState.update {
            it.copy(systemPrompt = systemPrompt, temperature = temperature, topK = topK)
        }
        resetChat()
    }

    override fun onCleared() {
        super.onCleared()
        engine.close()
    }
}
