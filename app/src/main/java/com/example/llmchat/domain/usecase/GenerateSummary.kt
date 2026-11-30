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
import com.example.llmchat.data.local.entity.MessageEntity
import com.example.llmchat.data.local.entity.SummaryRevisionEntity
import com.example.llmchat.data.repository.ProviderRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * 生成压缩摘要的结果
 *
 * @param batches 本批新写入的压缩批次（每段一个）
 * @param totalTokensSaved 估算节省的 token 总量
 * @param degraded 是否有段落走了降级「保头保尾截断」（对应批次 summaryContent 带 [已降级压缩] 前缀）
 * @param error 整体失败原因（成功为 null）
 */
data class GenerateSummaryResult(
    val batches: List<CompactionBatchEntity>,
    val totalTokensSaved: Int,
    val degraded: Boolean,
    val error: String? = null
)

/**
 * 生成压缩摘要（契约 §8）：
 * 把原文层之外的旧消息（非 pinned、未被覆盖、不在最近 K 轮）按轮次分段
 * （每段 N 轮可配，与 recentTurnsK 同源配置），逐段调 [LlmProviderAdapter.streamChat]
 * 生成结构化摘要（固定小标题：关键事实/结论与决定/用户偏好与约束/代码与文件状态/未决问题），
 * 并同时产出 factsJson 事实清单，解析入库到 CompactionBatchEntity.factsJson。
 * 写 compaction_batches + summary_revisions(source="model") + setSuperseded 被覆盖消息。
 * 失败重试 2 次，仍失败降级「保头保尾截断」（前 3 条 + 最近消息，摘要层写截断说明，
 * summaryContent 前缀「[已降级压缩]」，UI 可见「已降级压缩」标记）。
 */
@Singleton
class GenerateSummary @Inject constructor(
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

    /**
     * @param segmentTurnsOverride 分段大小（轮）覆盖。导入预压缩等大批量场景传较大值
     *   避免按 recentTurnsK 拆出数百段、数百次 LLM 调用；常规压缩不传走设置值。
     */
    suspend fun generate(conversationId: Long, segmentTurnsOverride: Int? = null): GenerateSummaryResult {
        compactionEngine.markGenerating(conversationId, true)
        try {
            tokenEstimator.syncCalibration()
            val conversation = conversationDao.observeById(conversationId).first()
                ?: return GenerateSummaryResult(emptyList(), 0, false, "会话不存在")
            val persona = conversation.personaId?.let { personaDao.observeById(it).first() }
            // 服务商兜底链与 ChatViewModel.resolveEndpoint 一致：会话 → 人格 → 第一个启用的服务商
            val providerId = conversation.providerId ?: persona?.providerId
                ?: providerDao.observeAll().first().firstOrNull { it.enabled }?.id
                ?: return GenerateSummaryResult(emptyList(), 0, false, "会话未配置服务商，请先在服务商管理中配置")
            val provider = providerDao.observeById(providerId).first()
                ?: return GenerateSummaryResult(emptyList(), 0, false, "服务商不存在")
            val baseUrl = provider.baseUrl
            val apiKey = providerRepository.decryptedKey(providerId)
            // 模型兜底链：设置的摘要模型 → 会话 → 人格 → 服务商 modelsJson 首个模型
            val summaryModel = settingsDataStore.summaryModel.first().ifBlank { conversation.model }
                .ifBlank { persona?.model ?: "" }
                .ifBlank {
                    runCatching {
                        (SUMMARY_JSON.parseToJsonElement(provider.modelsJson) as? JsonArray)
                            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                            ?.firstOrNull { it.isNotBlank() }
                    }.getOrNull() ?: ""
                }
            // 每段 N 轮与保留 K 轮同源配置
            val turns = settingsDataStore.recentTurnsK.first().coerceAtLeast(1)

            val all = messageDao.observeByConversation(conversationId).first()
            val candidates = selectCompressible(all, turns)
            if (candidates.isEmpty()) {
                return GenerateSummaryResult(emptyList(), 0, false, null)
            }

            val segments = compactionEngine.segmentMessages(candidates, segmentTurnsOverride ?: turns)
            val batches = mutableListOf<CompactionBatchEntity>()
            var degraded = false
            var totalSaved = 0
            for (seg in segments) {
                val out = compactionEngine.summarizeSegment(seg, baseUrl, apiKey, summaryModel)
                degraded = degraded || out.degraded
                val now = System.currentTimeMillis()
                val origTokens = seg.sumOf { tokenEstimator.estimate(it.content, summaryModel) }
                val sumTokens = tokenEstimator.estimate(out.content, summaryModel)
                val saved = (origTokens - sumTokens).coerceAtLeast(0)
                val entity = CompactionBatchEntity(
                    conversationId = conversationId,
                    summaryContent = out.content,
                    summaryLevel = 0,
                    coveredMsgFrom = seg.first().id,
                    coveredMsgTo = seg.last().id,
                    modelUsed = summaryModel,
                    tokensSaved = saved,
                    userEdited = false,
                    editCount = 0,
                    factsJson = out.factsJson,
                    createdAt = now,
                    updatedAt = now
                )
                val batchId = batchDao.insert(entity)
                revisionDao.insert(
                    SummaryRevisionEntity(
                        batchId = batchId,
                        content = out.content,
                        source = "model",
                        createdAt = now
                    )
                )
                messageDao.setSuperseded(seg.map { it.id }, batchId)
                batches += entity.copy(id = batchId)
                totalSaved += saved
            }
            return GenerateSummaryResult(batches, totalSaved, degraded, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return GenerateSummaryResult(emptyList(), 0, false, e.message ?: "压缩失败")
        } finally {
            compactionEngine.markGenerating(conversationId, false)
        }
    }

    private companion object {
        /** modelsJson 解析用的轻量 Json 实例 */
        val SUMMARY_JSON = Json { ignoreUnknownKeys = true }
    }

    /**
     * 原文层之外的旧消息：未被覆盖（supersededByBatch == null）、非 pinned、
     * 且不在最近 K 轮（原文层 = pinned + 最近 K * 2 条未覆盖消息）。
     */
    private fun selectCompressible(all: List<MessageEntity>, recentTurnsK: Int): List<MessageEntity> {
        val uncovered = all.filter { it.supersededByBatch == null }
        val keepIds = HashSet<Long>()
        uncovered.filter { it.pinned }.forEach { keepIds += it.id }
        uncovered.filter { !it.pinned }
            .takeLast(recentTurnsK * ContextWindowManager.MESSAGES_PER_TURN)
            .forEach { keepIds += it.id }
        return uncovered.filterNot { it.id in keepIds }
    }
}
