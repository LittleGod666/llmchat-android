package com.example.llmchat.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 摘要修订版本实体（契约 §2）：source 取值 model | user | merged
 */
@Entity(
    tableName = "summary_revisions",
    indices = [Index(value = ["batchId"])]
)
data class SummaryRevisionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val batchId: Long,
    val content: String,
    val source: String,
    val createdAt: Long
)
