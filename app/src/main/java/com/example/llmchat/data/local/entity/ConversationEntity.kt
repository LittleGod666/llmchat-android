package com.example.llmchat.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 会话实体（契约 §2）
 */
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val personaId: Long? = null,
    val providerId: Long? = null,
    val model: String = "",
    val paramsJson: String = "{}",
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val contextConfigJson: String = "{}",
    val createdAt: Long,
    val updatedAt: Long
)
