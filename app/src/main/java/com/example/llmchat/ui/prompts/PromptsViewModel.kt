package com.example.llmchat.ui.prompts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.llmchat.data.local.entity.PromptTemplateEntity
import com.example.llmchat.data.repository.PromptRepository
import com.example.llmchat.domain.usecase.ApplyPromptTemplate
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray

/**
 * 提示词库 ViewModel：PromptTemplate CRUD + {{变量}} 提取与替换（ApplyPromptTemplate）。
 */
@HiltViewModel
class PromptsViewModel @Inject constructor(
    private val promptRepository: PromptRepository,
    private val applyPromptTemplate: ApplyPromptTemplate
) : ViewModel() {

    /** 全部模板 */
    val templates: StateFlow<List<PromptTemplateEntity>> = promptRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 从内容提取 {{变量}} 变量名列表（保序去重） */
    fun extractVariables(content: String): List<String> =
        applyPromptTemplate.extractVariables(content)

    /** 变量替换：values 中给出的变量替换为值，未提供的保留 {{占位}} */
    fun render(template: PromptTemplateEntity, values: Map<String, String>): String =
        applyPromptTemplate.apply(template, values)

    /**
     * 保存模板：original 为 null 新建，否则按 id 更新（保留原 createdAt）。
     * variablesJson 用 extractVariables 从 content 自动提取后写入（JSON 字符串数组）。
     */
    fun save(original: PromptTemplateEntity?, title: String, content: String) {
        viewModelScope.launch {
            val arr = JSONArray()
            applyPromptTemplate.extractVariables(content).forEach { arr.put(it) }
            val base = original
                ?: PromptTemplateEntity(title = title, content = content, createdAt = System.currentTimeMillis())
            val entity = base.copy(
                title = title.trim(),
                content = content,
                variablesJson = arr.toString()
            )
            if (original == null) {
                promptRepository.insert(entity)
            } else {
                promptRepository.update(entity)
            }
        }
    }

    /** 删除模板 */
    fun delete(template: PromptTemplateEntity) {
        viewModelScope.launch { promptRepository.delete(template) }
    }
}
