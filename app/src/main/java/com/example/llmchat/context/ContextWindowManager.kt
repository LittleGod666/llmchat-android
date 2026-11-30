package com.example.llmchat.context

import com.example.llmchat.data.local.entity.CompactionBatchEntity
import com.example.llmchat.data.local.entity.MessageEntity
import com.example.llmchat.domain.model.ApiMessage
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 上下文装配结果：最终消息列表 + 占用信息（供聊天页 token 条显示）
 *
 * @param messages 装配后的完整消息（持久层 system → 摘要层 system → 原文层）
 * @param usedTokens 估算已用 token
 * @param budgetTokens 预算 token（contextWindow - maxResponseTokens - 5% 安全余量）
 * @param droppedMessageIds 超预算时从最旧原文开始丢弃的消息 id（记录）
 * @param overBudget 丢弃后仍超预算
 */
data class BuiltContext(
    val messages: List<ApiMessage>,
    val usedTokens: Int,
    val budgetTokens: Int,
    val droppedMessageIds: List<Long> = emptyList(),
    val overBudget: Boolean = usedTokens > budgetTokens
)

/**
 * 上下文窗口管理器（契约 §8）：三层装配。
 *
 * 1. 持久层 system：全局指令 → 人格系统提示词 → 会话级提示词（拼接）；
 * 2. 摘要层：该会话所有压缩批次（未作废）各自当前生效版本（batch.summaryContent
 *    永远保持当前生效版本，revision 表存历史）按 summaryLevel 升序、createdAt 升序
 *    拼成一条 system 摘要消息；
 * 3. 原文层：pinned 消息 + 最近 K 轮未被覆盖消息（supersededByBatch == null）；
 *    1 轮 ≈ user + assistant 两条消息，最近 K 轮 = 最近 K * 2 条未覆盖消息。
 *
 * 预算 = contextWindow - maxResponseTokens - 5% 安全余量；超预算时从最旧原文
 * 开始丢弃（先非 pinned，后 pinned）并记录到 droppedMessageIds。
 */
@Singleton
class ContextWindowManager @Inject constructor(
    private val tokenEstimator: TokenEstimator
) {

    fun build(
        globalInstruction: String,
        personaSystemPrompt: String,
        sessionPrompt: String,
        summaryBatches: List<CompactionBatchEntity>,
        messages: List<MessageEntity>,
        recentTurnsK: Int,
        contextWindow: Int,
        maxResponseTokens: Int,
        model: String = ""
    ): BuiltContext {
        val budget = budget(contextWindow, maxResponseTokens)

        // ---------- 持久层：全局指令 → 人格系统提示词 → 会话级提示词 ----------
        val persistent = listOf(globalInstruction, personaSystemPrompt, sessionPrompt)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")

        // ---------- 摘要层：各批次当前生效版本，summaryLevel 升序、createdAt 升序 ----------
        val summaryText = summaryBatches
            .filter { it.summaryContent.isNotBlank() }
            .sortedWith(compareBy({ it.summaryLevel }, { it.createdAt }, { it.id }))
            .joinToString("\n\n---\n\n") { it.summaryContent }

        // ---------- 原文层：pinned + 最近 K 轮未被覆盖消息 ----------
        val uncovered = messages.filter { it.supersededByBatch == null }
        val recentIds: Set<Long> = uncovered
            .filter { !it.pinned }
            .takeLast(recentTurnsK.coerceAtLeast(0) * MESSAGES_PER_TURN)
            .mapTo(HashSet()) { it.id }
        // 保持原始（createdAt,id 升序）顺序
        val raw = uncovered.filter { it.pinned || it.id in recentIds }

        val systemMessages = buildList {
            if (persistent.isNotBlank()) add(ApiMessage("system", persistent))
            if (summaryText.isNotBlank()) add(ApiMessage("system", "【上下文摘要】\n$summaryText"))
        }
        val modelForEstimate = model
        var used = systemMessages.sumOf { tokenEstimator.estimate(it.content, modelForEstimate) } +
            raw.sumOf { tokenEstimator.estimate(it.content, modelForEstimate) }

        // ---------- 超预算：从最旧原文开始丢弃并记录 ----------
        val kept = raw.toMutableList()
        val dropped = mutableListOf<Long>()
        val dropOrder = kept.filter { !it.pinned } + kept.filter { it.pinned } // 先丢非 pinned 的最旧，再丢 pinned 的最旧
        for (m in dropOrder) {
            if (used <= budget) break
            if (kept.removeAll { it.id == m.id }) {
                used -= tokenEstimator.estimate(m.content, modelForEstimate)
                dropped += m.id
            }
        }

        val finalMessages = systemMessages + kept.map { ApiMessage(it.role, it.content) }
        return BuiltContext(
            messages = finalMessages,
            usedTokens = used,
            budgetTokens = budget,
            droppedMessageIds = dropped,
            overBudget = used > budget
        )
    }

    companion object {
        /** 1 轮 ≈ user + assistant 两条消息 */
        const val MESSAGES_PER_TURN: Int = 2

        /** 预算 = contextWindow - maxResponseTokens - 5% 安全余量（按 contextWindow 的 5%） */
        fun budget(contextWindow: Int, maxResponseTokens: Int): Int =
            (contextWindow - maxResponseTokens - (contextWindow * 0.05f)).toInt().coerceAtLeast(0)
    }
}
