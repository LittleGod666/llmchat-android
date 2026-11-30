package com.example.llmchat.domain.usecase

import com.example.llmchat.context.ContextWindowManager
import com.example.llmchat.context.TokenEstimator
import com.example.llmchat.data.local.SettingsDataStore
import com.example.llmchat.data.repository.ImportRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 会话导入编排（计划 3.2）：
 * 解析 → 落库 → 预压缩判定（估算 token > 预算 80% 时复用 GenerateSummary 分段提炼，
 * 失败重试 2 次后降级为全量原文导入）→ 返回结果。
 */
@Singleton
class ImportConversation @Inject constructor(
    private val importRepository: ImportRepository,
    private val settingsDataStore: SettingsDataStore,
    private val tokenEstimator: TokenEstimator,
    private val generateSummary: GenerateSummary
) {

    /** 导入阶段（UI 进度用） */
    enum class Phase { PARSING, CONVERTING, COMPACTING, DONE, FAILED }

    data class Progress(
        val phase: Phase,
        val current: Int = 0,
        val total: Int = 0,
        val message: String = ""
    )

    data class ImportResult(
        val conversationId: Long,
        val messageCount: Int,
        val estimatedTokens: Int,
        val budgetTokens: Int,
        val preCompacted: Boolean,
        val preCompactError: String? = null,
        val error: String? = null
    )

    suspend operator fun invoke(
        fileName: String,
        bytes: ByteArray,
        onProgress: suspend (Progress) -> Unit = {}
    ): ImportResult {
        if (bytes.isEmpty()) return ImportResult(0, 0, 0, 0, false, error = "文件为空")
        onProgress(Progress(Phase.PARSING, message = fileName))
        val parsed = try {
            importRepository.parse(fileName, bytes)
        } catch (e: Exception) {
            return ImportResult(0, 0, 0, 0, false, error = "解析失败：${e.message ?: "格式不支持"}")
        }
        if (parsed.messages.isEmpty()) {
            return ImportResult(0, 0, 0, 0, false, error = "未解析出任何消息")
        }

        onProgress(Progress(Phase.CONVERTING, parsed.messages.size, parsed.messages.size, "共 ${parsed.messages.size} 条消息"))
        val (convId, count) = importRepository.persist(parsed, fileName)

        // 预压缩判定：预算 = contextWindow - maxResponseTokens - 5%（与压缩引擎同源公式）
        tokenEstimator.syncCalibration()
        val window = settingsDataStore.contextWindow.first()
        val maxResp = settingsDataStore.maxResponseTokens.first()
        val budget = ContextWindowManager.budget(window, maxResp)
        val estimated = tokenEstimator.estimateMessages(parsed.messages.map { it.text })
        val threshold = (budget * 0.8).toInt()

        var preCompacted = false
        var preCompactError: String? = null
        if (estimated > threshold && threshold > 0) {
            onProgress(Progress(Phase.COMPACTING, message = "导入内容约 $estimated token，超出预算 80%（$threshold），正在提炼关键内容…"))
            // 复用压缩引擎：保留最近 K 轮原文，其余分段结构化摘要（重试 2 次）。
            // 分段固定 20 轮/段（≈40 条消息）：大批量导入若按 recentTurnsK 拆段会产生数百次 LLM 调用
            var lastError: String? = null
            var ok = false
            for (attempt in 1..3) {
                val r = generateSummary.generate(convId, segmentTurnsOverride = 20)
                if (r.error == null && r.batches.isNotEmpty()) {
                    ok = true
                    break
                }
                lastError = r.error ?: "无批次产出"
            }
            if (ok) {
                preCompacted = true
            } else {
                // 降级：全量原文导入保留（消息不删），仅提示失败
                preCompactError = lastError ?: "压缩失败"
            }
        }

        onProgress(Progress(Phase.DONE, count, count, "导入完成"))
        return ImportResult(convId, count, estimated, budget, preCompacted, preCompactError)
    }
}
