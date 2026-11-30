package com.example.llmchat.domain.usecase

import com.example.llmchat.data.local.entity.PromptTemplateEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ApplyPromptTemplate（提示词变量替换）纯 JVM 单元测试。 */
class ApplyPromptTemplateTest {

    private val useCase = ApplyPromptTemplate()

    @Test
    fun `extractVariables 提取变量并保序去重`() {
        val content = "你好 {{name}}，我是 {{role}}，再见 {{name}}，{{ role }} 在吗"
        // "{{name}}" 重复只出一次；"{{ role }}" trim 后与 "role" 同名去重
        assertEquals(listOf("name", "role"), useCase.extractVariables(content))
    }

    @Test
    fun `extractVariables 无变量时为空`() {
        assertEquals(emptyList<String>(), useCase.extractVariables("没有变量的内容"))
    }

    @Test
    fun `applyContent 替换给定变量`() {
        val out = useCase.applyContent("你好 {{name}}，我是 {{role}}", mapOf("name" to "小明", "role" to "助手"))
        assertEquals("你好 小明，我是 助手", out)
    }

    @Test
    fun `缺失变量保留占位符原样`() {
        val out = useCase.applyContent("你好 {{name}}，{{未填}}！", mapOf("name" to "小明"))
        assertEquals("你好 小明，{{未填}}！", out)
    }

    @Test
    fun `apply 与 applyContent 行为一致`() {
        val template = PromptTemplateEntity(title = "t", content = "Hi {{name}}", createdAt = 0)
        assertEquals("Hi 小明", useCase.apply(template, mapOf("name" to "小明")))
    }

    @Test
    fun `pendingVariables 列出待填变量`() {
        val content = "你好 {{name}}，{{role}}，{{city}}"
        val pending = useCase.pendingVariables(content, mapOf("name" to "小明"))
        assertEquals(listOf("role", "city"), pending)
        assertTrue(useCase.pendingVariables(content, mapOf("name" to "x", "role" to "y", "city" to "z")).isEmpty())
    }
}
