package com.example.llmchat.data.repository

import com.example.llmchat.data.local.dao.PromptTemplateDao
import com.example.llmchat.data.local.entity.PromptTemplateEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/**
 * 提示词模板仓库（契约 §7，T5 归属）：PromptTemplate 增删改查。
 *
 * variablesJson 字段由 UI 层保存时用 ApplyPromptTemplate.extractVariables
 * 从 content 自动提取后序列化（JSON 数组字符串），本仓库不做内容解析。
 */
@Singleton
class PromptRepository @Inject constructor(
    private val promptTemplateDao: PromptTemplateDao
) {

    /** 全部模板列表（按创建时间倒序，Flow 实时更新） */
    fun observeAll(): Flow<List<PromptTemplateEntity>> = promptTemplateDao.observeAll()

    /** 按 id 观察单个模板 */
    fun observeById(id: Long): Flow<PromptTemplateEntity?> = promptTemplateDao.observeById(id)

    /** 新增模板，返回自增 id */
    suspend fun insert(entity: PromptTemplateEntity): Long = promptTemplateDao.insert(entity)

    /** 更新模板 */
    suspend fun update(entity: PromptTemplateEntity) = promptTemplateDao.update(entity)

    /** 删除模板 */
    suspend fun delete(entity: PromptTemplateEntity) = promptTemplateDao.delete(entity)
}
