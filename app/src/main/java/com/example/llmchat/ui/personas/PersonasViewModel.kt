package com.example.llmchat.ui.personas

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.llmchat.data.local.dao.ProviderDao
import com.example.llmchat.data.local.entity.PersonaEntity
import com.example.llmchat.data.local.entity.ProviderEntity
import com.example.llmchat.data.repository.PersonaRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * 人格编辑表单里的采样参数（temperature / top_p / max_tokens），
 * 与 paramsJson（JSON 字符串）互转。键名沿用 OpenAI 风格。
 */
data class PersonaParams(
    val temperature: Double? = null,
    val topP: Double? = null,
    val maxTokens: Int? = null
) {
    /** 序列化为 PersonaEntity.paramsJson；三项都为空时为 "{}" */
    fun toJson(): String {
        val json = JSONObject()
        temperature?.let { json.put("temperature", it) }
        topP?.let { json.put("top_p", it) }
        maxTokens?.let { json.put("max_tokens", it) }
        return json.toString()
    }

    companion object {
        /** 从 PersonaEntity.paramsJson 解析采样参数（缺项/坏数据返回 null） */
        fun fromJson(text: String): PersonaParams {
            return try {
                val json = JSONObject(text)
                PersonaParams(
                    temperature = if (json.has("temperature")) json.getDouble("temperature") else null,
                    topP = if (json.has("top_p")) json.getDouble("top_p") else null,
                    maxTokens = if (json.has("max_tokens")) json.getInt("max_tokens") else null
                )
            } catch (_: Exception) {
                PersonaParams()
            }
        }
    }
}

/**
 * 人格页 ViewModel：注入 PersonaRepository（T5）与 ProviderDao（T1，供绑定服务商下拉）。
 */
@HiltViewModel
class PersonasViewModel @Inject constructor(
    private val personaRepository: PersonaRepository,
    providerDao: ProviderDao
) : ViewModel() {

    /** 全部人格 */
    val personas: StateFlow<List<PersonaEntity>> = personaRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 全部服务商（绑定服务商下拉用） */
    val providers: StateFlow<List<ProviderEntity>> = providerDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 保存人格：original 为 null 表示新建，否则按 id 更新（保留原 createdAt）。
     */
    fun save(
        original: PersonaEntity?,
        name: String,
        avatar: String,
        systemPrompt: String,
        providerId: Long?,
        model: String,
        params: PersonaParams,
        greeting: String
    ) {
        viewModelScope.launch {
            val base = original ?: PersonaEntity(name = name, createdAt = System.currentTimeMillis())
            val entity = base.copy(
                name = name.trim(),
                avatar = avatar.trim(),
                systemPrompt = systemPrompt,
                providerId = providerId,
                model = model.trim(),
                paramsJson = params.toJson(),
                greeting = greeting
            )
            if (original == null) {
                personaRepository.insert(entity)
            } else {
                personaRepository.update(entity)
            }
        }
    }

    /** 删除人格 */
    fun delete(persona: PersonaEntity) {
        viewModelScope.launch { personaRepository.delete(persona) }
    }

    companion object {
        /** 解析服务商 modelsJson（JSON 字符串数组）得到可选模型名列表；坏数据返回空表 */
        fun parseModels(modelsJson: String): List<String> {
            return try {
                val arr = JSONArray(modelsJson)
                (0 until arr.length()).mapNotNull { i ->
                    if (arr.isNull(i)) null else arr.optString(i).takeIf { it.isNotBlank() }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
