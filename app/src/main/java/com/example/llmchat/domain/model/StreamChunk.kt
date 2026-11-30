package com.example.llmchat.domain.model

sealed interface StreamChunk {
    data class Delta(val text: String) : StreamChunk
    data class Done(val usage: TokenUsage? = null) : StreamChunk
    data class Error(val httpCode: Int = 0, val message: String, val retryable: Boolean = false) : StreamChunk
}
