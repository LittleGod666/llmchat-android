package com.example.llmchat.context

import com.example.llmchat.data.local.entity.MessageEntity
import com.example.llmchat.data.provider.LlmProviderAdapter
import com.example.llmchat.domain.model.ApiMessage
import com.example.llmchat.domain.model.ChatRequest
import com.example.llmchat.domain.model.StreamChunk
import java.io.IOException
import java.net.SocketTimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/** 压缩引擎异常（携带已归类的中文错误文案） */
class CompactionException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** 单段结构化摘要产物 */
data class SegmentSummary(
    val content: String,
    val factsJson: String?,
    val degraded: Boolean
)

/**
 * 压缩引擎（契约 §8）：负责摘要生成的底层流程——
 * prompt 构造、调用 [LlmProviderAdapter.streamChat]、失败重试 2 次、
 * 仍失败降级「保头保尾截断」、factsJson 解析、分段、摘要合并调用，
 * 并维护「压缩进行中」状态（StateFlow）供 UI 禁用编辑。
 */
@Singleton
class CompactionEngine @Inject constructor(
    private val adapter: LlmProviderAdapter
) {

    // ---------- 压缩进行中标记（conversationId 集合） ----------
    private val _generatingConversations = MutableStateFlow<Set<Long>>(emptySet())
    val generatingConversations: StateFlow<Set<Long>> = _generatingConversations.asStateFlow()

    fun markGenerating(conversationId: Long, running: Boolean) {
        _generatingConversations.update {
            if (running) it + conversationId else it - conversationId
        }
    }

    // ---------- 分段：每段 turnsPerSegment 轮（1 轮 ≈ 2 条消息） ----------
    /** 把可压缩消息按轮次切成段（每段最多 turnsPerSegment * 2 条，按时间顺序） */
    fun segmentMessages(messages: List<MessageEntity>, turnsPerSegment: Int): List<List<MessageEntity>> {
        val size = (turnsPerSegment.coerceAtLeast(1)) * ContextWindowManager.MESSAGES_PER_TURN
        return messages.chunked(size)
    }

    // ---------- 单段结构化摘要（重试 2 次，仍失败降级保头保尾截断） ----------
    suspend fun summarizeSegment(
        segment: List<MessageEntity>,
        baseUrl: String,
        apiKey: String,
        model: String
    ): SegmentSummary {
        val userText = renderSegment(segment)
        repeat(MAX_ATTEMPTS) { attempt ->
            try {
                val output = chatOnce(baseUrl, apiKey, model, SUMMARY_SYSTEM_PROMPT, userText)
                val (content, factsJson) = parseModelOutput(output)
                return if (content.isBlank()) {
                    // 空输出视为失败，走降级
                    SegmentSummary(degradeTruncate(segment), null, true)
                } else {
                    SegmentSummary(content, factsJson, false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 失败重试 2 次（共 3 次尝试），指数退避
                if (attempt < MAX_ATTEMPTS - 1) delay(1000L shl attempt)
            }
        }
        // 仍失败 → 降级「保头保尾截断」
        return SegmentSummary(degradeTruncate(segment), null, true)
    }

    // ---------- 摘要的摘要（MergeSummary 用；失败重试 2 次后抛出） ----------
    suspend fun mergeSummaries(
        contents: List<String>,
        baseUrl: String,
        apiKey: String,
        model: String
    ): String {
        val userText = contents.mapIndexed { i, s -> "摘要${i + 1}：\n$s" }.joinToString("\n\n")
        var lastError: Exception? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            try {
                val output = chatOnce(baseUrl, apiKey, model, MERGE_SYSTEM_PROMPT, userText)
                if (output.isNotBlank()) return output.trim()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (attempt < MAX_ATTEMPTS - 1) delay(1000L shl attempt)
            }
        }
        throw CompactionException("合并摘要失败：${mapError(lastError)}", lastError)
    }

    // ---------- 降级「保头保尾截断」：保留前 3 条 + 最近消息 ----------
    fun degradeTruncate(segment: List<MessageEntity>): String {
        val head = segment.take(3)
        val tail = if (segment.size > 5) segment.takeLast(2) else emptyList() // 与头部重叠则不重复
        return buildString {
            appendLine(DEGRADED_PREFIX)
            head.forEach { appendLine("- ${roleLabel(it.role)}：${it.content.take(200)}") }
            if (tail.isNotEmpty()) {
                appendLine("……")
                tail.forEach { appendLine("- ${roleLabel(it.role)}：${it.content.take(200)}") }
            }
        }.trimEnd()
    }

    // ---------- 模型输出解析：正文 + factsJson（【facts】标记后取 JSON 数组） ----------
    /** 返回 (摘要正文, factsJson 数组字符串或 null) */
    fun parseModelOutput(output: String): Pair<String, String?> {
        val marker = FACTS_MARKER
        val idx = output.lastIndexOf(marker)
        if (idx < 0) return output.trim() to null
        val content = output.substring(0, idx).trim()
        val tail = output.substring(idx + marker.length)
        val start = tail.indexOf('[')
        val end = tail.lastIndexOf(']')
        if (start < 0 || end <= start) return content to null
        val jsonText = tail.substring(start, end + 1)
        val ok = runCatching { Json.parseToJsonElement(jsonText) is JsonArray }.getOrDefault(false)
        return content to if (ok) jsonText else null
    }

    // ---------- 内部：一次模型调用 ----------
    private suspend fun chatOnce(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userText: String
    ): String {
        val sb = StringBuilder()
        adapter.streamChat(
            baseUrl = baseUrl,
            apiKey = apiKey,
            request = ChatRequest(
                messages = listOf(
                    ApiMessage("system", systemPrompt),
                    ApiMessage("user", userText)
                ),
                model = model,
                temperature = 0.2
            )
        ).collect { chunk ->
            when (chunk) {
                is StreamChunk.Delta -> sb.append(chunk.text)
                is StreamChunk.Done -> Unit
                is StreamChunk.Error -> throw CompactionException(mapHttpError(chunk.httpCode, chunk.message))
            }
        }
        return sb.toString()
    }

    private fun renderSegment(segment: List<MessageEntity>): String = buildString {
        segment.forEach { m ->
            appendLine("[${roleLabel(m.role)}] ${m.content.take(4000)}")
        }
    }

    private fun roleLabel(role: String): String = when (role) {
        "user" -> "用户"
        "assistant" -> "助手"
        "system" -> "系统"
        else -> role
    }

    /** 错误分类文案（契约 §9） */
    private fun mapHttpError(httpCode: Int, message: String): String = when (httpCode) {
        401 -> "API Key 无效"
        429 -> "请求限流，已退避重试"
        else -> message.ifBlank { "请求失败（HTTP $httpCode）" }
    }

    private fun mapError(e: Exception?): String = when (e) {
        is SocketTimeoutException -> "连接超时"
        is IOException -> "网络不可用"
        is CompactionException -> e.message ?: "压缩失败"
        else -> e?.message ?: "未知错误"
    }

    companion object {
        /** 1 次 + 重试 2 次 */
        const val MAX_ATTEMPTS: Int = 3

        /** 结构化摘要固定小标题（prompt 与解析共用） */
        val SUMMARY_SECTIONS: List<String> = listOf(
            "关键事实", "结论与决定", "用户偏好与约束", "代码与文件状态", "未决问题"
        )

        const val FACTS_MARKER: String = "【facts】"
        const val DEGRADED_PREFIX: String = "[已降级压缩]"

        val SUMMARY_SYSTEM_PROMPT: String = """
            你是上下文压缩助手。请把给定的对话片段压缩成结构化摘要，必须且只使用以下五个小标题（每条一行，以「- 」开头，无内容写「无」）：
            关键事实：
            结论与决定：
            用户偏好与约束：
            代码与文件状态：
            未决问题：
            只保留对后续对话有用的信息，忠实原文，不要杜撰。
            然后另起一行输出「$FACTS_MARKER」，并在其后输出一个 JSON 数组：从事实清单中抽取实体、数值、代码符号、决定、待办，
            每个元素形如 {"fact":"事实文本","type":"entity|number|code|decision|todo"}。不要输出 JSON 以外的多余说明。
        """.trimIndent()

        val MERGE_SYSTEM_PROMPT: String = """
            你是上下文压缩助手。请把多条历史摘要合并成一条更高层级的摘要（摘要的摘要），必须且只使用以下五个小标题（每条一行，以「- 」开头，无内容写「无」）：
            关键事实：
            结论与决定：
            用户偏好与约束：
            代码与文件状态：
            未决问题：
            保留所有仍然重要的信息，去重、按重要性归并，忠实原文，不要杜撰。
        """.trimIndent()
    }
}
