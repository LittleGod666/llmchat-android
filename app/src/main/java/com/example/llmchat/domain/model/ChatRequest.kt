package com.example.llmchat.domain.model

data class ChatRequest(
    val messages: List<ApiMessage>,
    val model: String,
    val temperature: Double? = null,
    val topP: Double? = null,
    val maxTokens: Int? = null,
    val stream: Boolean = true
)
