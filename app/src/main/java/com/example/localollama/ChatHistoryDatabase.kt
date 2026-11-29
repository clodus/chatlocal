package com.example.localollama

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.util.UUID

class ChatHistoryDatabase(context: Context) :
    SQLiteOpenHelper(context, "local_ollama_history.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE conversations (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                conversation_id TEXT NOT NULL,
                content TEXT NOT NULL,
                is_user INTEGER NOT NULL,
                stats TEXT,
                attachment_name TEXT,
                attachment_type TEXT,
                attachment_preview_path TEXT,
                extracted_context TEXT,
                created_at INTEGER NOT NULL,
                FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_messages_conv ON messages(conversation_id, id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS messages")
        db.execSQL("DROP TABLE IF EXISTS conversations")
        onCreate(db)
    }

    fun createConversation(title: String = "Nouvelle discussion"): ChatConversation {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val values = ContentValues().apply {
            put("id", id)
            put("title", title)
            put("created_at", now)
            put("updated_at", now)
        }
        writableDatabase.insert("conversations", null, values)
        return ChatConversation(
            id = id,
            title = title,
            createdAt = now,
            updatedAt = now,
            messageCount = 0
        )
    }

    fun listConversations(): List<ChatConversation> {
        val result = mutableListOf<ChatConversation>()
        val sql = """
            SELECT c.id, c.title, c.created_at, c.updated_at, COUNT(m.id) AS msg_count
            FROM conversations c
            LEFT JOIN messages m ON m.conversation_id = c.id
            GROUP BY c.id
            ORDER BY c.updated_at DESC
        """.trimIndent()

        readableDatabase.rawQuery(sql, null).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    ChatConversation(
                        id = cursor.getString(0),
                        title = cursor.getString(1),
                        createdAt = cursor.getLong(2),
                        updatedAt = cursor.getLong(3),
                        messageCount = cursor.getInt(4)
                    )
                )
            }
        }
        return result
    }

    fun renameConversation(id: String, newTitle: String) {
        val clean = newTitle.trim().ifEmpty { "Discussion" }
        val values = ContentValues().apply {
            put("title", clean)
        }
        writableDatabase.update("conversations", values, "id = ?", arrayOf(id))
    }

    fun deleteConversation(id: String) {
        // Nettoyer les miniatures locales associées avant suppression
        readableDatabase.rawQuery(
            "SELECT attachment_preview_path FROM messages WHERE conversation_id = ? AND attachment_preview_path IS NOT NULL",
            arrayOf(id)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.getString(0)
                if (!path.isNullOrBlank()) {
                    runCatching { File(path).delete() }
                }
            }
        }
        writableDatabase.delete("conversations", "id = ?", arrayOf(id))
    }

    fun clearAllConversations() {
        readableDatabase.rawQuery(
            "SELECT attachment_preview_path FROM messages WHERE attachment_preview_path IS NOT NULL",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.getString(0)
                if (!path.isNullOrBlank()) {
                    runCatching { File(path).delete() }
                }
            }
        }
        writableDatabase.delete("messages", null, null)
        writableDatabase.delete("conversations", null, null)
    }

    fun getMessages(conversationId: String): List<ChatMessage> {
        val list = mutableListOf<ChatMessage>()
        readableDatabase.query(
            "messages",
            arrayOf(
                "id",
                "conversation_id",
                "content",
                "is_user",
                "stats",
                "attachment_name",
                "attachment_type",
                "attachment_preview_path",
                "extracted_context",
                "created_at"
            ),
            "conversation_id = ?",
            arrayOf(conversationId),
            null,
            null,
            "id ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val dbId = cursor.getLong(0)
                val typeStr = cursor.getString(6)
                val attachmentType = typeStr?.let {
                    runCatching { AttachmentType.valueOf(it) }.getOrNull()
                }
                list.add(
                    ChatMessage(
                        id = dbId,
                        dbId = dbId,
                        conversationId = cursor.getString(1),
                        content = cursor.getString(2),
                        isUser = cursor.getInt(3) == 1,
                        stats = cursor.getString(4),
                        attachmentName = cursor.getString(5),
                        attachmentType = attachmentType,
                        attachmentPreviewPath = cursor.getString(7),
                        extractedContext = cursor.getString(8),
                        createdAt = cursor.getLong(9)
                    )
                )
            }
        }
        return list
    }

    fun insertMessage(conversationId: String, message: ChatMessage): Long {
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("conversation_id", conversationId)
            put("content", message.content)
            put("is_user", if (message.isUser) 1 else 0)
            put("stats", message.stats)
            put("attachment_name", message.attachmentName)
            put("attachment_type", message.attachmentType?.name)
            put("attachment_preview_path", message.attachmentPreviewPath)
            put("extracted_context", message.extractedContext)
            put("created_at", now)
        }
        val rowId = writableDatabase.insert("messages", null, values)

        val convUpdate = ContentValues().apply {
            put("updated_at", now)
        }
        writableDatabase.update("conversations", convUpdate, "id = ?", arrayOf(conversationId))
        return rowId
    }

    fun updateMessageContentAndStats(dbId: Long, content: String, stats: String?) {
        if (dbId <= 0L) return
        val values = ContentValues().apply {
            put("content", content)
            put("stats", stats)
        }
        writableDatabase.update("messages", values, "id = ?", arrayOf(dbId.toString()))
    }
}
