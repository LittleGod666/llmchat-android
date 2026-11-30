package com.example.llmchat.context

import com.example.llmchat.data.local.entity.CompactionBatchEntity
import com.example.llmchat.data.local.entity.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ContextWindowManager 三层装配纯 JVM 单元测试。
 * 被测对象构造：ContextWindowManager(TokenEstimator(null))。
 */
class ContextWindowManagerTest {

    private val manager = ContextWindowManager(TokenEstimator(null))

    private fun msg(
        id: Long,
        content: String,
        pinned: Boolean = false,
        supersededByBatch: Long? = null,
        createdAt: Long = id * 1000
    ) = MessageEntity(
        id = id,
        conversationId = 1L,
        role = if (id % 2L == 0L) "assistant" else "user",
        content = content,
        pinned = pinned,
        supersededByBatch = supersededByBatch,
        createdAt = createdAt
    )

    private fun batch(
        id: Long,
        content: String,
        level: Int = 0,
        createdAt: Long = id * 1000,
        userEdited: Boolean = false
    ) = CompactionBatchEntity(
        id = id,
        conversationId = 1L,
        summaryContent = content,
        summaryLevel = level,
        coveredMsgFrom = 0,
        coveredMsgTo = 0,
        userEdited = userEdited,
        createdAt = createdAt,
        updatedAt = createdAt
    )

    // ---------- 预算公式 ----------

    @Test
    fun `预算 = contextWindow - maxResponseTokens - 5% 安全余量`() {
        // 65536 - 4096 - 3276.8 → 58163
        assertEquals(58163, ContextWindowManager.budget(65536, 4096))
    }

    @Test
    fun `预算不为负`() {
        assertEquals(0, ContextWindowManager.budget(100, 4096))
    }

    // ---------- 三层装配顺序 ----------

    @Test
    fun `三层顺序 持久层system在前 摘要层system居中 原文层在后`() {
        val result = manager.build(
            globalInstruction = "全局指令",
            personaSystemPrompt = "人格提示词",
            sessionPrompt = "会话提示词",
            summaryBatches = listOf(batch(1, "摘要内容")),
            messages = listOf(msg(1, "用户原文"), msg(2, "助手原文")),
            recentTurnsK = 6,
            contextWindow = 65536,
            maxResponseTokens = 4096
        )
        val list = result.messages
        // 2 条 system + 2 条原文
        assertEquals(4, list.size)
        assertEquals("system", list[0].role)
        assertEquals("system", list[1].role)
        // 持久层拼接顺序：全局指令 → 人格 → 会话提示词
        val persistent = list[0].content
        assertTrue(persistent.indexOf("全局指令") < persistent.indexOf("人格提示词"))
        assertTrue(persistent.indexOf("人格提示词") < persistent.indexOf("会话提示词"))
        // 摘要层带【上下文摘要】前缀
        assertTrue(list[1].content.contains("【上下文摘要】"))
        assertTrue(list[1].content.contains("摘要内容"))
        // 原文层保持原有顺序
        assertEquals("用户原文", list[2].content)
        assertEquals("助手原文", list[3].content)
    }

    @Test
    fun `持久层三段都为空时不产生 system 消息`() {
        val result = manager.build(
            globalInstruction = "", personaSystemPrompt = "", sessionPrompt = "",
            summaryBatches = emptyList(),
            messages = listOf(msg(1, "你好")),
            recentTurnsK = 6,
            contextWindow = 65536,
            maxResponseTokens = 4096
        )
        assertEquals(1, result.messages.size)
        assertEquals("你好", result.messages[0].content)
    }

    // ---------- 摘要层 ----------

    @Test
    fun `摘要层按 summaryLevel 与 createdAt 升序拼接并以 --- 分隔`() {
        val result = manager.build(
            globalInstruction = "", personaSystemPrompt = "", sessionPrompt = "",
            summaryBatches = listOf(
                batch(2, "高层级摘要", level = 1, createdAt = 2000),
                batch(1, "低层级摘要", level = 0, createdAt = 1000)
            ),
            messages = emptyList(),
            recentTurnsK = 6,
            contextWindow = 65536,
            maxResponseTokens = 4096
        )
        val summary = result.messages.single().content
        assertTrue(summary.indexOf("低层级摘要") < summary.indexOf("高层级摘要"))
        assertTrue(summary.contains("---"))
    }

    @Test
    fun `摘要层包含用户编辑版为当前生效版本`() {
        // batch.summaryContent 永远是当前生效版本（用户编辑后即用户版）
        val result = manager.build(
            globalInstruction = "", personaSystemPrompt = "", sessionPrompt = "",
            summaryBatches = listOf(batch(1, "用户编辑后的摘要", userEdited = true)),
            messages = emptyList(),
            recentTurnsK = 6,
            contextWindow = 65536,
            maxResponseTokens = 4096
        )
        assertTrue(result.messages.single().content.contains("用户编辑后的摘要"))
    }

    // ---------- 原文层 ----------

    @Test
    fun `原文层 pinned 保留且只取最近 K 轮未覆盖消息`() {
        val messages = (1L..10L).map { msg(it, "消息$it") } +
            msg(100, "关键消息", pinned = true, createdAt = 0)
        val result = manager.build(
            globalInstruction = "", personaSystemPrompt = "", sessionPrompt = "",
            summaryBatches = emptyList(),
            messages = messages,
            recentTurnsK = 2, // 最近 2 轮 = 4 条
            contextWindow = 65536,
            maxResponseTokens = 4096
        )
        val contents = result.messages.map { it.content }
        // 最近 4 条（id 7..10）+ pinned
        assertTrue(contents.contains("消息7") && contents.contains("消息10"))
        assertFalse(contents.contains("消息6"))
        assertTrue(contents.contains("关键消息"))
    }

    @Test
    fun `被压缩覆盖的消息不进原文层`() {
        val result = manager.build(
            globalInstruction = "", personaSystemPrompt = "", sessionPrompt = "",
            summaryBatches = listOf(batch(1, "已覆盖内容的摘要")),
            messages = listOf(
                msg(1, "旧消息", supersededByBatch = 1),
                msg(2, "新消息")
            ),
            recentTurnsK = 6,
            contextWindow = 65536,
            maxResponseTokens = 4096
        )
        val contents = result.messages.map { it.content }
        assertFalse(contents.contains("旧消息"))
        assertTrue(contents.contains("新消息"))
    }

    @Test
    fun `pinned 消息即使超出 K 轮也保留`() {
        val messages = (1L..20L).map { msg(it, "消息$it") } +
            msg(200, "置顶消息", pinned = true, createdAt = 0)
        val result = manager.build(
            globalInstruction = "", personaSystemPrompt = "", sessionPrompt = "",
            summaryBatches = emptyList(),
            messages = messages,
            recentTurnsK = 1, // 只取最近 2 条
            contextWindow = 65536,
            maxResponseTokens = 4096
        )
        val contents = result.messages.map { it.content }
        assertTrue(contents.contains("置顶消息"))
        assertTrue(contents.contains("消息19") && contents.contains("消息20"))
    }

    // ---------- 超预算丢弃 ----------

    @Test
    fun `超预算从最旧非 pinned 开始丢弃并记录`() {
        val longContent = "中".repeat(100) // ≈100 token
        val messages = (1L..4L).map { msg(it, longContent) } +
            msg(5, longContent, pinned = true, createdAt = 0)
        val result = manager.build(
            globalInstruction = "", personaSystemPrompt = "", sessionPrompt = "",
            summaryBatches = emptyList(),
            messages = messages,
            recentTurnsK = 10,
            contextWindow = 250,
            maxResponseTokens = 10 // 预算 = 250-10-12.5 = 227
        )
        // 500 token > 227：丢最旧非 pinned（1、2、3），剩 200 ≤ 227
        assertEquals(listOf(1L, 2L, 3L), result.droppedMessageIds)
        assertEquals(2, result.messages.size) // 只剩消息4 + pinned
        assertTrue(result.usedTokens <= result.budgetTokens)
        assertFalse(result.overBudget)
    }

    @Test
    fun `pinned 在非 pinned 之后才被丢弃`() {
        val longContent = "中".repeat(100)
        val result = manager.build(
            globalInstruction = "", personaSystemPrompt = "", sessionPrompt = "",
            summaryBatches = emptyList(),
            messages = listOf(
                msg(1, longContent),
                msg(2, longContent, pinned = true, createdAt = 0)
            ),
            recentTurnsK = 10,
            contextWindow = 110,
            maxResponseTokens = 10 // 预算 = 110-10-5.5 = 94，两条 100 token 都保不住
        )
        // 200 > 94：先丢非 pinned（1），仍超预算才丢 pinned（2）；顺序即证明 pinned 后丢
        assertEquals(listOf(1L, 2L), result.droppedMessageIds)
    }
}
