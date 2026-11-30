package com.example.llmchat.data.repository

import com.example.llmchat.data.local.dao.CompactionBatchDao
import com.example.llmchat.data.local.dao.MessageDao
import com.example.llmchat.data.local.dao.SummaryRevisionDao
import com.example.llmchat.data.local.entity.CompactionBatchEntity
import com.example.llmchat.data.local.entity.MessageEntity
import com.example.llmchat.data.local.entity.SummaryRevisionEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/**
 * 压缩批次/修订版本仓储（契约 §7，T4）：批次/revision 读写、撤销、回滚的薄封装（供 UI 用）。
 * 业务规则（乐观锁、编辑保护、降级）在 domain/usecase 各用例中实现。
 */
@Singleton
class CompactionRepository @Inject constructor(
    private val batchDao: CompactionBatchDao,
    private val revisionDao: SummaryRevisionDao,
    private val messageDao: MessageDao
) {

    // ---------- Flow 查询 ----------

    /** 会话的压缩批次（createdAt,id 升序） */
    fun observeBatches(conversationId: Long): Flow<List<CompactionBatchEntity>> =
        batchDao.observeByConversation(conversationId)

    /** 单个批次 */
    fun observeBatch(batchId: Long): Flow<CompactionBatchEntity?> =
        batchDao.observeById(batchId)

    /** 批次修订版本全列（createdAt,id 升序） */
    fun observeRevisions(batchId: Long): Flow<List<SummaryRevisionEntity>> =
        revisionDao.observeByBatch(batchId)

    /** 单条修订版本 */
    fun observeRevision(revisionId: Long): Flow<SummaryRevisionEntity?> =
        revisionDao.observeById(revisionId)

    // ---------- 一次性查询 ----------

    suspend fun getBatch(batchId: Long): CompactionBatchEntity? = batchDao.getById(batchId)

    /** 被覆盖原文（coveredMsgFrom..coveredMsgTo 区间，按 id 升序） */
    suspend fun coveredMessages(conversationId: Long, fromId: Long, toId: Long): List<MessageEntity> =
        messageDao.rangeIn(conversationId, fromId, toId)

    // ---------- 写入（薄封装） ----------

    suspend fun insertBatch(entity: CompactionBatchEntity): Long = batchDao.insert(entity)

    suspend fun updateBatch(entity: CompactionBatchEntity) = batchDao.update(entity)

    suspend fun deleteBatch(entity: CompactionBatchEntity) = batchDao.delete(entity)

    suspend fun insertRevision(entity: SummaryRevisionEntity): Long = revisionDao.insert(entity)

    suspend fun deleteRevision(entity: SummaryRevisionEntity) = revisionDao.delete(entity)

    /** 标记一批消息被压缩批次覆盖 */
    suspend fun setSuperseded(ids: List<Long>, batchId: Long) = messageDao.setSuperseded(ids, batchId)

    /** 撤销压缩：清除批次覆盖标记 */
    suspend fun clearSuperseded(batchId: Long) = messageDao.clearSuperseded(batchId)
}
