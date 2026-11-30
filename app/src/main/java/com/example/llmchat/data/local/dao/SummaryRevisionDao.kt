package com.example.llmchat.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.llmchat.data.local.entity.SummaryRevisionEntity
import kotlinx.coroutines.flow.Flow

/**
 * 摘要修订版本 DAO（契约 §3：observeByBatch、insert 返回 Long）
 */
@Dao
interface SummaryRevisionDao {

    @Insert
    suspend fun insert(entity: SummaryRevisionEntity): Long

    @Update
    suspend fun update(entity: SummaryRevisionEntity)

    @Delete
    suspend fun delete(entity: SummaryRevisionEntity)

    @Query("SELECT * FROM summary_revisions WHERE id = :id")
    fun observeById(id: Long): Flow<SummaryRevisionEntity?>

    @Query("SELECT * FROM summary_revisions WHERE batchId = :batchId ORDER BY createdAt ASC, id ASC")
    fun observeByBatch(batchId: Long): Flow<List<SummaryRevisionEntity>>
}
