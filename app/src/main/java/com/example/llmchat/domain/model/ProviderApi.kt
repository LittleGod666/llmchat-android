package com.example.llmchat.domain.model

import kotlinx.serialization.Serializable

/**
 * DeepSeek 开放 API 扩展模型（参考 api-docs.deepseek.com /api/list-models 与 /user/balance）。
 * 字段宽松解析：扩展字段忽略，可缺省字段可空。
 */

/** /models 返回的单个模型元数据 */
data class ModelInfo(
    val id: String,
    val name: String? = null,
    val contextWindow: Int? = null,
    val maxOutputTokens: Int? = null,
    val ownedBy: String? = null
)

/** 单币种余额 */
data class CurrencyBalance(
    val currency: String, // CNY | USD
    val totalBalance: String,
    val grantedBalance: String? = null,
    val toppedUpBalance: String? = null
)

/** /user/balance 返回 */
data class AccountBalance(
    val isAvailable: Boolean,
    val infos: List<CurrencyBalance>
)
