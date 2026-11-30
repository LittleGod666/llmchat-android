package com.example.llmchat.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.llmchat.data.local.entity.ConversationEntity
import kotlinx.coroutines.flow.Flow

/**
 * 会话 DAO（契约 §3：observeAll 按 pinned DESC, updatedAt DESC；observeSearch；touch）
 */
@Dao
interface ConversationDao {

    @Insert
    suspend fun insert(entity: ConversationEntity): Long

    @Update
    suspend fun update(entity: ConversationEntity)

    @Delete
    suspend fun delete(entity: ConversationEntity)

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observeById(id: Long): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations ORDER BY pinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE title LIKE '%' || :q || '%' ORDER BY pinned DESC, updatedAt DESC")
    fun observeSearch(q: String): Flow<List<ConversationEntity>>

    @Query("UPDATE conversations SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touch(id: Long, updatedAt: Long)
}
