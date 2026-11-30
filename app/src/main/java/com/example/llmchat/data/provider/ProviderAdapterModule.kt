package com.example.llmchat.data.provider

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 适配器绑定模块（扩展点）：
 * 新增协议（如 Anthropic 原生协议）时实现 LlmProviderAdapter，
 * 在此追加一条 @Binds 即可切换/扩展注入实现。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class ProviderAdapterModule {

    @Binds
    @Singleton
    abstract fun bindOpenAiCompatAdapter(impl: OpenAiCompatAdapter): LlmProviderAdapter
}
