package com.example.llmchat.domain.usecase

import com.example.llmchat.context.BuiltContext
import com.example.llmchat.context.ContextWindowManager
import com.example.llmchat.context.TokenEstimator
import com.example.llmchat.data.local.SettingsDataStore
import com.example.llmchat.data.local.dao.CompactionBatchDao
import com.example.llmchat.data.local.dao.ConversationDao
import com.example.llmchat.data.local.dao.MessageDao
import com.example.llmchat.data.local.dao.PersonaDao
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 装配完整上下文（契约 §8）：封装 [ContextWindowManager] 三层装配。
 *
 * 持久层 system = 全局指令 → 人格系统提示词 → 会话级提示词（拼接）；
 * 会话级提示词默认从 conversation.contextConfigJson 的 "sessionPrompt" 字段读取，
 * 也可由调用方显式传入覆盖。
 */
@Singleton
class BuildContext @Inject constructor(
    private val conversationDao: ConversationDao,
    private val personaDao: PersonaDao,
    private val messageDao: MessageDao,
    private val compactionBatchDao: CompactionBatchDao,
    private val settingsDataStore: SettingsDataStore,
    private val tokenEstimator: TokenEstimator,
    private val contextWindowManager: ContextWindowManager
) {

    /**
     * @param conversationId 会话 id
     * @param globalInstruction 全局指令（T3/设置传入；默认空）
     * @param sessionPrompt 会话级提示词；null 时从 conversation.contextConfigJson 读取
     * @param model 估算 token 用的模型名；null 时用会话模型
     * @throws IllegalStateException 会话不存在
     */
    suspend fun build(
        conversationId: Long,
        globalInstruction: String = "",
        sessionPrompt: String? = null,
        model: String? = null
    ): BuiltContext {
        tokenEstimator.syncCalibration()
        val conversation = conversationDao.observeById(conversationId).first()
            ?: error("会话不存在：$conversationId")
        val personaPrompt = conversation.personaId
            ?.let { personaDao.observeById(it).first()?.systemPrompt }
            .orEmpty()
        val session = sessionPrompt ?: sessionPromptFromConfig(conversation.contextConfigJson)
        val batches = compactionBatchDao.observeByConversation(conversationId).first()
        val messages = messageDao.observeByConversation(conversationId).first()
        val recentTurnsK = settingsDataStore.recentTurnsK.first()
        val contextWindow = settingsDataStore.contextWindow.first()
        val maxResponseTokens = settingsDataStore.maxResponseTokens.first()

        return contextWindowManager.build(
            globalInstruction = globalInstruction,
            personaSystemPrompt = personaPrompt,
            sessionPrompt = session,
            summaryBatches = batches,
            messages = messages,
            recentTurnsK = recentTurnsK,
            contextWindow = contextWindow,
            maxResponseTokens = maxResponseTokens,
            model = model ?: conversation.model
        )
    }

    /** 从 conversation.contextConfigJson 解析会话级提示词（"sessionPrompt" 字段） */
    private fun sessionPromptFromConfig(contextConfigJson: String): String {
        if (contextConfigJson.isBlank()) return ""
        return runCatching {
            Json.parseToJsonElement(contextConfigJson).jsonObject["sessionPrompt"]
                ?.jsonPrimitive?.content
        }.getOrNull().orEmpty()
    }
}
