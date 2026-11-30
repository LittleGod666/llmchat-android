package com.example.llmchat.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 服务商实体（契约 §2）：LLM 接入点配置，API Key 密文存储
 */
@Entity(tableName = "providers")
data class ProviderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val baseUrl: String,
    val apiKeyEncrypted: String,
    val protocol: String = "openai_compat",
    val modelsJson: String = "[]",
    val defaultParamsJson: String = "{}",
    val enabled: Boolean = true,
    val createdAt: Long
)
