package com.example.llmchat.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 人格实体（契约 §2）
 */
@Entity(tableName = "personas")
data class PersonaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val avatar: String = "",
    val systemPrompt: String = "",
    val providerId: Long? = null,
    val model: String = "",
    val paramsJson: String = "{}",
    val greeting: String = "",
    val createdAt: Long
)
