package com.example.llmchat.data.repository

import com.example.llmchat.data.local.dao.PersonaDao
import com.example.llmchat.data.local.entity.PersonaEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/**
 * 人格仓库（契约 §7，T5 归属）：Persona 增删改查。
 *
 * 只负责 personas 表本身；会话与人格的绑定（ConversationEntity.personaId 读写）
 * 由 T3 的 ConversationRepository 提供，本仓库不介入。
 */
@Singleton
class PersonaRepository @Inject constructor(
    private val personaDao: PersonaDao
) {

    /** 全部人格列表（按创建时间倒序，Flow 实时更新） */
    fun observeAll(): Flow<List<PersonaEntity>> = personaDao.observeAll()

    /** 按 id 观察单个人格（Flow，删除后发射 null） */
    fun observeById(id: Long): Flow<PersonaEntity?> = personaDao.observeById(id)

    /** 新增人格，返回自增 id */
    suspend fun insert(entity: PersonaEntity): Long = personaDao.insert(entity)

    /** 更新人格 */
    suspend fun update(entity: PersonaEntity) = personaDao.update(entity)

    /** 删除人格 */
    suspend fun delete(entity: PersonaEntity) = personaDao.delete(entity)
}
