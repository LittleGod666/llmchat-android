package com.example.llmchat.di

import android.content.Context
import androidx.room.Room
import com.example.llmchat.data.local.AppDatabase
import com.example.llmchat.data.local.dao.CompactionBatchDao
import com.example.llmchat.data.local.dao.ConversationDao
import com.example.llmchat.data.local.dao.MessageDao
import com.example.llmchat.data.local.dao.PersonaDao
import com.example.llmchat.data.local.dao.PromptTemplateDao
import com.example.llmchat.data.local.dao.ProviderDao
import com.example.llmchat.data.local.dao.SummaryRevisionDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 数据库模块：AppDatabase + 7 个 DAO 的依赖提供
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.DATABASE_NAME)
            .build()

    @Provides
    fun provideProviderDao(database: AppDatabase): ProviderDao = database.providerDao()

    @Provides
    fun providePersonaDao(database: AppDatabase): PersonaDao = database.personaDao()

    @Provides
    fun provideConversationDao(database: AppDatabase): ConversationDao = database.conversationDao()

    @Provides
    fun provideMessageDao(database: AppDatabase): MessageDao = database.messageDao()

    @Provides
    fun provideCompactionBatchDao(database: AppDatabase): CompactionBatchDao = database.compactionBatchDao()

    @Provides
    fun provideSummaryRevisionDao(database: AppDatabase): SummaryRevisionDao = database.summaryRevisionDao()

    @Provides
    fun providePromptTemplateDao(database: AppDatabase): PromptTemplateDao = database.promptTemplateDao()
}
