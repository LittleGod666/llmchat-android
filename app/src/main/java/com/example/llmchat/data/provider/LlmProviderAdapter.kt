package com.example.llmchat.data.provider

import com.example.llmchat.domain.model.ChatRequest
import com.example.llmchat.domain.model.StreamChunk
import kotlinx.coroutines.flow.Flow

/**
 * LLM 服务商适配器接口（契约 §5）：扩展点——新增协议时实现本接口并在
 * ProviderAdapterModule 中追加 @Binds 绑定即可，无需改动调用方。
 */
interface LlmProviderAdapter {
    fun streamChat(baseUrl: String, apiKey: String, request: ChatRequest): Flow<StreamChunk>
}
