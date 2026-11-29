package com.perso.localllm.vocal

data class ChatMessage(
    val id: String,
    val role: String,
    var content: String,
    val timestamp: Long = System.currentTimeMillis()
)

data class Conversation(
    val id: String,
    var title: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val messages: MutableList<ChatMessage> = mutableListOf()
)

data class LlmSettings(
    val modelPath: String = "",
    val backend: String = "AUTO", // "AUTO", "GPU", "CPU"
    val maxTokens: Int = 1024,
    val temperature: Float = 0.7f,
    val systemPrompt: String = "Tu es un assistant IA utile, clair et précis. Réponds en français.",
    val speakResponses: Boolean = false
)
