package com.example.localollama

import java.io.File

enum class AttachmentType {
    IMAGE,
    DOCUMENT
}

data class PendingAttachment(
    val name: String,
    val type: AttachmentType,
    val localPreviewPath: String? = null,
    val extractedContext: String,
    val summaryBadge: String
)

data class ChatConversation(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messageCount: Int = 0
)

data class ChatMessage(
    val id: Long = System.nanoTime(),
    val dbId: Long = 0L,
    val conversationId: String = "",
    val content: String,
    val isUser: Boolean,
    val stats: String? = null,
    val attachmentName: String? = null,
    val attachmentType: AttachmentType? = null,
    val attachmentPreviewPath: String? = null,
    val extractedContext: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

data class ChatUiState(
    val conversations: List<ChatConversation> = emptyList(),
    val currentConversationId: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val installedModels: List<File> = emptyList(),
    val activeModel: File? = null,
    val isBusy: Boolean = true,
    val statusText: String = "Initialisation...",
    val isGenerating: Boolean = false,
    val isProcessingAttachment: Boolean = false,
    val pendingAttachment: PendingAttachment? = null,
    val systemPrompt: String = "Tu es un assistant IA local fonctionnant 100% hors-ligne sur Android. Réponds de façon claire, structurée et en français.",
    val temperature: Float = 0.7f,
    val topK: Int = 40,
    val error: String? = null
)
