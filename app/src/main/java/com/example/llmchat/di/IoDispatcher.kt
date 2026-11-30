package com.example.llmchat.di

import javax.inject.Qualifier

/**
 * 限定符：标注 IO 调度器（DispatcherModule 提供）
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher
