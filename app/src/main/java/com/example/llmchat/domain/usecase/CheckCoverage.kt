package com.example.llmchat.domain.usecase

import com.example.llmchat.data.local.dao.CompactionBatchDao
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 覆盖对照条目
 * @param fact factsJson 中的事实文本
 * @param covered 是否被当前 summaryContent 覆盖；false 即「疑似遗漏」
 */
data class CoverageItem(
    val fact: String,
    val covered: Boolean
)

/**
 * 遗漏检查（契约 §8）：解析 factsJson 事实清单，逐条与 batch.summaryContent
 * 做覆盖对照（简单包含/关键词命中即可），未命中的即「疑似遗漏」。
 */
@Singleton
class CheckCoverage @Inject constructor(
    private val batchDao: CompactionBatchDao
) {

    suspend fun check(batchId: Long): List<CoverageItem> {
        val batch = batchDao.getById(batchId) ?: return emptyList()
        val facts = parseFacts(batch.factsJson ?: return emptyList())
        val summaryNorm = normalize(batch.summaryContent)
        return facts.map { fact ->
            CoverageItem(fact = fact, covered = isCovered(fact, summaryNorm))
        }
    }

    /** 解析 factsJson（JSON 数组：字符串或 {"fact":"..."} 对象） */
    private fun parseFacts(factsJson: String): List<String> {
        return runCatching {
            val arr = Json.parseToJsonElement(factsJson) as? JsonArray ?: return emptyList()
            arr.mapNotNull { item ->
                when (item) {
                    is JsonPrimitive -> item.contentOrNull
                    is JsonObject -> (item["fact"] as? JsonPrimitive)?.contentOrNull
                    else -> null
                }?.takeIf { it.isNotBlank() }
            }
        }.getOrDefault(emptyList())
    }

    /** 覆盖对照：规范化包含 或 关键词命中过半 */
    private fun isCovered(fact: String, summaryNorm: String): Boolean {
        val factNorm = normalize(fact)
        if (factNorm.isNotEmpty() && summaryNorm.contains(factNorm)) return true
        val keywords = KEYWORD_REGEX.findAll(fact).map { normalize(it.value) }
            .filter { it.length >= 2 }.distinct().toList()
        if (keywords.isEmpty()) return false
        val hits = keywords.count { summaryNorm.contains(it) }
        return hits * 2 >= keywords.size
    }

    /** 规范化：小写 + 去空白/标点，便于包含匹配 */
    private fun normalize(s: String): String =
        s.lowercase().replace(NORMALIZE_REGEX, "")

    private val KEYWORD_REGEX = Regex("[\u4e00-\u9fa5]{2,}|[A-Za-z][A-Za-z0-9_.\\-]{1,}|\\d+(\\.\\d+)?")

    private val NORMALIZE_REGEX = Regex("[\\s\\p{Punct}，。、；：？！“”‘’（）《》【】·—…]")
}
