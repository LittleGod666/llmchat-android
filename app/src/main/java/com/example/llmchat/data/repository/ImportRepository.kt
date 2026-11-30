package com.example.llmchat.data.repository

import com.example.llmchat.data.import.ImportParser
import com.example.llmchat.data.import.ParsedConversation
import com.example.llmchat.data.local.entity.MessageEntity
import com.example.llmchat.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 会话导入仓储（计划 3.2）：解析 → 实体转换 → 落库。
 * 消息保留原时间轴，senderName 存入 rawJson 元数据；预压缩由 ImportConversation 编排。
 */
@Singleton
class ImportRepository @Inject constructor(
    private val conversationRepository: ConversationRepository,
    @IoDispatcher private val io: CoroutineDispatcher
) {

    /** 解析文件字节为统一中间模型（UTF-8；JSON/TXT 自动判别） */
    suspend fun parse(fileName: String, bytes: ByteArray): ParsedConversation = withContext(io) {
        val text = bytes.toString(Charsets.UTF_8)
        ImportParser.parse(fileName, text)
    }

    /**
     * 落库：新建会话 + 逐条插入消息。
     * @param sourceFormat 写入 contextConfigJson 供溯源（json/txt）
     * @return conversationId 与插入条数
     */
    suspend fun persist(
        parsed: ParsedConversation,
        fileName: String,
        preCompacted: Boolean = false
    ): Pair<Long, Int> = withContext(io) {
        val now = System.currentTimeMillis()
        val configJson = buildString {
            append("{\"importedFrom\":")
            append(jsonEscape(fileName))
            append(",\"importedAt\":").append(now)
            append(",\"sourceFormat\":\"").append(parsed.sourceFormat).append('"')
            if (preCompacted) append(",\"importPreCompacted\":true")
            append('}')
        }
        val convId = conversationRepository.createConversation(
            title = parsed.title.ifBlank { "导入会话" },
            contextConfigJson = configJson
        )
        var count = 0
        for (m in parsed.messages) {
            val createdAt = m.createdAt ?: now
            val raw = m.senderName?.let { """{"src":"${jsonEscape(it)}"}""" }
            conversationRepository.insertMessage(
                MessageEntity(
                    conversationId = convId,
                    role = m.role,
                    content = m.text,
                    tokenEstimate = 0,
                    status = "done",
                    createdAt = createdAt,
                    rawJson = raw
                )
            )
            count++
        }
        conversationRepository.touch(convId, now)
        convId to count
    }

    private fun jsonEscape(s: String): String = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }
}
