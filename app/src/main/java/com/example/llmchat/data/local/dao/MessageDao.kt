package com.example.llmchat.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.llmchat.data.local.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

/**
 * 消息 DAO（契约 §3：observeByConversation 按 createdAt,id 升序 + 7 个特有方法）
 */
@Dao
interface MessageDao {

    @Insert
    suspend fun insert(entity: MessageEntity): Long

    @Update
    suspend fun update(entity: MessageEntity)

    @Delete
    suspend fun delete(entity: MessageEntity)

    @Query("SELECT * FROM messages WHERE id = :id")
    fun observeById(id: Long): Flow<MessageEntity?>

    /** 会话内消息（按 createdAt,id 升序） */
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    fun observeByConversation(conversationId: Long): Flow<List<MessageEntity>>

    /** 会话内最新一条消息 */
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt DESC, id DESC LIMIT 1")
    suspend fun latestByConversation(conversationId: Long): MessageEntity?

    /** 会话内最新一条有内容的消息（列表预览用：空内容的流式占位/错误消息不顶掉预览） */
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND content != '' ORDER BY createdAt DESC, id DESC LIMIT 1")
    suspend fun latestNonEmptyByConversation(conversationId: Long): MessageEntity?

    /** 会话内置顶消息 */
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND pinned = 1 ORDER BY createdAt ASC, id ASC")
    suspend fun pinnedByConversation(conversationId: Long): List<MessageEntity>

    /** 会话内 id 区间 [fromId, toId] 的消息 */
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND id >= :fromId AND id <= :toId ORDER BY id ASC")
    suspend fun rangeIn(conversationId: Long, fromId: Long, toId: Long): List<MessageEntity>

    /** 标记一批消息被压缩批次覆盖 */
    @Query("UPDATE messages SET supersededByBatch = :batchId WHERE id IN (:ids)")
    suspend fun setSuperseded(ids: List<Long>, batchId: Long)

    /** 撤销压缩：清除批次覆盖标记 */
    @Query("UPDATE messages SET supersededByBatch = NULL WHERE supersededByBatch = :batchId")
    suspend fun clearSuperseded(batchId: Long)

    /** 会话内消息总数 */
    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId")
    suspend fun countByConversation(conversationId: Long): Int

    /** 内容模糊命中的会话 id（T6 集成：供会话搜索补搜使用，替代逐会话遍历） */
    @Query("SELECT DISTINCT conversationId FROM messages WHERE content LIKE '%' || :q || '%'")
    suspend fun searchConversationIds(q: String): List<Long>
}
