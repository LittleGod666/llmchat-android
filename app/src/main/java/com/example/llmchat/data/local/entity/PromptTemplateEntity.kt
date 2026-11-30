package com.example.llmchat.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 提示词模板实体（契约 §2）
 */
@Entity(tableName = "prompt_templates")
data class PromptTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val content: String,
    val variablesJson: String = "[]",
    val createdAt: Long
)
