package com.example.llmchat.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.llmchat.data.local.entity.PromptTemplateEntity
import kotlinx.coroutines.flow.Flow

/**
 * 提示词模板 DAO（契约 §3 通用约定）
 */
@Dao
interface PromptTemplateDao {

    @Insert
    suspend fun insert(entity: PromptTemplateEntity): Long

    @Update
    suspend fun update(entity: PromptTemplateEntity)

    @Delete
    suspend fun delete(entity: PromptTemplateEntity)

    @Query("SELECT * FROM prompt_templates WHERE id = :id")
    fun observeById(id: Long): Flow<PromptTemplateEntity?>

    @Query("SELECT * FROM prompt_templates ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PromptTemplateEntity>>
}
