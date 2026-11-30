package com.example.llmchat.ui.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.llmchat.context.TokenEstimator
import com.example.llmchat.data.local.dao.PersonaDao
import com.example.llmchat.data.local.dao.ProviderDao
import com.example.llmchat.data.local.entity.MessageEntity
import com.example.llmchat.data.local.entity.ConversationEntity
import com.example.llmchat.data.local.SettingsDataStore
import com.example.llmchat.data.provider.LlmProviderAdapter
import com.example.llmchat.data.repository.ConversationRepository
import com.example.llmchat.data.repository.ProviderRepository
import com.example.llmchat.di.IoDispatcher
import com.example.llmchat.domain.model.ApiMessage
import com.example.llmchat.domain.model.ChatRequest
import com.example.llmchat.domain.model.StreamChunk
import com.example.llmchat.domain.usecase.BuildContext
import com.example.llmchat.domain.usecase.GenerateSummary
import com.example.llmchat.domain.usecase.MergeSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** 聊天界面状态 */
data class ChatUiState(
    val conversation: ConversationEntity? = null,
    /** 消息列表（含流式中的增量内容叠加） */
    val messages: List<MessageEntity> = emptyList(),
    val isGenerating: Boolean = false,
    val isCompacting: Boolean = false,
    /** 顶部 token 占用条：已用 token（TokenEstimator 估算） */
    val usedTokens: Int = 0,
    /** 顶部 token 占用条：预算 token */
    val budgetTokens: Int = 1
) {
    /** 已用 / 预算（0..1） */
    val tokenRatio: Float
        get() = if (budgetTokens <= 0) 0f else (usedTokens.toFloat() / budgetTokens).coerceIn(0f, 1f)
}

/**
 * 聊天 ViewModel（契约 §6：hiltViewModel() 在 ChatScreen 内部获取）。
 * 消息流来自 MessageDao.observeByConversation（经 ConversationRepository）；
 * 发送流程：插入 pending 消息 → 取会话绑定的 provider（ProviderRepository.decryptedKey + baseUrl）
 * → LlmProviderAdapter.streamChat SSE 流式 → 增量更新 assistant 消息（status=streaming）
 * → Done 时 status=done 落库，错误分类文案见 [classifyHttp] / [classifyError]。
 */
@HiltViewModel
class ChatViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ConversationRepository,
    private val providerRepository: ProviderRepository,      // T2：decryptedKey(id)
    private val providerDao: ProviderDao,                    // T1：读 baseUrl（ProviderRepository 的 CRUD 方法名未进契约，集中于此便于替换）
    private val personaDao: PersonaDao,                      // T1：人格兜底（providerId / model）
    private val adapter: LlmProviderAdapter,                 // T2：streamChat
    private val buildContext: BuildContext,                  // T4：三层装配（BuildContext use case）
    private val tokenEstimator: TokenEstimator,              // T4：token 估算
    private val generateSummary: GenerateSummary,            // T4：分段结构化摘要
    private val mergeSummary: MergeSummary,                  // T4：摘要的摘要
    private val settings: SettingsDataStore,                 // T1：预算 / 阈值 / 自动压缩开关
    private val json: Json,
    @IoDispatcher private val io: CoroutineDispatcher
) : ViewModel() {

    private val conversationId: Long = savedStateHandle["conversationId"] ?: 0L

    /** 消息列表 StateFlow（MessageDao.observeByConversation） */
    val messages: StateFlow<List<MessageEntity>> =
        repository.observeMessages(conversationId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val isGenerating = MutableStateFlow(false)
    private val isCompacting = MutableStateFlow(false)

    /** 流式增量内容叠加（减少落库频率：节流落库 + 内存叠加保证逐字渲染） */
    private val liveContent = MutableStateFlow<Map<Long, String>>(emptyMap())

    /** 一次性提示（压缩完成/失败等） */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice

    private data class Budget(
        val window: Int = 65536,
        val maxResponse: Int = 4096,
        val thresholdPct: Float = 0.75f,
        val autoCompact: Boolean = true
    )

    private val budgetFlow = MutableStateFlow(Budget())

    /** token 占用条数据源：BuildContext 三层装配的真实估算（usedTokens / budgetTokens） */
    private val tokenUsage = MutableStateFlow<Pair<Int, Int>?>(null)

    init {
        // 预算与压缩阈值来自 SettingsDataStore
        viewModelScope.launch {
            combine(
                settings.contextWindow,
                settings.maxResponseTokens,
                settings.compactionThresholdPct,
                settings.autoCompact
            ) { w, r, t, a -> Budget(w, r, t, a) }.collect { budgetFlow.value = it }
        }
        // token 占用：消息变化时用 BuildContext 重算（失败时保留估算兜底）
        viewModelScope.launch {
            repository.observeMessages(conversationId).collect {
                val built = runCatching { buildContext.build(conversationId) }.getOrNull()
                tokenUsage.value = built?.let { it.usedTokens to it.budgetTokens }
            }
        }
    }

    private data class Draft(
        val messages: List<MessageEntity>,
        val conversation: ConversationEntity?,
        val generating: Boolean,
        val compacting: Boolean
    )

    val uiState: StateFlow<ChatUiState> = combine(
        repository.observeMessages(conversationId),
        repository.observeConversation(conversationId),
        isGenerating,
        isCompacting,
        liveContent
    ) { msgs, conv, generating, compacting, live ->
        Draft(
            messages = msgs.map { m -> live[m.id]?.let { m.copy(content = it) } ?: m },
            conversation = conv,
            generating = generating,
            compacting = compacting
        )
    }.combine(budgetFlow) { draft, budget ->
        ChatUiState(
            conversation = draft.conversation,
            messages = draft.messages,
            isGenerating = draft.generating,
            isCompacting = draft.compacting,
            usedTokens = draft.messages
                .filter { it.supersededByBatch == null }
                .sumOf { estimateTokens(it.content) },
            // 预算 = contextWindow - maxResponseTokens - 5%（契约 §8）
            budgetTokens = ((budget.window * 0.95f) - budget.maxResponse).toInt().coerceAtLeast(1)
        )
    }.combine(tokenUsage) { state, usage ->
        // token 占用条数据源改为 BuildContext 的 usedTokens/budgetTokens（T6 集成）
        if (usage == null) state
        else state.copy(usedTokens = usage.first, budgetTokens = usage.second)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState())

    // ==================== 对外动作 ====================

    /** 发送：插入用户消息（done）→ 自动压缩检查 → 插入 pending 的 assistant 消息并流式生成 */
    fun send(text: String) {
        val content = text.trim()
        if (content.isEmpty() || isGenerating.value) return
        streamJob = viewModelScope.launch {
            repository.insertMessage(
                MessageEntity(
                    conversationId = conversationId,
                    role = "user",
                    content = content,
                    tokenEstimate = estimateTokens(content),
                    status = "done",
                    createdAt = System.currentTimeMillis()
                )
            )
            repository.touch(conversationId)
            repository.autoTitleFromFirstMessage(conversationId, content)
            maybeAutoCompact()
            generateAssistant()
        }
    }

    /** 停止生成：取消协程（协程收尾时把消息置为 stopped） */
    fun stop() {
        streamJob?.cancel()
    }

    /** 重新生成：删掉末条 assistant 消息后重发 */
    fun regenerate() {
        if (isGenerating.value) return
        streamJob = viewModelScope.launch {
            val last = repository.latestMessage(conversationId) ?: return@launch
            if (last.role == "assistant") repository.deleteMessage(last)
            generateAssistant()
        }
    }

    /**
     * 编辑消息：改内容后其后消息保留（不截断），并标记已编辑
     * （标记写入 rawJson = {"edited":true}，UI 显示「已编辑」）。
     */
    fun editMessage(messageId: Long, newContent: String) {
        viewModelScope.launch {
            val m = repository.getMessage(messageId) ?: return@launch
            repository.updateMessage(
                m.copy(
                    content = newContent,
                    tokenEstimate = estimateTokens(newContent),
                    rawJson = EDITED_MARKER
                )
            )
            repository.touch(conversationId)
        }
    }

    /** 删除消息 */
    fun deleteMessage(message: MessageEntity) {
        viewModelScope.launch { repository.deleteMessage(message) }
    }

    /** 复制（返回字符串给 UI 剪贴板） */
    fun copyText(message: MessageEntity): String = message.content

    /** 手动「压缩」：GenerateSummary + MergeSummary，进行中由 uiState.isCompacting 显示进度 */
    fun compact() {
        if (isCompacting.value || isGenerating.value) return
        viewModelScope.launch {
            isCompacting.value = true
            val msg = runCompactionOnce()
            isCompacting.value = false
            _notice.value = msg
        }
    }

    /** 消费一次性提示 */
    fun clearNotice() {
        _notice.value = null
    }

    /** 插入提示词入口（TODO 回调，待 T5 PromptRepository 接线） */
    fun onInsertPrompt() {
        _notice.value = "提示词插入入口待接线（T5 PromptRepository）"
    }

    // ==================== 发送核心流程 ====================

    private var streamJob: Job? = null
    private var lastFlushAt = 0L

    /** 插入 pending 的 assistant 占位消息并流式生成 */
    private suspend fun generateAssistant() {
        var assistant = MessageEntity(
            conversationId = conversationId,
            role = "assistant",
            content = "",
            tokenEstimate = 0,
            status = "pending",
            createdAt = System.currentTimeMillis()
        )
        assistant = assistant.copy(id = repository.insertMessage(assistant))
        isGenerating.value = true
        val buf = StringBuilder()
        try {
            val endpoint = resolveEndpoint()
            if (endpoint.error != null) {
                persist(assistant.copy(status = "error", error = endpoint.error))
                return
            }
            val request = ChatRequest(
                messages = buildApiMessages(),          // T4 装配（见「T4 调用集中区」）
                model = endpoint.model,
                temperature = endpoint.temperature,
                topP = endpoint.topP,
                maxTokens = endpoint.maxTokens,
                stream = true
            )
            var attempt = 0
            var done = false
            while (!done && attempt < 3) {
                attempt++
                try {
                    adapter.streamChat(endpoint.baseUrl, endpoint.apiKey, request)
                        .collect { chunk ->
                            when (chunk) {
                                is StreamChunk.Delta -> {
                                    buf.append(chunk.text)
                                    liveContent.value = liveContent.value + (assistant.id to buf.toString())
                                    assistant = maybeFlush(assistant, buf, "streaming")
                                }

                                is StreamChunk.Done -> {
                                    assistant = persist(
                                        assistant.copy(
                                            content = buf.toString(),
                                            status = "done",
                                            error = null,
                                            tokenEstimate = estimateTokens(buf.toString())
                                        )
                                    )
                                    done = true
                                }

                                is StreamChunk.Error -> {
                                    if (chunk.httpCode == CODE_RATE_LIMIT && chunk.retryable && attempt < 3) {
                                        // 429 退避重试：抛出重试信号中断本次流，清空增量后重启
                                        buf.clear()
                                        liveContent.value = liveContent.value - assistant.id
                                        throw RetryableRateLimit()
                                    } else {
                                        assistant = persist(
                                            assistant.copy(
                                                content = buf.toString(),
                                                status = "error",
                                                error = classifyHttp(chunk)
                                            )
                                        )
                                        done = true
                                    }
                                }
                            }
                        }
                    if (!done) {
                        // 流结束但未收到 Done：按完成落库
                        assistant = persist(
                            assistant.copy(
                                content = buf.toString(),
                                status = "done",
                                error = null,
                                tokenEstimate = estimateTokens(buf.toString())
                            )
                        )
                        done = true
                    }
                } catch (e: RetryableRateLimit) {
                    // 指数退避后重试
                    delay(1000L shl (attempt - 1))
                } catch (e: CancellationException) {
                    // 停止生成：status=stopped（协程已取消，落库走 NonCancellable）
                    withContext(NonCancellable) {
                        persist(assistant.copy(content = buf.toString(), status = "stopped"))
                    }
                    return
                } catch (e: Exception) {
                    assistant = persist(
                        assistant.copy(
                            content = buf.toString(),
                            status = "error",
                            error = classifyError(e)
                        )
                    )
                    done = true
                }
            }
        } finally {
            liveContent.value = liveContent.value - assistant.id
            isGenerating.value = false
        }
    }

    /** 节流落库（流式期间最多每 400ms 写一次，终态由 persist 保证写全） */
    private suspend fun maybeFlush(
        current: MessageEntity,
        buf: StringBuilder,
        status: String
    ): MessageEntity {
        val now = System.currentTimeMillis()
        if (now - lastFlushAt < FLUSH_INTERVAL_MS) return current
        lastFlushAt = now
        return persist(current.copy(content = buf.toString(), status = status))
    }

    private suspend fun persist(entity: MessageEntity): MessageEntity {
        if (entity.id == 0L) {
            return entity.copy(id = repository.insertMessage(entity))
        }
        repository.updateMessage(entity)
        return entity
    }

    // ==================== 服务商绑定解析（T2 接口调用点） ====================

    private data class Endpoint(
        val baseUrl: String = "",
        val apiKey: String = "",
        val model: String = "",
        val temperature: Double? = null,
        val topP: Double? = null,
        val maxTokens: Int? = null,
        val error: String? = null
    )

    /** 取会话绑定的 provider：会话 → 人格 → 第一个启用的服务商 */
    private suspend fun resolveEndpoint(): Endpoint {
        val conv = repository.observeConversation(conversationId).first() ?: return Endpoint(error = "会话不存在")
        val persona = conv.personaId?.let { personaDao.observeById(it).first() }
        val providerId = conv.providerId
            ?: persona?.providerId
            ?: providerDao.observeAll().first().firstOrNull { it.enabled }?.id
            ?: return Endpoint(error = "会话未绑定服务商，请先在服务商管理中配置")
        val provider = providerDao.observeById(providerId).first()
            ?: return Endpoint(error = "会话未绑定服务商，请先在服务商管理中配置")
        val apiKey = providerRepository.decryptedKey(providerId)   // T2 契约签名：suspend fun decryptedKey(id: Long): String
        // 模型兜底链：会话 → 人格 → 服务商 modelsJson 的第一个模型
        val model = conv.model.ifBlank { persona?.model ?: "" }
            .ifBlank {
                runCatching {
                    (json.parseToJsonElement(provider.modelsJson) as? JsonArray)
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        ?.firstOrNull { it.isNotBlank() }
                }.getOrNull() ?: ""
            }
        if (model.isBlank()) return Endpoint(error = "服务商未配置模型，请先在服务商管理中添加模型")
        val params = parseParams(conv.paramsJson.ifBlank { "{}" }, persona?.paramsJson ?: "{}")
        return Endpoint(
            baseUrl = provider.baseUrl,
            apiKey = apiKey,
            model = model,
            temperature = params.first,
            topP = params.second,
            maxTokens = params.third
        )
    }

    /** 解析 paramsJson（temperature / topP|top_p / maxTokens|max_tokens），会话优先、人格兜底 */
    private fun parseParams(vararg jsons: String): Triple<Double?, Double?, Int?> {
        var temperature: Double? = null
        var topP: Double? = null
        var maxTokens: Int? = null
        jsons.forEach { raw ->
            try {
                val obj = json.parseToJsonElement(raw) as? JsonObject ?: return@forEach
                temperature = temperature ?: obj["temperature"]?.jsonPrimitive?.doubleOrNull
                topP = topP
                    ?: obj["topP"]?.jsonPrimitive?.doubleOrNull
                    ?: obj["top_p"]?.jsonPrimitive?.doubleOrNull
                maxTokens = maxTokens
                    ?: obj["maxTokens"]?.jsonPrimitive?.intOrNull
                    ?: obj["max_tokens"]?.jsonPrimitive?.intOrNull
            } catch (ignored: Exception) {
                // 参数解析失败时用缺省值
            }
        }
        return Triple(temperature, topP, maxTokens)
    }

    // ==================== T4 接口调用集中区（T6 已按 T4 实际签名接线） ====================

    /**
     * 请求装配（契约 §8 三层装配）：BuildContext.build(...) 返回 BuiltContext，
     * 取 .messages 作为请求消息。
     */
    private suspend fun buildApiMessages(): List<ApiMessage> =
        buildContext.build(conversationId).messages

    /** Token 估算（契约 §8 TokenEstimator 加权字符启发式）。 */
    private fun estimateTokens(text: String): Int = tokenEstimator.estimate(text)

    /**
     * 执行一次压缩：GenerateSummary.generate（分段结构化摘要）+ MergeSummary（金字塔「摘要的摘要」）。
     * 【编辑保护】MergeSummary 两段式：merge() 只出预览；仅当 needsConfirm=false 才 confirmMerge() 落库；
     * needsConfirm=true（用户编辑过的摘要参与合并）绝不静默确认，提示用户到批次详情页确认。
     */
    private suspend fun runCompactionOnce(): String = try {
        val gen = generateSummary.generate(conversationId)
        when {
            gen.error != null -> "压缩失败：${gen.error}"
            gen.batches.isEmpty() -> "没有可压缩的旧消息（最近的对话自动保留）"
            else -> {
                val preview = mergeSummary.merge(conversationId)
                when {
                    preview.error != null -> "摘要已生成，合并失败：${preview.error}"
                    preview.notNeeded -> "压缩完成"
                    preview.needsConfirm ->
                        "压缩完成。你编辑过的摘要参与了合并，已保留你的版本：请到「上下文 → 批次详情」确认后再合并"
                    mergeSummary.confirmMerge(preview) -> "压缩完成（摘要已合并）"
                    else -> "压缩完成，但合并落库失败，请重试"
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        "压缩失败，请重试"
    }

    // ==================== 自动压缩 ====================

    /**
     * 发送前估算 token，超阈值（SettingsDataStore.compactionThresholdPct，占上下文窗口比例）
     * 且开启自动压缩时触发压缩（与手动压缩同一 use case 路径）。
     */
    private suspend fun maybeAutoCompact() {
        val b = budgetFlow.value
        if (!b.autoCompact) return
        val msgs = repository.observeMessages(conversationId).first()
        val used = msgs.filter { it.supersededByBatch == null }.sumOf { estimateTokens(it.content) }
        val threshold = (b.window * b.thresholdPct).toInt()
        if (threshold <= 0 || used < threshold) return
        isCompacting.value = true
        val msg = runCompactionOnce()
        isCompacting.value = false
        if (msg.contains("失败")) _notice.value = "自动压缩：$msg，已继续发送"
    }

    // ==================== 错误分类（契约 §9 文案） ====================

    private fun classifyHttp(chunk: StreamChunk.Error): String = when (chunk.httpCode) {
        CODE_UNAUTHORIZED -> "API Key 无效"
        CODE_RATE_LIMIT -> "请求限流，已退避重试"
        else -> chunk.message.ifBlank { "请求失败（${chunk.httpCode}）" }
    }

    private fun classifyError(e: Throwable): String = when (e) {
        is SocketTimeoutException -> "连接超时"
        is UnknownHostException, is ConnectException, is NoRouteToHostException -> "网络不可用"
        is IOException -> "网络不可用"
        else -> e.message?.ifBlank { "未知错误" } ?: "未知错误"
    }

    private companion object {
        const val CODE_UNAUTHORIZED = 401
        const val CODE_RATE_LIMIT = 429
        const val FLUSH_INTERVAL_MS = 400L
        const val EDITED_MARKER = """{"edited":true}"""
    }
}

/** 内部信号：429 可重试限流，中断本次流后由外层循环退避重试 */
private class RetryableRateLimit : Exception("rate limited")
