package com.example.localollama

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executor

class LocalLlmEngine(private val context: Context) {

    private val modelsDir = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }
    private var llmInference: LlmInference? = null
    private var currentSession: LlmInferenceSession? = null

    private fun isSupportedModelFile(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".task") || lower.endsWith(".bin") || lower.endsWith(".litertlm")
    }

    fun listInstalledModels(): List<File> {
        return modelsDir.listFiles { file ->
            file.isFile && isSupportedModelFile(file.name)
        }?.sortedBy { it.name } ?: emptyList()
    }

    suspend fun extractBundledAssetsIfNeeded(onProgress: (String) -> Unit) = withContext(Dispatchers.IO) {
        val assetFiles = context.assets.list("models") ?: emptyArray()
        for (fileName in assetFiles) {
            if (!isSupportedModelFile(fileName)) continue
            val targetFile = File(modelsDir, fileName)
            if (targetFile.exists() && targetFile.length() > 0L) continue

            onProgress("Extraction hors-ligne de $fileName...")
            context.assets.open("models/$fileName").use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                    }
                }
            }
        }
    }

    suspend fun importModelFromUri(uri: Uri, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val rawName = resolveFileName(uri) ?: "model_${System.currentTimeMillis()}.task"
        val fileName = if (isSupportedModelFile(rawName)) rawName else "$rawName.task"
        val destFile = File(modelsDir, fileName)

        val totalSize = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(destFile).use { output ->
                val buffer = ByteArray(256 * 1024)
                var copied = 0L
                var bytesRead: Int
                while (input.read(buffer).also { bytesRead = it } != -1) {
                    output.write(buffer, 0, bytesRead)
                    copied += bytesRead
                    if (totalSize > 0) {
                        onProgress(((copied * 100) / totalSize).toInt())
                    }
                }
            }
        } ?: throw IllegalStateException("Impossible de lire le fichier sélectionné.")

        destFile
    }

    suspend fun loadModel(
        modelFile: File,
        temperature: Float = 0.7f,
        topK: Int = 40
    ) = withContext(Dispatchers.IO) {
        close()

        val options = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(modelFile.absolutePath)
            .setMaxTokens(2048)
            .build()

        val inference = LlmInference.createFromOptions(context, options)
        llmInference = inference
        createNewSessionInternal(inference, temperature, topK)
    }

    suspend fun resetSession(temperature: Float, topK: Int) = withContext(Dispatchers.IO) {
        val inference = llmInference ?: return@withContext
        currentSession?.close()
        createNewSessionInternal(inference, temperature, topK)
    }

    private fun createNewSessionInternal(inference: LlmInference, temperature: Float, topK: Int) {
        val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTemperature(temperature.coerceIn(0.05f, 1.5f))
            .setTopK(topK.coerceAtLeast(1))
            .setTopP(0.9f)
            .build()
        currentSession = LlmInferenceSession.createFromOptions(inference, sessionOptions)
    }

    fun generateStream(prompt: String): Flow<String> = callbackFlow {
        val session = currentSession ?: run {
            close(IllegalStateException("Aucun modèle n'est chargé."))
            return@callbackFlow
        }

        try {
            session.addQueryChunk(prompt)
            val future = session.generateResponseAsync { partialResult, done ->
                if (partialResult.isNotEmpty()) {
                    trySend(partialResult)
                }
                if (done) {
                    close()
                }
            }
            future.addListener(
                Runnable {
                    try {
                        future.get()
                        close()
                    } catch (e: Exception) {
                        close(e.cause ?: e)
                    }
                },
                Executor { it.run() }
            )
        } catch (e: Exception) {
            close(e)
        }

        awaitClose { }
    }.flowOn(Dispatchers.IO)

    fun deleteModel(file: File) {
        if (file.exists()) file.delete()
    }

    fun close() {
        currentSession?.close()
        currentSession = null
        llmInference?.close()
        llmInference = null
    }

    private fun resolveFileName(uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) {
                return cursor.getString(nameIndex)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
