package com.example.llmchat.data.import

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * 会话导入解析器（计划 3.1）：
 * - JSON：AstrBot 风格导出（session/llm_conversation/attachments/messages，content 为内嵌 JSON 字符串）；
 * - TXT/MD：大段对话文字的行级启发式解析（说话人前缀 + 多行归并 + 时间戳剥离）。
 * 两种来源统一输出 [ParsedConversation]，供 ImportRepository 落库。
 */

/** 统一中间模型 */
data class ParsedConversation(
    val title: String,
    val messages: List<ParsedMessage>,
    val sourceFormat: String // "json" | "txt"
)

data class ParsedMessage(
    val role: String, // "user" | "assistant"
    val text: String,
    val createdAt: Long?, // 毫秒；null = 用导入时刻
    val senderName: String?
)

/** 内嵌 content 解析用的宽松 Json */
private val INNER_JSON = Json { ignoreUnknownKeys = true; isLenient = true }

/** 顶层 DTO（字段名与参考文件逐字对齐） */
@Serializable
private data class ImportFileDto(
    val session: ImportSessionDto? = null,
    @SerialName("llm_conversation") val llmConversation: ImportLlmConvDto? = null,
    val attachments: Map<String, ImportAttachmentDto>? = null,
    val messages: List<ImportMessageDto> = emptyList()
)

@Serializable
private data class ImportSessionDto(
    @SerialName("display_name") val displayName: String = "",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("session_id") val sessionId: String = "",
    val creator: String = ""
)

@Serializable
private data class ImportLlmConvDto(
    @SerialName("conversation_id") val conversationId: String = "",
    @SerialName("token_usage") val tokenUsage: Int = 0
)

@Serializable
private data class ImportAttachmentDto(
    @SerialName("attachment_id") val attachmentId: String = "",
    val path: String = "",
    val type: String = "",
    @SerialName("mime_type") val mimeType: String = ""
)

@Serializable
private data class ImportMessageDto(
    val id: Long = 0,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("sender_id") val senderId: String = "",
    @SerialName("sender_name") val senderName: String = "",
    val content: String = ""
)

object ImportParser {

    /**
     * 按内容自动判别格式：以 '{' 开头视为 JSON，否则按 TXT 解析。
     * 文件名仅作兜底提示与标题。
     */
    fun parse(fileName: String, text: String): ParsedConversation =
        if (text.trimStart().startsWith('{')) parseJson(fileName, text) else parseTxt(fileName, text)

    // ==================== JSON ====================

    private fun parseJson(fileName: String, text: String): ParsedConversation {
        val doc = INNER_JSON.decodeFromString<ImportFileDto>(text)
        val attachments = doc.attachments.orEmpty()
        val messages = mutableListOf<ParsedMessage>()
        for (raw in doc.messages) {
            val ts = parseTimestamp(raw.createdAt)
            val inner = runCatching { INNER_JSON.parseToJsonElement(raw.content) }.getOrNull()
            if (inner !is JsonObject) {
                // content 不是结构化 JSON：按 sender 归角色，原样导入（不丢消息）
                messages += ParsedMessage(
                    role = if (raw.senderId == "bot") "assistant" else "user",
                    text = raw.content,
                    createdAt = ts,
                    senderName = raw.senderName.ifBlank { raw.senderId }
                )
                continue
            }
            val innerType = inner["type"]?.jsonPrimitive?.contentOrNull ?: ""
            val role = if (innerType == "user") "user"
                else if (innerType == "bot") "assistant"
                else if (raw.senderId == "bot") "assistant"
                else "user"
            val sb = StringBuilder()
            val segments = inner["message"] as? JsonArray
            segments?.forEach { segEl ->
                val seg = segEl as? JsonObject ?: return@forEach
                when (seg["type"]?.jsonPrimitive?.contentOrNull) {
                    "plain" -> {
                        sb.append(seg["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    }
                    "tool_call" -> {
                        // AstrBot 的 tool_call 即 bot 发言：取 args.messages[].plain 并入正文
                        val calls = seg["tool_calls"] as? JsonArray ?: return@forEach
                        calls.forEach { callEl ->
                            val call = callEl as? JsonObject ?: return@forEach
                            val name = call["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            val args = call["args"] as? JsonObject
                            val outs = args?.get("messages") as? JsonArray
                            if (sb.isNotEmpty()) sb.append('\n')
                            if (name.isNotBlank()) sb.append("〔工具:$name〕")
                            outs?.forEach { o ->
                                val oObj = o as? JsonObject ?: return@forEach
                                if (oObj["type"]?.jsonPrimitive?.contentOrNull == "plain") {
                                    sb.append(oObj["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
                                }
                            }
                        }
                    }
                    "file" -> {
                        val attachId = seg["attachment_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val fileNameSeg = seg["filename"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val resolved = fileNameSeg.ifBlank {
                            attachments[attachId]?.path?.substringAfterLast('\\')?.substringAfterLast('/') ?: attachId
                        }
                        if (sb.isNotEmpty()) sb.append('\n')
                        sb.append("〔附件:$resolved〕")
                    }
                }
            }
            messages += ParsedMessage(
                role = role,
                text = sb.toString(),
                createdAt = ts,
                senderName = raw.senderName.ifBlank { raw.senderId }
            )
        }
        return ParsedConversation(
            title = doc.session?.displayName?.ifBlank { null } ?: fileName.removeSuffix(".json"),
            messages = messages,
            sourceFormat = "json"
        )
    }

    /** 时间戳宽松解析：yyyy-M-d H:m(:s)?(.fraction)?，小数按纳秒处理 */
    private fun parseTimestamp(raw: String): Long? {
        if (raw.isBlank()) return null
        val m = Regex("^(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})[ T](\\d{1,2}):(\\d{1,2})(?::(\\d{1,2}))?(?:\\.(\\d+))?")
            .find(raw.trim()) ?: return null
        return runCatching {
            val frac = m.groupValues[7].take(9).padEnd(9, '0')
            val ldt = java.time.LocalDateTime.of(
                m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                m.groupValues[4].toInt(), m.groupValues[5].toInt(),
                m.groupValues[6].ifBlank { "0" }.toInt(), if (frac.isBlank()) 0 else frac.toInt()
            )
            ldt.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()
    }

    // ==================== TXT ====================

    /** 行首时间戳（可带 []），如 2026-11-25 11:57:55 / 2026/11/25 11:57 */
    private val TS_REGEX = Regex("^\\[?(\\d{4}[-/]\\d{1,2}[-/]\\d{1,2})[ T](\\d{1,2}:\\d{2}(:\\d{2})?)\\]?\\s*")

    /** 常见 AI 名称（识别为 assistant） */
    private val BOT_NAMES = setOf(
        "bot", "ai", "assistant", "claude", "deepseek", "chatgpt", "gpt", "gemini",
        "kimi", "qwen", "glm", "grok", "robot", "机器人", "客服", "助手"
    )

    /** 说话人前缀提取：返回 (speaker, rest, 时间戳文本)；无前缀返回 null */
    private fun extractSpeaker(line: String): Triple<String, String, String?>? {
        var rest = line
        var ts: String? = null
        TS_REGEX.find(rest)?.let { m ->
            ts = "${m.groupValues[1]} ${m.groupValues[2]}"
            rest = rest.substring(m.value.length)
        }
        if (rest.isBlank()) return null
        // 名字: 文本 / 名字：文本
        Regex("^([^:\\[\\]【】\\-—~]{1,24})\\s*[:：]\\s*(.*)$").find(rest)?.let { m ->
            val speaker = m.groupValues[1].trim()
            if (speaker.isNotEmpty()) return Triple(speaker, m.groupValues[2], ts)
        }
        // [名字] 文本
        Regex("^\\[([^\\]]{1,24})\\]\\s*(.*)$").find(rest)?.let { m ->
            return Triple(m.groupValues[1].trim(), m.groupValues[2], ts)
        }
        // 【名字】 文本
        Regex("^【([^】]{1,24})】\\s*(.*)$").find(rest)?.let { m ->
            return Triple(m.groupValues[1].trim(), m.groupValues[2], ts)
        }
        // 名字 - 文本 / 名字 — 文本
        Regex("^([^-—]{1,24})\\s+[-—]\\s+(.*)$").find(rest)?.let { m ->
            val speaker = m.groupValues[1].trim()
            if (speaker.isNotEmpty()) return Triple(speaker, m.groupValues[2], ts)
        }
        return null
    }

    private fun resolveRole(speaker: String, firstSpeaker: String): String {
        val s = speaker.trim().lowercase()
        if (s in BOT_NAMES) return "assistant"
        return if (speaker == firstSpeaker) "user" else "assistant"
    }

    /** 解析文件时间戳 */
    private fun parseTxtTimestamp(ts: String): Long? {
        val normalized = ts.replace('/', '-')
        for (p in listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm")) {
            runCatching {
                val ldt = java.time.LocalDateTime.parse(normalized.trim(), java.time.format.DateTimeFormatter.ofPattern(p))
                return ldt.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
        }
        return null
    }

    private fun parseTxt(fileName: String, text: String): ParsedConversation {
        val lines = text.lines()
        val out = mutableListOf<ParsedMessage>()
        var firstSpeaker: String? = null
        var anyPrefix = false

        fun appendTo(role: String, textPart: String, ts: Long?, speaker: String?) {
            val last = out.lastOrNull()
            if (last != null && last.role == role) {
                out[out.size - 1] = last.copy(text = last.text + "\n" + textPart)
            } else {
                out += ParsedMessage(role, textPart, ts, speaker)
            }
        }

        for (rawLine in lines) {
            val line = rawLine.trimEnd()
            if (line.isBlank()) continue
            val extracted = extractSpeaker(line)
            if (extracted == null) {
                // 无前缀：归并到上一条消息；尚未有消息则作为 user 首条
                val ts = out.lastOrNull()?.createdAt
                if (out.isEmpty()) out += ParsedMessage("user", line, null, null)
                else appendTo(out.last().role, line, ts, out.last().senderName)
                continue
            }
            val (speaker, body, tsText) = extracted
            if (firstSpeaker == null) firstSpeaker = speaker
            anyPrefix = true
            val role = resolveRole(speaker, firstSpeaker!!)
            val ts = tsText?.let { parseTxtTimestamp(it) }
            if (body.isBlank()) {
                out += ParsedMessage(role, "", ts, speaker)
            } else {
                appendTo(role, body, ts, speaker)
            }
        }

        // 全篇无说话人前缀：整篇作为一条 user 消息（用户贴别人对话来续聊的兜底）
        if (!anyPrefix) {
            val whole = lines.filter { it.isNotBlank() }.joinToString("\n")
            return ParsedConversation(
                title = fileName.removeSuffix(".txt").removeSuffix(".md"),
                messages = listOf(ParsedMessage("user", whole, null, null)),
                sourceFormat = "txt"
            )
        }
        return ParsedConversation(
            title = fileName.removeSuffix(".txt").removeSuffix(".md"),
            messages = out.filter { it.text.isNotBlank() },
            sourceFormat = "txt"
        )
    }
}
