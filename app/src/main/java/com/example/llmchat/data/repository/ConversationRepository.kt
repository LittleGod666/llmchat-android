package com.example.llmchat.data.repository

import com.example.llmchat.data.local.dao.ConversationDao
import com.example.llmchat.data.local.dao.MessageDao
import com.example.llmchat.data.local.entity.ConversationEntity
import com.example.llmchat.data.local.entity.MessageEntity
import com.example.llmchat.di.IoDispatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

/**
 * 会话列表条目：会话实体 + 末条消息预览（供 ui/conversations 使用）
 */
data class ConversationListItem(
    val conversation: ConversationEntity,
    val lastMessage: MessageEntity?
)

/**
 * 会话与消息仓库（契约 §7，T3 归属）：
 * - 会话/消息 CRUD（suspend + Flow）
 * - 新建会话（可带 personaId / providerId / model）
 * - 会话列表 observeAll（置顶优先，排序由 ConversationDao 完成）
 * - 搜索（标题走 ConversationDao.observeSearch 的 LIKE；消息内容补搜见 observeSearch）
 * - 置顶 / 归档切换、自动标题（首条用户消息截断 20 字）、touch(updatedAt)
 * - 导出会话为 Markdown 与 JSON（含消息与 supersededByBatch 元数据，字符串拼装在仓库内完成）
 * - 删除会话 / 消息
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ConversationRepository @Inject constructor(
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    @IoDispatcher private val io: CoroutineDispatcher
) {

    /** 消息写入版本号：驱动会话列表预览刷新（消息变化时 observeAll 不会重发） */
    private val messageVersion = MutableStateFlow(0L)

    private fun bumpMessageVersion() {
        messageVersion.value = messageVersion.value + 1
    }

    // ==================== 观察 ====================

    /** 全部会话（pinned DESC, updatedAt DESC，置顶优先由 DAO 保证） */
    fun observeAll(): Flow<List<ConversationEntity>> = conversationDao.observeAll()

    /** 单个会话 */
    fun observeConversation(id: Long): Flow<ConversationEntity?> = conversationDao.observeById(id)

    /** 会话内消息（ChatViewModel 的消息列表 StateFlow 数据源） */
    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>> =
        messageDao.observeByConversation(conversationId)

    /** 会话列表 + 末条消息预览（置顶优先） */
    fun observeListItems(): Flow<List<ConversationListItem>> =
        combine(conversationDao.observeAll(), messageVersion) { list, _ -> list }
            .mapLatest { convs -> convs.map { it.toListItem() } }

    /**
     * 搜索：标题命中走 ConversationDao.observeSearch（LIKE）；
     * 消息内容命中补搜（MessageDao 暂无 LIKE 查询，遍历各会话消息做包含匹配，
     * 见交付总结「契约差异」——建议 lead 在 MessageDao 增加内容 LIKE 查询后替换此处）。
     * 空查询等价于 observeListItems。
     */
    fun observeSearch(q: String): Flow<List<ConversationListItem>> {
        val query = q.trim()
        if (query.isEmpty()) return observeListItems()
        return combine(
            conversationDao.observeSearch(query),
            conversationDao.observeAll(),
            messageVersion
        ) { titleHits, all, _ -> titleHits.map { it.id }.toSet() to all }
            .mapLatest { (titleIds, all) ->
                val hitIds = titleIds.toMutableSet()
                all.forEach { c ->
                    if (c.id !in hitIds) {
                        val msgs = messageDao.observeByConversation(c.id).first()
                        if (msgs.any { it.content.contains(query, ignoreCase = true) }) hitIds += c.id
                    }
                }
                all.filter { it.id in hitIds }.map { it.toListItem() }
            }
    }

    private suspend fun ConversationEntity.toListItem(): ConversationListItem =
        ConversationListItem(this, messageDao.latestByConversation(id))

    // ==================== 会话 CRUD ====================

    /** 新建会话（可带 personaId / providerId / model） */
    suspend fun createConversation(
        title: String = "新会话",
        personaId: Long? = null,
        providerId: Long? = null,
        model: String = "",
        paramsJson: String = "{}",
        contextConfigJson: String = "{}"
    ): Long = withContext(io) {
        val now = System.currentTimeMillis()
        conversationDao.insert(
            ConversationEntity(
                title = title,
                personaId = personaId,
                providerId = providerId,
                model = model,
                paramsJson = paramsJson,
                contextConfigJson = contextConfigJson,
                createdAt = now,
                updatedAt = now
            )
        )
    }

    /** 重命名会话 */
    suspend fun renameConversation(id: Long, title: String) = withContext(io) {
        val c = conversationDao.observeById(id).first() ?: return@withContext
        conversationDao.update(c.copy(title = title, updatedAt = System.currentTimeMillis()))
    }

    /** 刷新会话时间（消息更新后调用） */
    suspend fun touch(id: Long, updatedAt: Long = System.currentTimeMillis()) = withContext(io) {
        conversationDao.touch(id, updatedAt)
    }

    /** 置顶切换 */
    suspend fun togglePinned(id: Long) = withContext(io) {
        val c = conversationDao.observeById(id).first() ?: return@withContext
        conversationDao.update(c.copy(pinned = !c.pinned, updatedAt = System.currentTimeMillis()))
    }

    /** 归档切换 */
    suspend fun toggleArchived(id: Long) = withContext(io) {
        val c = conversationDao.observeById(id).first() ?: return@withContext
        conversationDao.update(c.copy(archived = !c.archived, updatedAt = System.currentTimeMillis()))
    }

    /** 删除会话及其全部消息 */
    suspend fun deleteConversation(id: Long) = withContext(io) {
        val c = conversationDao.observeById(id).first() ?: return@withContext
        messageDao.observeByConversation(id).first().forEach { messageDao.delete(it) }
        conversationDao.delete(c)
        bumpMessageVersion()
    }

    /**
     * 自动标题：首条用户消息截断 20 字。
     * 仅当标题为空或仍是默认标题（新会话/新对话）时生效。
     */
    suspend fun autoTitleFromFirstMessage(conversationId: Long, firstUserMessage: String) =
        withContext(io) {
            val c = conversationDao.observeById(conversationId).first() ?: return@withContext
            if (c.title.isNotBlank() && c.title != "新会话" && c.title != "新对话") return@withContext
            val oneLine = firstUserMessage.trim().replace(WHITESPACE_REGEX, " ")
            val title = if (oneLine.length <= AUTO_TITLE_MAX) oneLine
            else oneLine.take(AUTO_TITLE_MAX) + "…"
            conversationDao.update(
                c.copy(title = title.ifBlank { "新会话" }, updatedAt = System.currentTimeMillis())
            )
        }

    // ==================== 消息 CRUD ====================

    suspend fun insertMessage(entity: MessageEntity): Long = withContext(io) {
        val id = messageDao.insert(entity)
        bumpMessageVersion()
        id
    }

    suspend fun updateMessage(entity: MessageEntity) = withContext(io) {
        messageDao.update(entity)
        bumpMessageVersion()
    }

    suspend fun deleteMessage(entity: MessageEntity) = withContext(io) {
        messageDao.delete(entity)
        bumpMessageVersion()
    }

    suspend fun getMessage(id: Long): MessageEntity? = withContext(io) {
        messageDao.observeById(id).first()
    }

    /** 会话内最新一条消息（重新生成时判断末条是否 assistant） */
    suspend fun latestMessage(conversationId: Long): MessageEntity? = withContext(io) {
        messageDao.latestByConversation(conversationId)
    }

    // ==================== 导出 ====================

    /**
     * 导出会话为 Markdown（字符串拼装在仓库内完成）。
     * 含每条消息的状态元数据：已编辑 / 已停止 / 出错 / 压缩批次 #N 覆盖（supersededByBatch）。
     */
    suspend fun exportMarkdown(conversationId: Long): String = withContext(io) {
        val conv = conversationDao.observeById(conversationId).first() ?: return@withContext ""
        val msgs = messageDao.observeByConversation(conversationId).first()
        buildString {
            appendLine("# ${conv.title}")
            appendLine()
            appendLine("- 导出时间：${formatTime(System.currentTimeMillis())}")
            appendLine("- 会话 ID：${conv.id}")
            if (conv.model.isNotBlank()) appendLine("- 模型：${conv.model}")
            appendLine("- 创建时间：${formatTime(conv.createdAt)}")
            appendLine("- 更新时间：${formatTime(conv.updatedAt)}")
            appendLine("- 消息数：${msgs.size}")
            appendLine()
            appendLine("---")
            msgs.forEach { m ->
                appendLine()
                val roleLabel = when (m.role) {
                    "user" -> "用户"
                    "assistant" -> "助手"
                    else -> "系统"
                }
                val flags = buildList {
                    if (m.rawJson?.contains("\"edited\"") == true) add("已编辑")
                    if (m.status == "stopped") add("已停止")
                    if (m.status == "error") add("出错")
                    m.supersededByBatch?.let { add("压缩批次 #$it 覆盖") }
                }
                append("## $roleLabel · ${formatTime(m.createdAt)}")
                if (flags.isNotEmpty()) append("（${flags.joinToString("、")}）")
                appendLine()
                appendLine()
                appendLine(m.content)
                if (m.error != null) {
                    appendLine()
                    appendLine("> 错误：${m.error}")
                }
            }
        }
    }

    /**
     * 导出会话为 JSON（字符串拼装在仓库内完成）。
     * messages 内含 supersededByBatch / status / rawJson 等元数据。
     */
    suspend fun exportJson(conversationId: Long): String = withContext(io) {
        val conv = conversationDao.observeById(conversationId).first() ?: return@withContext ""
        val msgs = messageDao.observeByConversation(conversationId).first()
        buildString {
            appendLine("{")
            appendLine("  \"conversation\": {")
            appendLine("    \"id\": ${conv.id},")
            appendLine("    \"title\": ${jsonString(conv.title)},")
            appendLine("    \"personaId\": ${conv.personaId ?: "null"},")
            appendLine("    \"providerId\": ${conv.providerId ?: "null"},")
            appendLine("    \"model\": ${jsonString(conv.model)},")
            appendLine("    \"pinned\": ${conv.pinned},")
            appendLine("    \"archived\": ${conv.archived},")
            appendLine("    \"createdAt\": ${conv.createdAt},")
            appendLine("    \"updatedAt\": ${conv.updatedAt}")
            appendLine("  },")
            appendLine("  \"messages\": [")
            msgs.forEachIndexed { i, m ->
                appendLine("    {")
                appendLine("      \"id\": ${m.id},")
                appendLine("      \"role\": ${jsonString(m.role)},")
                appendLine("      \"content\": ${jsonString(m.content)},")
                appendLine("      \"tokenEstimate\": ${m.tokenEstimate},")
                appendLine("      \"status\": ${jsonString(m.status)},")
                appendLine("      \"error\": ${m.error?.let { jsonString(it) } ?: "null"},")
                appendLine("      \"pinned\": ${m.pinned},")
                appendLine("      \"supersededByBatch\": ${m.supersededByBatch ?: "null"},")
                appendLine("      \"rawJson\": ${m.rawJson?.let { jsonString(it) } ?: "null"},")
                appendLine("      \"createdAt\": ${m.createdAt}")
                append("    }")
                appendLine(if (i < msgs.size - 1) "," else "")
            }
            appendLine("  ],")
            appendLine("  \"exportedAt\": ${System.currentTimeMillis()}")
            appendLine("}")
        }
    }

    /** JSON 字符串转义（不依赖三方库） */
    private fun jsonString(s: String): String = buildString {
        append('"')
        s.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append("\\u" + ch.code.toString(16).padStart(4, '0')) else append(ch)
            }
        }
        append('"')
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")
        private const val AUTO_TITLE_MAX = 20

        /** 统一时间显示格式（契约 §9：yyyy-MM-dd HH:mm） */
        fun formatTime(millis: Long): String =
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
    }
}
