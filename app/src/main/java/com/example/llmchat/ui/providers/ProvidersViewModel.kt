package com.example.llmchat.ui.providers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.llmchat.data.local.entity.ProviderEntity
import com.example.llmchat.data.repository.ProviderRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/** 服务商编辑表单状态（apiKey 为输入明文，永不回显库内明文） */
data class ProviderFormState(
    val id: Long? = null,              // null = 新建
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",           // 编辑已存服务商时留空表示保持原 Key 不变
    val models: List<String> = emptyList(),
    val temperature: String = "",
    val topP: String = "",
    val maxTokens: String = "",
    val timeoutSeconds: String = "",   // 超时（秒），留空用全局 30s
    val enabled: Boolean = true
)

/** 页面整体状态 */
data class ProvidersUiState(
    val providers: List<ProviderEntity> = emptyList(),
    val form: ProviderFormState = ProviderFormState(),
    val editing: Boolean = false,
    val testing: Boolean = false,
    val testResult: String? = null,
    val error: String? = null
)

/**
 * 服务商页 ViewModel：CRUD、DeepSeek 预置、连接测试
 */
@HiltViewModel
class ProvidersViewModel @Inject constructor(
    private val repository: ProviderRepository,
    private val json: Json
) : ViewModel() {

    companion object {
        /** DeepSeek 官方预置 */
        const val DEEPSEEK_BASE_URL = "https://api.deepseek.com/v1"
        val DEEPSEEK_MODELS = listOf("deepseek-chat", "deepseek-reasoner")
    }

    private val _uiState = MutableStateFlow(ProvidersUiState())
    val uiState: StateFlow<ProvidersUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.observeAll().collect { list ->
                _uiState.update { it.copy(providers = list) }
            }
        }
    }

    // ---------- 表单流转 ----------

    fun startCreate() {
        _uiState.update {
            it.copy(editing = true, form = ProviderFormState(), testResult = null, error = null)
        }
    }

    fun startEdit(provider: ProviderEntity) {
        _uiState.update {
            it.copy(
                editing = true,
                form = provider.toFormState(),
                testResult = null,
                error = null
            )
        }
    }

    fun cancelEdit() {
        _uiState.update {
            it.copy(editing = false, form = ProviderFormState(), error = null)
        }
    }

    fun updateForm(transform: (ProviderFormState) -> ProviderFormState) {
        _uiState.update { it.copy(form = transform(it.form)) }
    }

    /** 预置 DeepSeek 官方接入（baseUrl + 模型列表，Key 仍需用户填写） */
    fun applyDeepSeekPreset() {
        _uiState.update {
            it.copy(
                editing = true,
                form = it.form.copy(
                    name = it.form.name.ifBlank { "DeepSeek" },
                    baseUrl = DEEPSEEK_BASE_URL,
                    models = DEEPSEEK_MODELS
                ),
                error = null
            )
        }
    }

    // ---------- CRUD ----------

    fun save() {
        val form = _uiState.value.form
        if (form.name.isBlank() || form.baseUrl.isBlank()) {
            _uiState.update { it.copy(error = "名称与 Base URL 不能为空") }
            return
        }
        if (form.id == null && form.apiKey.isBlank()) {
            _uiState.update { it.copy(error = "新建服务商必须填写 API Key") }
            return
        }
        viewModelScope.launch {
            val modelsJson = modelsToJson(form.models)
            val paramsJson = defaultParamsToJson(form)
            if (form.id == null) {
                repository.create(
                    name = form.name.trim(),
                    baseUrl = form.baseUrl.trim(),
                    plainApiKey = form.apiKey.trim(),
                    modelsJson = modelsJson,
                    defaultParamsJson = paramsJson,
                    enabled = form.enabled
                )
            } else {
                val existing = repository.getById(form.id) ?: return@launch
                repository.update(
                    provider = existing.copy(
                        name = form.name.trim(),
                        baseUrl = form.baseUrl.trim(),
                        modelsJson = modelsJson,
                        defaultParamsJson = paramsJson,
                        enabled = form.enabled
                    ),
                    // 留空 = 保持库内原密文
                    plainApiKey = form.apiKey.trim().ifBlank { null }
                )
            }
            _uiState.update {
                it.copy(editing = false, form = ProviderFormState(), error = null, testResult = null)
            }
        }
    }

    fun delete(provider: ProviderEntity) {
        viewModelScope.launch {
            repository.delete(provider)
        }
    }

    // ---------- 连接测试 ----------

    /** 用当前表单内容测试连接 */
    fun testConnection() {
        val form = _uiState.value.form
        if (form.baseUrl.isBlank()) {
            _uiState.update { it.copy(testResult = "✗ Base URL 不能为空") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(testing = true, testResult = null) }
            // 编辑已存服务商且 Key 留空时，用库内解密的 Key 测试
            val key = when {
                form.apiKey.isNotBlank() -> form.apiKey.trim()
                form.id != null -> repository.decryptedKey(form.id)
                else -> ""
            }
            val result = repository.testConnection(form.baseUrl, key)
            _uiState.update {
                it.copy(
                    testing = false,
                    testResult = result.fold(
                        onSuccess = { msg -> "✓ $msg" },
                        onFailure = { e -> "✗ ${e.message}" }
                    )
                )
            }
        }
    }

    /** 用列表中某服务商的已存配置测试连接（Key 解密自库内，不回显） */
    fun testConnection(provider: ProviderEntity) {
        viewModelScope.launch {
            _uiState.update { it.copy(testing = true, testResult = null) }
            val key = repository.decryptedKey(provider.id)
            val result = repository.testConnection(provider.baseUrl, key)
            _uiState.update {
                it.copy(
                    testing = false,
                    testResult = result.fold(
                        onSuccess = { msg -> "✓ ${provider.name}：$msg" },
                        onFailure = { e -> "✗ ${provider.name}：${e.message}" }
                    )
                )
            }
        }
    }

    // ---------- 从 API 拉取模型列表（DeepSeek GET /models） ----------

    /**
     * 用当前表单的 baseUrl/Key 拉取模型列表，成功后替换表单 models。
     * 编辑已存服务商且 Key 留空时用库内解密 Key。
     */
    fun pullModelsFromApi() {
        val form = _uiState.value.form
        if (form.baseUrl.isBlank()) {
            _uiState.update { it.copy(testResult = "✗ Base URL 不能为空") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(testing = true, testResult = null) }
            val key = when {
                form.apiKey.isNotBlank() -> form.apiKey.trim()
                form.id != null -> repository.decryptedKey(form.id)
                else -> ""
            }
            val result = repository.listModels(form.baseUrl, key)
            _uiState.update { state ->
                result.fold(
                    onSuccess = { models ->
                        val ids = models.map { it.id }.filter { it.isNotBlank() }.distinct()
                        if (ids.isEmpty()) {
                            state.copy(testing = false, testResult = "✗ 服务端未返回任何模型")
                        } else {
                            state.copy(
                                testing = false,
                                form = state.form.copy(models = ids),
                                testResult = "✓ 拉取成功，共 ${ids.size} 个模型"
                            )
                        }
                    },
                    onFailure = { e ->
                        state.copy(testing = false, testResult = "✗ ${e.message}")
                    }
                )
            }
        }
    }

    // ---------- JSON 工具 ----------

    /** 模型列表 -> modelsJson */
    private fun modelsToJson(models: List<String>): String =
        buildJsonArray { models.forEach { add(JsonPrimitive(it)) } }.toString()

    /** 默认参数 -> defaultParamsJson（temperature/top_p/max_tokens/timeout_seconds，空值不写） */
    private fun defaultParamsToJson(form: ProviderFormState): String = buildJsonObject {
        form.temperature.trim().toDoubleOrNull()?.let { put("temperature", JsonPrimitive(it)) }
        form.topP.trim().toDoubleOrNull()?.let { put("top_p", JsonPrimitive(it)) }
        form.maxTokens.trim().toIntOrNull()?.let { put("max_tokens", JsonPrimitive(it)) }
        form.timeoutSeconds.trim().toIntOrNull()?.let { put("timeout_seconds", JsonPrimitive(it)) }
    }.toString()

    /** 实体 -> 表单（Key 不回显，留空=保持原值） */
    private fun ProviderEntity.toFormState(): ProviderFormState {
        val models = runCatching {
            (json.parseToJsonElement(modelsJson) as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?: emptyList()
        }.getOrDefault(emptyList())
        val params = runCatching { json.parseToJsonElement(defaultParamsJson) as? JsonObject }.getOrNull()
        fun param(key: String): String =
            (params?.get(key) as? JsonPrimitive)?.contentOrNull ?: ""
        return ProviderFormState(
            id = id,
            name = name,
            baseUrl = baseUrl,
            apiKey = "",
            models = models,
            temperature = param("temperature"),
            topP = param("top_p"),
            maxTokens = param("max_tokens"),
            timeoutSeconds = param("timeout_seconds"),
            enabled = enabled
        )
    }
}
