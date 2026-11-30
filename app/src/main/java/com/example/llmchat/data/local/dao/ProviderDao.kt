package com.example.llmchat.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.llmchat.data.local.entity.ProviderEntity
import kotlinx.coroutines.flow.Flow

/**
 * 服务商 DAO（契约 §3 通用约定）
 */
@Dao
interface ProviderDao {

    @Insert
    suspend fun insert(entity: ProviderEntity): Long

    @Update
    suspend fun update(entity: ProviderEntity)

    @Delete
    suspend fun delete(entity: ProviderEntity)

    @Query("SELECT * FROM providers WHERE id = :id")
    fun observeById(id: Long): Flow<ProviderEntity?>

    @Query("SELECT * FROM providers ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ProviderEntity>>
}
