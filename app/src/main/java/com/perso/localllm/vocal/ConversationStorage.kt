package com.perso.localllm.vocal

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class ConversationStorage(private val context: Context) {

    private val prefs = context.getSharedPreferences("localllm_prefs", Context.MODE_PRIVATE)
    private val historyFile = File(context.filesDir, "conversations_v2.json")

    fun loadSettings(): LlmSettings {
        return LlmSettings(
            serverUrl = prefs.getString("server_url", "http://127.0.0.1:11434") ?: "http://127.0.0.1:11434",
            modelName = prefs.getString("model_name", "llama3.2") ?: "llama3.2",
            systemPrompt = prefs.getString(
                "system_prompt",
                "Tu es un assistant IA local utile, clair et précis. Réponds en français."
            ) ?: "",
            speakResponses = prefs.getBoolean("speak_responses", false)
        )
    }

    fun saveSettings(settings: LlmSettings) {
        prefs.edit()
            .putString("server_url", settings.serverUrl.trim())
            .putString("model_name", settings.modelName.trim())
            .putString("system_prompt", settings.systemPrompt.trim())
            .putBoolean("speak_responses", settings.speakResponses)
            .apply()
    }

    fun loadConversations(): MutableList<Conversation> {
        if (!historyFile.exists()) {
            val initial = createBlankConversation()
            saveConversations(listOf(initial))
            return mutableListOf(initial)
        }
        return try {
            val raw = historyFile.readText(Charsets.UTF_8)
            val arr = JSONArray(raw)
            val result = mutableListOf<Conversation>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val msgsJson = obj.optJSONArray("messages") ?: JSONArray()
                val msgs = mutableListOf<ChatMessage>()
                for (j in 0 until msgsJson.length()) {
                    val m = msgsJson.getJSONObject(j)
                    msgs.add(
                        ChatMessage(
                            id = m.optString("id", UUID.randomUUID().toString()),
                            role = m.optString("role", "user"),
                            content = m.optString("content", ""),
                            timestamp = m.optLong("timestamp", System.currentTimeMillis())
                        )
                    )
                }
                result.add(
                    Conversation(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        title = obj.optString("title", "Nouvelle discussion"),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                        messages = msgs
                    )
                )
            }
            if (result.isEmpty()) mutableListOf(createBlankConversation()) else result
        } catch (_: Exception) {
            mutableListOf(createBlankConversation())
        }
    }

    fun saveConversations(conversations: List<Conversation>) {
        try {
            val arr = JSONArray()
            for (conv in conversations) {
                val msgsArr = JSONArray()
                for (msg in conv.messages) {
                    val mObj = JSONObject()
                        .put("id", msg.id)
                        .put("role", msg.role)
                        .put("content", msg.content)
                        .put("timestamp", msg.timestamp)
                    msgsArr.put(mObj)
                }
                val cObj = JSONObject()
                    .put("id", conv.id)
                    .put("title", conv.title)
                    .put("updatedAt", conv.updatedAt)
                    .put("messages", msgsArr)
                arr.put(cObj)
            }
            historyFile.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
            // Ignorer les erreurs d'ecriture disque transitoires
        }
    }

    fun createBlankConversation(): Conversation {
        return Conversation(
            id = UUID.randomUUID().toString(),
            title = "Nouvelle discussion",
            updatedAt = System.currentTimeMillis(),
            messages = mutableListOf()
        )
    }
}
