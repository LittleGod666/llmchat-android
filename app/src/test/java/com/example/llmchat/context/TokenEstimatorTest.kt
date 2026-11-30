package com.example.llmchat.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TokenEstimator 纯 JVM 单元测试（不依赖 Android 运行时）。
 * 构造时传 null 走默认校准系数 1.0（可测缝隙，见 TokenEstimator 主构造注释）。
 */
class TokenEstimatorTest {

    private fun estimator(): TokenEstimator = TokenEstimator(null)

    @Test
    fun `空文本为 0`() {
        assertEquals(0, estimator().estimate(""))
    }

    @Test
    fun `中文长文本约一字一 token`() {
        val text = "这是一段很长的中文文本用来验证中文估算权重每个汉字约等于一个token" // 30 汉字 + 5 英文
        val tokens = estimator().estimate(text)
        // 30 * 1.0 + 5 / 4.0 = 31.25 → ceil = 32
        assertEquals(32, tokens)
    }

    @Test
    fun `英文长文本约四字符一 token`() {
        assertEquals(2, estimator().estimate("abcdefgh")) // 8 / 4 = 2
    }

    @Test
    fun `中英混合按比例加权`() {
        // 3 个英文字母（0.75）+ 2 个汉字（2.0）= 2.75 → ceil = 3
        assertEquals(3, estimator().estimate("abc中文"))
    }

    @Test
    fun `符号按三字符一 token`() {
        assertEquals(1, estimator().estimate("###")) // 3 / 3 = 1
    }

    @Test
    fun `空白字符忽略`() {
        assertEquals(estimator().estimate("中文"), estimator().estimate("中 文\n"))
    }

    @Test
    fun `每模型校准系数生效`() {
        val e = estimator()
        e.setModelFactors(mapOf("calib-model" to 2.0f))
        // "中文" base = 2，系数 2 → 4；其它模型仍走默认 1.0 → 2
        assertEquals(4, e.estimate("中文", model = "calib-model"))
        assertEquals(2, e.estimate("中文", model = "other-model"))
    }

    @Test
    fun `estimateMessages 叠加每条协议开销`() {
        val e = estimator()
        // 每条 estimate("中文")=2 + 开销 4 = 6，两条 = 12
        assertEquals(12, e.estimateMessages(listOf("中文", "中文")))
        assertTrue(e.messageOverhead() > 0)
    }

    @Test
    fun `结果至少为 1`() {
        assertTrue(estimator().estimate("a") >= 1)
    }
}
