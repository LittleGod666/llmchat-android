package com.example.llmchat.domain.usecase

import com.example.llmchat.data.local.dao.CompactionBatchDao
import com.example.llmchat.data.local.dao.MessageDao
import com.example.llmchat.data.local.dao.SummaryRevisionDao
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * 撤销压缩（契约 §8）：
 * clearSuperseded(batchId) 把被覆盖消息的 supersededByBatch 置 null（原文回到原文层），
 * 然后作废该 batch。作废方式为**物理删除** batch + 其全部 revisions
 * （CompactionBatchEntity 无软删/deleted 字段，契约实体不可改；消息本身未被删除，
 * 撤销后完整原文即恢复，因此物理删批次不影响数据完整性）。
 */
@Singleton
class Uncompact @Inject constructor(
    private val batchDao: CompactionBatchDao,
    private val revisionDao: SummaryRevisionDao,
    private val messageDao: MessageDao
) {

    suspend fun uncompact(batchId: Long): Boolean {
        val batch = batchDao.getById(batchId) ?: return false
        // 1. 覆盖标记清除：covered 消息 supersededByBatch 置 null，回到原文层
        messageDao.clearSuperseded(batchId)
        // 2. 物理删 revisions
        revisionDao.observeByBatch(batchId).first().forEach { revisionDao.delete(it) }
        // 3. 物理删 batch
        batchDao.delete(batch)
        return true
    }
}
