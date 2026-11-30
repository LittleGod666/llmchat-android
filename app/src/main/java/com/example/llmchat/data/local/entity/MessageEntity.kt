package com.example.llmchat.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 消息实体（契约 §2）：status 取值 pending|streaming|done|error|stopped；
 * supersededByBatch 非空表示该消息已被压缩批次覆盖
 */
@Entity(
    tableName = "messages",
    indices = [Index(value = ["conversationId"]), Index(value = ["supersededByBatch"])]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val role: String,
    val content: String,
    val tokenEstimate: Int = 0,
    val status: String = "done",
    val error: String? = null,
    val pinned: Boolean = false,
    val supersededByBatch: Long? = null,
    val rawJson: String? = null,
    val createdAt: Long
)
