package com.example.llmchat.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 压缩批次实体（契约 §2）：一段被摘要覆盖的对话区间
 */
@Entity(
    tableName = "compaction_batches",
    indices = [Index(value = ["conversationId"])]
)
data class CompactionBatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val summaryContent: String,
    val summaryLevel: Int = 0,
    val coveredMsgFrom: Long,
    val coveredMsgTo: Long,
    val modelUsed: String = "",
    val tokensSaved: Int = 0,
    val userEdited: Boolean = false,
    val editCount: Int = 0,
    val factsJson: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)
