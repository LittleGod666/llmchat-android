package com.example.llmchat.domain.usecase

import com.example.llmchat.data.local.entity.PromptTemplateEntity
import javax.inject.Inject

/**
 * 提示词模板变量替换用例（T5）。
 *
 * 占位符语法：`{{变量名}}`；提取正则 `\{\{([^}]+)\}\}`（变量名内不允许出现右花括号）。
 * 替换规则：values 中提供了对应变量名 → 替换为给定值；
 * 未提供的变量 → 保留原占位符不动，并可通过 [pendingVariables] 列出待填变量名。
 */
class ApplyPromptTemplate @Inject constructor() {

    /** 变量占位符正则：匹配 {{变量名}} */
    private val variableRegex = Regex("""\{\{([^}]+)\}\}""")

    /**
     * 从内容中提取全部变量名（去掉首尾空白、保序去重）。
     * 例："你好 {{name}}，我是 {{role}}，再见 {{name}}" → ["name", "role"]
     */
    fun extractVariables(content: String): List<String> =
        variableRegex.findAll(content)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

    /**
     * 把模板内容里的 {{变量}} 占位符替换为给定值：
     * values 里存在的变量替换为对应值，未提供的变量保留占位符原样。
     */
    fun apply(template: PromptTemplateEntity, values: Map<String, String>): String =
        applyContent(template.content, values)

    /** 同 [apply]，直接对内容字符串做替换（供预览等场景复用） */
    fun applyContent(content: String, values: Map<String, String>): String =
        variableRegex.replace(content) { matchResult ->
            val name = matchResult.groupValues[1].trim()
            // 未提供的变量保留占位（含原始空白样式）
            values[name] ?: matchResult.value
        }

    /**
     * 待填变量名：内容中出现、但 values 尚未提供的变量（保序去重）。
     */
    fun pendingVariables(content: String, values: Map<String, String>): List<String> =
        extractVariables(content).filterNot { it in values }

    /** 同 [pendingVariables]，从模板实体读取内容 */
    fun pendingVariables(template: PromptTemplateEntity, values: Map<String, String>): List<String> =
        pendingVariables(template.content, values)
}
