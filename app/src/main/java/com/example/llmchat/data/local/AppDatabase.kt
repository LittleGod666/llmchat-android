package com.example.llmchat.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.example.llmchat.data.local.dao.CompactionBatchDao
import com.example.llmchat.data.local.dao.ConversationDao
import com.example.llmchat.data.local.dao.MessageDao
import com.example.llmchat.data.local.dao.PersonaDao
import com.example.llmchat.data.local.dao.PromptTemplateDao
import com.example.llmchat.data.local.dao.ProviderDao
import com.example.llmchat.data.local.dao.SummaryRevisionDao
import com.example.llmchat.data.local.entity.CompactionBatchEntity
import com.example.llmchat.data.local.entity.ConversationEntity
import com.example.llmchat.data.local.entity.MessageEntity
import com.example.llmchat.data.local.entity.PersonaEntity
import com.example.llmchat.data.local.entity.PromptTemplateEntity
import com.example.llmchat.data.local.entity.ProviderEntity
import com.example.llmchat.data.local.entity.SummaryRevisionEntity

/**
 * Room 数据库（契约 §2）：7 个实体，version 1，导出 schema 到 app/schemas
 */
@Database(
    entities = [
        ProviderEntity::class,
        PersonaEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        CompactionBatchEntity::class,
        SummaryRevisionEntity::class,
        PromptTemplateEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun providerDao(): ProviderDao

    abstract fun personaDao(): PersonaDao

    abstract fun conversationDao(): ConversationDao

    abstract fun messageDao(): MessageDao

    abstract fun compactionBatchDao(): CompactionBatchDao

    abstract fun summaryRevisionDao(): SummaryRevisionDao

    abstract fun promptTemplateDao(): PromptTemplateDao

    companion object {
        const val DATABASE_NAME = "llmchat.db"
    }
}
