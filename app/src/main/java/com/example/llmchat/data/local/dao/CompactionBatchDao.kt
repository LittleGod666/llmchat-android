package com.example.llmchat.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.llmchat.data.local.entity.CompactionBatchEntity
import kotlinx.coroutines.flow.Flow

/**
 * 压缩批次 DAO（契约 §3：observeByConversation、observeById、suspend getById）
 */
@Dao
interface CompactionBatchDao {

    @Insert
    suspend fun insert(entity: CompactionBatchEntity): Long

    @Update
    suspend fun update(entity: CompactionBatchEntity)

    @Delete
    suspend fun delete(entity: CompactionBatchEntity)

    @Query("SELECT * FROM compaction_batches WHERE id = :id")
    fun observeById(id: Long): Flow<CompactionBatchEntity?>

    @Query("SELECT * FROM compaction_batches WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    fun observeByConversation(conversationId: Long): Flow<List<CompactionBatchEntity>>

    @Query("SELECT * FROM compaction_batches WHERE id = :id")
    suspend fun getById(id: Long): CompactionBatchEntity?
}
