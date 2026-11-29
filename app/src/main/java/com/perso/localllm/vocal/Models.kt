package com.perso.localllm.vocal

data class ChatMessage(
    val id: String,
    val role: String, // "user" ou "assistant"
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
    val serverUrl: String = "http://127.0.0.1:11434",
    val modelName: String = "llama3.2",
    val systemPrompt: String = "Tu es un assistant IA local utile, clair et précis. Réponds en français.",
    val speakResponses: Boolean = false
)
