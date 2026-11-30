package com.example.llmchat.domain.usecase

import com.example.llmchat.context.ContextWindowManager
import com.example.llmchat.context.TokenEstimator
import com.example.llmchat.data.local.SettingsDataStore
import com.example.llmchat.data.local.dao.CompactionBatchDao
import com.example.llmchat.data.local.dao.SummaryRevisionDao
import com.example.llmchat.data.local.entity.CompactionBatchEntity
import com.example.llmchat.data.local.entity.SummaryRevisionEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * 保存结果
 * - Success：保存成功；overBudget 为摘要层是否超预算（UI 提示「摘要超预算，建议精简或合并」）
 * - Conflict：乐观锁冲突（updatedAt 不一致，UI 提示「内容已在别处更新」并刷新）
 * - NotFound：批次不存在
 */
sealed interface SaveRevisionResult {
    data class Success(
        val batch: CompactionBatchEntity,
        val summaryTokens: Int,
        val budgetTokens: Int,
        val overBudget: Boolean
    ) : SaveRevisionResult

    data object Conflict : SaveRevisionResult
    data class NotFound(val batchId: Long) : SaveRevisionResult
}

/**
 * 保存用户编辑（契约 §8）：
 * 乐观锁校验 updatedAt（不一致返回 [SaveRevisionResult.Conflict]），
 * 写 summary_revisions(source="user")，更新 batch.summaryContent、userEdited=true、
 * editCount+1、updatedAt=now；保存时用 [TokenEstimator] 重算摘要层 token，
 * 超预算返回超预算标志由 UI 提示。
 */
@Singleton
class SaveRevision @Inject constructor(
    private val batchDao: CompactionBatchDao,
    private val revisionDao: SummaryRevisionDao,
    private val settingsDataStore: SettingsDataStore,
    private val tokenEstimator: TokenEstimator
) {

    suspend fun save(
        batchId: Long,
        newContent: String,
        expectedUpdatedAt: Long
    ): SaveRevisionResult {
        val batch = batchDao.getById(batchId) ?: return SaveRevisionResult.NotFound(batchId)
        // 乐观锁：updatedAt 不一致说明内容已在别处更新
        if (batch.updatedAt != expectedUpdatedAt) return SaveRevisionResult.Conflict

        val now = System.currentTimeMillis()
        revisionDao.insert(
            SummaryRevisionEntity(
                batchId = batchId,
                content = newContent,
                source = "user",
                createdAt = now
            )
        )
        val updated = batch.copy(
            summaryContent = newContent,
            userEdited = true,
            editCount = batch.editCount + 1,
            updatedAt = now
        )
        batchDao.update(updated)

        // 重算摘要层 token（该会话全部批次的 summaryContent）与预算
        tokenEstimator.syncCalibration()
        val model = updated.modelUsed
        val summaryTokens = batchDao.observeByConversation(updated.conversationId).first()
            .sumOf { tokenEstimator.estimate(it.summaryContent, model) }
        val budgetTokens = ContextWindowManager.budget(
            settingsDataStore.contextWindow.first(),
            settingsDataStore.maxResponseTokens.first()
        )
        return SaveRevisionResult.Success(
            batch = updated,
            summaryTokens = summaryTokens,
            budgetTokens = budgetTokens,
            overBudget = summaryTokens > budgetTokens
        )
    }
}
