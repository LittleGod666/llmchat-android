package com.example.llmchat.context

import com.example.llmchat.data.local.SettingsDataStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlinx.coroutines.flow.first

/**
 * token 估算器（契约 §8）：加权字符启发式。
 *
 * 权重规则：
 * - 中文（CJK 汉字）1 字 ≈ 1 token；
 * - 英文/数字 4 字符 ≈ 1 token；
 * - 符号密集段 3 字符 ≈ 1 token（逐字符累计等价于按段加权）；
 * - 空白字符忽略（分词器会并入相邻词）；
 * 混合文本按上述比例加权求和。
 *
 * 校准系数：每模型校准系数 Map（精确匹配 model），未命中时用全局系数
 * （SettingsDataStore.tokenCalibFactor，默认 1.0）。[estimate] 是同步函数，
 * 全局系数通过 [syncCalibration] 在调用前从 DataStore 刷新进来。
 */
@Singleton
class TokenEstimator @Inject constructor(
    // 可空仅为纯 JVM 单元测试留缝（传 null 时用默认系数），Hilt 仍注入真实实例
    private val settingsDataStore: SettingsDataStore?
) {

    /** 全局校准系数（SettingsDataStore.tokenCalibFactor 镜像） */
    @Volatile
    private var defaultFactor: Float = 1.0f

    /** 每模型校准系数（键为 model 精确名） */
    @Volatile
    private var modelFactors: Map<String, Float> = emptyMap()

    /** 每条消息的固定协议开销（role 等），估算消息列表时累加 */
    fun messageOverhead(): Int = MESSAGE_OVERHEAD

    /** 从 SettingsDataStore 刷新全局校准系数（估算前调用一次即可） */
    suspend fun syncCalibration() {
        settingsDataStore?.let { defaultFactor = it.tokenCalibFactor.first() }
    }

    /** 设置/覆盖每模型校准系数 */
    fun setModelFactors(factors: Map<String, Float>) {
        modelFactors = factors
    }

    /**
     * 估算文本 token 数。
     * @param text 待估算文本
     * @param model 模型名（用于查每模型校准系数；空串走全局系数）
     */
    fun estimate(text: String, model: String = ""): Int {
        if (text.isEmpty()) return 0
        var cjk = 0        // 中文汉字：1 字 ≈ 1 token
        var alnum = 0      // 英文/数字：4 字符 ≈ 1 token
        var symbol = 0     // 符号：3 字符 ≈ 1 token
        for (ch in text) {
            when {
                ch.isWhitespace() -> Unit                     // 空白忽略
                ch.isCjkIdeograph() -> cjk++
                ch.isLetterOrDigit() -> alnum++
                else -> symbol++
            }
        }
        val base = cjk * 1.0 + alnum / 4.0 + symbol / 3.0
        val factor = modelFactors[model] ?: defaultFactor
        return ceil(base * factor).toInt().coerceAtLeast(1)
    }

    /** 估算一组消息的 token（正文 + 每条协议开销） */
    fun estimateMessages(contents: List<String>, model: String = ""): Int =
        contents.sumOf { estimate(it, model) + MESSAGE_OVERHEAD }

    private fun Char.isCjkIdeograph(): Boolean =
        this in '\u4e00'..'\u9fff' || this in '\u3400'..'\u4dbf'

    companion object {
        private const val MESSAGE_OVERHEAD = 4
    }
}
