package com.example.llmchat.domain.usecase

import com.example.llmchat.context.CompactionEngine
import com.example.llmchat.context.ContextWindowManager
import com.example.llmchat.context.TokenEstimator
import com.example.llmchat.data.local.SettingsDataStore
import com.example.llmchat.data.local.dao.CompactionBatchDao
import com.example.llmchat.data.local.dao.ConversationDao
import com.example.llmchat.data.local.dao.MessageDao
import com.example.llmchat.data.local.dao.PersonaDao
import com.example.llmchat.data.local.dao.ProviderDao
import com.example.llmchat.data.local.dao.SummaryRevisionDao
import com.example.llmchat.data.local.entity.CompactionBatchEntity
import com.example.llmchat.data.local.entity.SummaryRevisionEntity
import com.example.llmchat.data.repository.ProviderRepository
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/**
 * 合并预览（不落库）。
 *
 * @param conversationId 会话 id
 * @param mergedBatchIds 参与合并的批次 id
 * @param previewText 合并后的预览文本（confirmMerge 落库内容）
 * @param needsConfirm 是否需要 UI 弹确认（参与合并的批次存在 userEdited=true 时为 true）
 * @param baseWasUserEdited 是否有用户编辑版参与合并（以用户版 summaryContent 为基底）
 * @param mergedSummaryLevel 合并后摘要层级（max(summaryLevel) + 1）
 * @param coveredMsgFrom / coveredMsgTo 合并后覆盖区间
 * @param notNeeded 摘要层未超阈值，无需合并（mergedBatchIds 为空）
 * @param error 生成合并摘要失败时的原因（失败不落库）
 */
data class MergePreview(
    val conversationId: Long,
    val mergedBatchIds: List<Long>,
    val previewText: String,
    val needsConfirm: Boolean,
    val baseWasUserEdited: Boolean,
    val mergedSummaryLevel: Int,
    val coveredMsgFrom: Long,
    val coveredMsgTo: Long,
    val notNeeded: Boolean = false,
    val error: String? = null
)

/**
 * 摘要的摘要（契约 §8）：旧摘要 + 新摘要超阈值时做金字塔合并（summaryLevel + 1）。
 *
 * 【编辑保护】若参与合并的批次 userEdited = true，必须以用户版 summaryContent 为基底，
 * [merge] 只生成预览、不落库；返回结果带 needsConfirm 标志与合并预览文本，
 * UI 确认后调 [confirmMerge] 二次确认才真正落库，绝不静默覆盖用户编辑。
 *
 * 落库方式：新建 summaryLevel + 1 的批次（revision source="merged"），
 * 被覆盖消息 supersededByBatch 重指向新批次，随后物理删除参与合并的旧批次
 * 及其 revisions（实体无软删字段，旧批次的最终生效内容已并入合并基底并经用户确认）。
 */
@Singleton
class MergeSummary @Inject constructor(
    private val conversationDao: ConversationDao,
    private val personaDao: PersonaDao,
    private val providerDao: ProviderDao,
    private val messageDao: MessageDao,
    private val batchDao: CompactionBatchDao,
    private val revisionDao: SummaryRevisionDao,
    private val providerRepository: ProviderRepository,
    private val settingsDataStore: SettingsDataStore,
    private val tokenEstimator: TokenEstimator,
    private val compactionEngine: CompactionEngine
) {

    /** 待确认的合并计划（confirmMerge 时校验后落库） */
    private data class MergePlan(
        val conversationId: Long,
        val batchIds: List<Long>,
        val previewText: String,
        val model: String
    )

    private val pendingPlans = ConcurrentHashMap<String, MergePlan>()

    /**
     * 生成合并预览（不落库）。
     * 摘要层总 token 未超阈值（预算 * compactionThresholdPct）时返回 notNeeded=true。
     */
    suspend fun merge(conversationId: Long): MergePreview {
        val batches = batchDao.observeByConversation(conversationId).first()
            .sortedWith(compareBy({ it.summaryLevel }, { it.createdAt }, { it.id }))
        if (batches.size < 2) {
            return MergePreview(
                conversationId, emptyList(), "", needsConfirm = false,
                baseWasUserEdited = false, mergedSummaryLevel = 0,
                coveredMsgFrom = 0, coveredMsgTo = 0, notNeeded = true
            )
        }
        tokenEstimator.syncCalibration()
        val conversation = conversationDao.observeById(conversationId).first()
        val model = settingsDataStore.summaryModel.first().ifBlank { conversation?.model ?: "" }

        // 阈值判断：摘要层总 token 超过 预算 * compactionThresholdPct 才合并
        val budget = ContextWindowManager.budget(
            settingsDataStore.contextWindow.first(),
            settingsDataStore.maxResponseTokens.first()
        )
        val threshold = (budget * settingsDataStore.compactionThresholdPct.first()).toInt()
        val summaryTokens = batches.sumOf { tokenEstimator.estimate(it.summaryContent, model) }
        if (summaryTokens <= threshold) {
            return MergePreview(
                conversationId, emptyList(), "", needsConfirm = false,
                baseWasUserEdited = false, mergedSummaryLevel = 0,
                coveredMsgFrom = 0, coveredMsgTo = 0, notNeeded = true
            )
        }

        val baseWasUserEdited = batches.any { it.userEdited } // 有用户编辑版参与
        val mergedLevel = (batches.maxOf { it.summaryLevel }) + 1
        val coveredFrom = batches.minOf { it.coveredMsgFrom }
        val coveredTo = batches.maxOf { it.coveredMsgTo }

        // 以各批次当前生效内容（含用户版）为基底生成「摘要的摘要」
        return try {
            val persona = conversation?.personaId?.let { personaDao.observeById(it).first() }
            val providerId = conversation?.providerId ?: persona?.providerId
                ?: return failPreview(conversationId, batches, "会话未配置服务商")
            val baseUrl = providerDao.observeById(providerId).first()?.baseUrl
                ?: return failPreview(conversationId, batches, "服务商不存在")
            val apiKey = providerRepository.decryptedKey(providerId)
            val merged = compactionEngine.mergeSummaries(
                contents = batches.map { it.summaryContent },
                baseUrl = baseUrl, apiKey = apiKey, model = model
            )
            val preview = MergePreview(
                conversationId = conversationId,
                mergedBatchIds = batches.map { it.id },
                previewText = merged,
                needsConfirm = baseWasUserEdited,
                baseWasUserEdited = baseWasUserEdited,
                mergedSummaryLevel = mergedLevel,
                coveredMsgFrom = coveredFrom,
                coveredMsgTo = coveredTo
            )
            pendingPlans[planKey(preview)] = MergePlan(
                conversationId, preview.mergedBatchIds, merged, model
            )
            preview
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failPreview(conversationId, batches, e.message ?: "合并摘要失败")
        }
    }

    /**
     * 确认合并（二次调用，落库）。仅当 [preview] 与 [merge] 缓存的待确认计划一致时执行，
     * 否则返回 false（防止过期预览误落库、防止绕过确认静默覆盖）。
     */
    suspend fun confirmMerge(preview: MergePreview): Boolean {
        if (preview.error != null || preview.mergedBatchIds.isEmpty()) return false
        val plan = pendingPlans.remove(planKey(preview)) ?: return false
        if (plan.conversationId != preview.conversationId ||
            plan.batchIds != preview.mergedBatchIds ||
            plan.previewText != preview.previewText
        ) return false

        val now = System.currentTimeMillis()
        val oldBatches = preview.mergedBatchIds.mapNotNull { batchDao.getById(it) }
        if (oldBatches.size != preview.mergedBatchIds.size) return false

        // 新批次（summaryLevel + 1），factsJson 合并各批次事实清单
        val newBatch = CompactionBatchEntity(
            conversationId = preview.conversationId,
            summaryContent = preview.previewText,
            summaryLevel = preview.mergedSummaryLevel,
            coveredMsgFrom = preview.coveredMsgFrom,
            coveredMsgTo = preview.coveredMsgTo,
            modelUsed = plan.model,
            tokensSaved = oldBatches.sumOf { it.tokensSaved },
            userEdited = false,
            editCount = 0,
            factsJson = mergeFactsJson(oldBatches.map { it.factsJson }),
            createdAt = now,
            updatedAt = now
        )
        val newId = batchDao.insert(newBatch)
        revisionDao.insert(
            SummaryRevisionEntity(
                batchId = newId, content = preview.previewText,
                source = "merged", createdAt = now
            )
        )

        // 被覆盖消息重指向新批次（只处理原本已被旧批次覆盖的消息）
        val oldIds = oldBatches.map { it.id }.toSet()
        val coveredIds = messageDao
            .rangeIn(preview.conversationId, preview.coveredMsgFrom, preview.coveredMsgTo)
            .filter { it.supersededByBatch in oldIds }
            .map { it.id }
        oldIds.forEach { messageDao.clearSuperseded(it) }
        if (coveredIds.isNotEmpty()) messageDao.setSuperseded(coveredIds, newId)

        // 物理删旧批次 + 其 revisions（旧内容已并入合并基底并经确认）
        for (b in oldBatches) {
            revisionDao.observeByBatch(b.id).first().forEach { revisionDao.delete(it) }
            batchDao.delete(b)
        }
        return true
    }

    private fun failPreview(
        conversationId: Long,
        batches: List<CompactionBatchEntity>,
        error: String
    ): MergePreview = MergePreview(
        conversationId = conversationId,
        mergedBatchIds = batches.map { it.id },
        previewText = "",
        needsConfirm = false,
        baseWasUserEdited = batches.any { it.userEdited },
        mergedSummaryLevel = (batches.maxOfOrNull { it.summaryLevel } ?: 0) + 1,
        coveredMsgFrom = batches.minOfOrNull { it.coveredMsgFrom } ?: 0,
        coveredMsgTo = batches.maxOfOrNull { it.coveredMsgTo } ?: 0,
        error = error
    )

    private fun planKey(preview: MergePreview): String =
        "${preview.conversationId}:${preview.mergedBatchIds.joinToString(",")}"

    /** 把多个 factsJson 数组拼成一个 JSON 数组字符串（全空返回 null） */
    private fun mergeFactsJson(parts: List<String?>): String? {
        val merged = JsonArray(
            parts.filterNotNull().mapNotNull { text ->
                runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull()
            }.flatten()
        )
        return if (merged.isEmpty()) null else merged.toString()
    }
}
