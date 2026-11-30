package com.example.llmchat.domain.usecase

import com.example.llmchat.data.local.dao.CompactionBatchDao
import com.example.llmchat.data.local.dao.SummaryRevisionDao
import com.example.llmchat.data.local.entity.SummaryRevisionEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/** 回滚结果 */
data class RevertRevisionResult(
    val success: Boolean,
    val message: String? = null
)

/**
 * 回滚到指定修订版本（契约 §8）：
 * 把指定 revision 内容写回 batch.summaryContent，同时记一条 source="user"
 * 的 revert revision 留痕（内容 = 回滚目标内容），userEdited=true、editCount+1、updatedAt=now。
 */
@Singleton
class RevertRevision @Inject constructor(
    private val batchDao: CompactionBatchDao,
    private val revisionDao: SummaryRevisionDao
) {

    suspend fun revert(batchId: Long, revisionId: Long): RevertRevisionResult {
        val batch = batchDao.getById(batchId)
            ?: return RevertRevisionResult(false, "批次不存在")
        val revision = revisionDao.observeById(revisionId).first()
            ?: return RevertRevisionResult(false, "版本不存在")
        if (revision.batchId != batchId) {
            return RevertRevisionResult(false, "版本不属于该批次")
        }

        val now = System.currentTimeMillis()
        // 回滚留痕：记一条 source="user" 的 revert revision（内容 = 回滚目标内容）
        revisionDao.insert(
            SummaryRevisionEntity(
                batchId = batchId,
                content = revision.content,
                source = "user",
                createdAt = now
            )
        )
        batchDao.update(
            batch.copy(
                summaryContent = revision.content,
                userEdited = true,
                editCount = batch.editCount + 1,
                updatedAt = now
            )
        )
        return RevertRevisionResult(true)
    }
}
