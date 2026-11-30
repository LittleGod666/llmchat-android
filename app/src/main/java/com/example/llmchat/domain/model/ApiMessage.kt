package com.example.llmchat.domain.model

// role: system|user|assistant
data class ApiMessage(val role: String, val content: String)
