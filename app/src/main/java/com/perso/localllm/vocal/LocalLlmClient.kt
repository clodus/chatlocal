package com.perso.localllm.vocal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

object LocalLlmClient {

    suspend fun fetchAvailableModels(rawBaseUrl: String): Result<List<String>> = withContext(Dispatchers.IO) {
        val baseUrl = rawBaseUrl.trim().trimEnd('/')
        try {
            // 1. Essai format Ollama (/api/tags)
            val ollamaUrl = URL("$baseUrl/api/tags")
            val conn = (ollamaUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
            }
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val modelsArr = json.optJSONArray("models") ?: JSONArray()
                val names = mutableListOf<String>()
                for (i in 0 until modelsArr.length()) {
                    val name = modelsArr.getJSONObject(i).optString("name")
                    if (name.isNotBlank()) names.add(name)
                }
                conn.disconnect()
                return@withContext Result.success(names)
            }
            conn.disconnect()

            // 2. Fallback format OpenAI local (/v1/models)
            val v1Base = if (baseUrl.endsWith("/v1")) baseUrl else "$baseUrl/v1"
            val openAiUrl = URL("$v1Base/models")
            val conn2 = (openAiUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
            }
            if (conn2.responseCode in 200..299) {
                val body = conn2.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val dataArr = json.optJSONArray("data") ?: JSONArray()
                val ids = mutableListOf<String>()
                for (i in 0 until dataArr.length()) {
                    val id = dataArr.getJSONObject(i).optString("id")
                    if (id.isNotBlank()) ids.add(id)
                }
                conn2.disconnect()
                return@withContext Result.success(ids)
            }
            conn2.disconnect()
            Result.failure(Exception("Code HTTP ${conn2.responseCode}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun streamChat(
        settings: LlmSettings,
        history: List<ChatMessage>,
        onToken: suspend (String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val baseUrl = settings.serverUrl.trim().trimEnd('/')
        try {
            val messagesJson = JSONArray()
            if (settings.systemPrompt.isNotBlank()) {
                messagesJson.put(
                    JSONObject()
                        .put("role", "system")
                        .put("content", settings.systemPrompt)
                )
            }
            for (msg in history) {
                if (msg.content.isNotBlank()) {
                    messagesJson.put(
                        JSONObject()
                            .put("role", msg.role)
                            .put("content", msg.content)
                    )
                }
            }

            // Si l'URL pointe explicitement vers /v1, utiliser le protocole OpenAI SSE
            if (baseUrl.endsWith("/v1")) {
                return@withContext streamOpenAiCompatible("$baseUrl/chat/completions", settings.modelName, messagesJson, onToken)
            }

            // Protocole natif Ollama (/api/chat)
            val payload = JSONObject()
                .put("model", settings.modelName)
                .put("stream", true)
                .put("messages", messagesJson)

            val conn = (URL("$baseUrl/api/chat").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connectTimeout = 10000
                readTimeout = 120000
                doOutput = true
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = conn.responseCode
            if (code == 404) {
                conn.disconnect()
                return@withContext streamOpenAiCompatible("$baseUrl/v1/chat/completions", settings.modelName, messagesJson, onToken)
            }

            if (code !in 200..299) {
                val errText = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
                conn.disconnect()
                return@withContext Result.failure(Exception("Erreur serveur ($code) : $errText"))
            }

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    coroutineContext.ensureActive()
                    val trimmed = line?.trim().orEmpty()
                    if (trimmed.isEmpty()) continue
                    val chunk = JSONObject(trimmed)
                    val token = chunk.optJSONObject("message")?.optString("content").orEmpty()
                    if (token.isNotEmpty()) {
                        onToken(token)
                    }
                    if (chunk.optBoolean("done", false)) break
                }
            }
            conn.disconnect()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun streamOpenAiCompatible(
        endpointUrl: String,
        modelName: String,
        messagesJson: JSONArray,
        onToken: suspend (String) -> Unit
    ): Result<Unit> {
        val payload = JSONObject()
            .put("model", modelName)
            .put("stream", true)
            .put("messages", messagesJson)

        val conn = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            connectTimeout = 10000
            readTimeout = 120000
            doOutput = true
        }

        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
            writer.write(payload.toString())
            writer.flush()
        }

        val code = conn.responseCode
        if (code !in 200..299) {
            val errText = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
            conn.disconnect()
            return Result.failure(Exception("Erreur serveur ($code) : $errText"))
        }

        BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                coroutineContext.ensureActive()
                val raw = line?.trim().orEmpty()
                if (raw.isEmpty()) continue
                if (raw.startsWith("data:")) {
                    val dataPart = raw.removePrefix("data:").trim()
                    if (dataPart == "[DONE]") break
                    val json = JSONObject(dataPart)
                    val choices = json.optJSONArray("choices")
                    if (choices != null && choices.length() > 0) {
                        val first = choices.getJSONObject(0)
                        val delta = first.optJSONObject("delta")?.optString("content")
                            ?: first.optJSONObject("message")?.optString("content")
                            ?: ""
                        if (delta.isNotEmpty()) {
                            onToken(delta)
                        }
                    }
                } else if (raw.startsWith("{")) {
                    val json = JSONObject(raw)
                    val choices = json.optJSONArray("choices")
                    if (choices != null && choices.length() > 0) {
                        val content = choices.getJSONObject(0)
                            .optJSONObject("message")
                            ?.optString("content")
                            .orEmpty()
                        if (content.isNotEmpty()) onToken(content)
                    }
                }
            }
        }
        conn.disconnect()
        return Result.success(Unit)
    }
}
