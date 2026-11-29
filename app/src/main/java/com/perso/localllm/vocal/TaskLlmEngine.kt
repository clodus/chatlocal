package com.perso.localllm.vocal

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.google.mediapipe.tasks.genai.llminference.ProgressListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume

class TaskLlmEngine(private val appContext: Context) {

    private val engineMutex = Mutex()
    private var llmInference: LlmInference? = null
    private var llmSession: LlmInferenceSession? = null

    private var loadedPath: String = ""
    private var loadedBackend: String = ""
    private var loadedMaxTokens: Int = -1
    private var loadedTemperature: Float = -1f
    private var sessionConversationId: String = ""
    private var sessionMessageCount: Int = 0

    fun isModelReady(settings: LlmSettings): Boolean {
        val normalized = normalizePath(settings.modelPath)
        return llmInference != null &&
            normalized.isNotEmpty() &&
            normalized == loadedPath &&
            settings.backend == loadedBackend &&
            settings.maxTokens == loadedMaxTokens
    }

    fun normalizePath(rawPath: String): String {
        val trimmed = rawPath.trim().removeSurrounding("\"")
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("/sdcard/") ->
                "/storage/emulated/0/" + trimmed.removePrefix("/sdcard/")
            trimmed.startsWith("sdcard/") ->
                "/storage/emulated/0/" + trimmed.removePrefix("sdcard/")
            trimmed.startsWith("Download/") || trimmed.startsWith("Téléchargements/") ->
                File(Environment.getExternalStorageDirectory(), trimmed).absolutePath
            !trimmed.startsWith("/") ->
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), trimmed).absolutePath
            else -> trimmed
        }
    }

    suspend fun loadOrReloadModel(settings: LlmSettings): Result<String> = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            val resolvedPath = normalizePath(settings.modelPath)
            if (resolvedPath.isEmpty()) {
                return@withLock Result.failure(
                    IllegalArgumentException("Aucun chemin de fichier .task n'est renseigné.")
                )
            }

            val modelFile = File(resolvedPath)
            if (!modelFile.exists()) {
                return@withLock Result.failure(
                    IllegalArgumentException("Fichier introuvable :\n$resolvedPath")
                )
            }
            if (!modelFile.canRead()) {
                return@withLock Result.failure(
                    SecurityException(
                        "Lecture bloquée par Android sur :\n$resolvedPath\n\n" +
                        "Ouvrez ⚙️ puis appuyez sur « Autoriser la lecture du dossier Download » " +
                        "ou sélectionnez le fichier avec « Parcourir mes fichiers (.task) »."
                    )
                )
            }

            closeInternal()

            return@withLock try {
                val inference = createInferenceWithFallback(resolvedPath, settings.maxTokens, settings.backend)
                val session = createNewSession(inference, settings.temperature)

                llmInference = inference
                llmSession = session
                loadedPath = resolvedPath
                loadedBackend = settings.backend
                loadedMaxTokens = settings.maxTokens
                loadedTemperature = settings.temperature
                sessionConversationId = ""
                sessionMessageCount = 0

                Result.success(modelFile.name)
            } catch (e: Throwable) {
                closeInternal()
                Result.failure(
                    Exception("Échec du chargement du modèle (${modelFile.name}) : ${e.localizedMessage ?: e.javaClass.simpleName}")
                )
            }
        }
    }

    private fun createInferenceWithFallback(
        path: String,
        maxTokens: Int,
        backendPref: String
    ): LlmInference {
        val builder = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(path)
            .setMaxTokens(maxTokens)

        when (backendPref) {
            "GPU" -> builder.setPreferredBackend(LlmInference.Backend.GPU)
            "CPU" -> builder.setPreferredBackend(LlmInference.Backend.CPU)
        }

        return try {
            LlmInference.createFromOptions(appContext, builder.build())
        } catch (firstErr: Throwable) {
            // Si le mode AUTO echoue sur le GPU OpenCL pour un modele CPU, tenter explicitement CPU
            if (backendPref == "AUTO") {
                val cpuOptions = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(path)
                    .setMaxTokens(maxTokens)
                    .setPreferredBackend(LlmInference.Backend.CPU)
                    .build()
                LlmInference.createFromOptions(appContext, cpuOptions)
            } else {
                throw firstErr
            }
        }
    }

    private fun createNewSession(inference: LlmInference, temperature: Float): LlmInferenceSession {
        val sessionOpts = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTopK(40)
            .setTopP(0.95f)
            .setTemperature(temperature)
            .build()
        return LlmInferenceSession.createFromOptions(inference, sessionOpts)
    }

    suspend fun generateStreamingReply(
        settings: LlmSettings,
        conversationId: String,
        historyIncludingLatestUser: List<ChatMessage>,
        onPartialToken: (String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isModelReady(settings)) {
            val loadRes = loadOrReloadModel(settings)
            if (loadRes.isFailure) {
                return@withContext Result.failure(
                    loadRes.exceptionOrNull() ?: Exception("Modèle .task non chargé")
                )
            }
        }

        engineMutex.withLock {
            val inference = llmInference
                ?: return@withLock Result.failure(Exception("Moteur LLM non initialisé."))

            try {
                val latestUserMsg = historyIncludingLatestUser.lastOrNull { it.role == "user" }?.content.orEmpty()
                if (latestUserMsg.isBlank()) {
                    return@withLock Result.failure(Exception("Message vide."))
                }

                val needFreshSession =
                    llmSession == null ||
                    loadedTemperature != settings.temperature ||
                    sessionConversationId != conversationId ||
                    historyIncludingLatestUser.size < sessionMessageCount

                if (needFreshSession) {
                    try {
                        llmSession?.close()
                    } catch (_: Throwable) {
                    }
                    llmSession = createNewSession(inference, settings.temperature)
                    loadedTemperature = settings.temperature
                    sessionConversationId = conversationId

                    val fullPrompt = buildConversationPrompt(
                        systemPrompt = settings.systemPrompt,
                        messages = historyIncludingLatestUser
                    )
                    llmSession?.addQueryChunk(fullPrompt)
                } else {
                    llmSession?.addQueryChunk(latestUserMsg)
                }

                val activeSession = llmSession
                    ?: return@withLock Result.failure(Exception("Session LLM indisponible."))

                val genResult = suspendCancellableCoroutine<Result<Unit>> { cont ->
                    var completed = false
                    try {
                        val future = activeSession.generateResponseAsync(
                            ProgressListener<String> { partialResult, done ->
                                if (!partialResult.isNullOrEmpty() && cont.isActive) {
                                    onPartialToken(partialResult)
                                }
                                if (done && !completed) {
                                    completed = true
                                    if (cont.isActive) {
                                        cont.resume(Result.success(Unit))
                                    }
                                }
                            }
                        )
                        cont.invokeOnCancellation {
                            try {
                                future.cancel(true)
                            } catch (_: Throwable) {
                            }
                            // Recreer une session propre apres une annulation en cours de flux
                            sessionConversationId = ""
                        }
                    } catch (err: Throwable) {
                        if (!completed && cont.isActive) {
                            completed = true
                            cont.resume(Result.failure(err))
                        }
                    }
                }

                if (genResult.isSuccess) {
                    // +1 pour le message user et +1 pour la reponse assistant
                    sessionMessageCount = historyIncludingLatestUser.size + 1
                }
                genResult
            } catch (e: Throwable) {
                sessionConversationId = ""
                Result.failure(e)
            }
        }
    }

    private fun buildConversationPrompt(
        systemPrompt: String,
        messages: List<ChatMessage>
    ): String {
        val sb = StringBuilder()
        if (systemPrompt.isNotBlank()) {
            sb.append("Instructions : ").append(systemPrompt.trim()).append("\n\n")
        }
        val recent = if (messages.size > 12) messages.takeLast(12) else messages
        for (i in 0 until recent.size - 1) {
            val m = recent[i]
            if (m.content.isBlank()) continue
            val speaker = if (m.role == "user") "Utilisateur" else "Assistant"
            sb.append(speaker).append(" : ").append(m.content.trim()).append("\n")
        }
        val lastMsg = recent.last()
        if (recent.size > 1) {
            sb.append("Utilisateur : ").append(lastMsg.content.trim())
        } else {
            sb.append(lastMsg.content.trim())
        }
        return sb.toString()
    }

    suspend fun resolveOrImportPickedUri(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        try {
            // 1. Tenter de resoudre directement le chemin reel sur le stockage interne (/storage/emulated/0/...)
            val directPath = tryResolveDirectFilePath(uri)
            if (directPath != null) {
                val f = File(directPath)
                if (f.exists() && f.canRead()) {
                    return@withContext Result.success(f.absolutePath)
                }
            }

            // 2. Sinon, copier le fichier .task dans le stockage interne prive de l'application (toujours lisible sans permission externe)
            val fileName = queryDisplayName(uri) ?: "modele_local.task"
            val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val modelsDir = File(appContext.filesDir, "models")
            if (!modelsDir.exists()) modelsDir.mkdirs()

            // Nettoyer les anciens modeles importes pour ne pas saturer l'espace interne
            modelsDir.listFiles()?.forEach { existing ->
                if (existing.name != safeName) {
                    existing.delete()
                }
            }

            val destFile = File(modelsDir, safeName)
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            } ?: return@withContext Result.failure(Exception("Impossible de lire le fichier sélectionné."))

            Result.success(destFile.absolutePath)
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    private fun tryResolveDirectFilePath(uri: Uri): String? {
        return try {
            if (DocumentsContract.isDocumentUri(appContext, uri)) {
                val docId = DocumentsContract.getDocumentId(uri)
                if (docId.startsWith("raw:")) {
                    return docId.removePrefix("raw:")
                }
                val parts = docId.split(":")
                if (parts.size == 2 && parts[0].equals("primary", ignoreCase = true)) {
                    return File(Environment.getExternalStorageDirectory(), parts[1]).absolutePath
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        } catch (_: Throwable) {
            null
        }
    }

    private fun closeInternal() {
        try {
            llmSession?.close()
        } catch (_: Throwable) {
        }
        llmSession = null

        try {
            llmInference?.close()
        } catch (_: Throwable) {
        }
        llmInference = null
        loadedPath = ""
        sessionConversationId = ""
        sessionMessageCount = 0
    }

    fun release() {
        closeInternal()
    }
}
