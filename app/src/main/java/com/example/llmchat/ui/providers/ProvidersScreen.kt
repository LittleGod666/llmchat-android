package com.example.llmchat.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.llmchat.data.local.entity.ProviderEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 服务商管理页（契约 §6 签名逐字；T2 真实实现）：
 * Provider 列表 + 编辑表单（名称/Base URL/API Key/模型列表增删/默认参数/超时），
 * DeepSeek 预置、「测试连接」、API Key 加密入库不回显明文。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvidersScreen(onBack: () -> Unit) {
    val viewModel: ProvidersViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("服务商") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 顶部操作
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(onClick = viewModel::startCreate) { Text("新建服务商") }
                    OutlinedButton(onClick = viewModel::applyDeepSeekPreset) { Text("预置 DeepSeek") }
                }
            }

            // 测试连接结果
            state.testResult?.let { result ->
                item {
                    Text(
                        text = result,
                        color = if (result.startsWith("✓")) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error
                    )
                }
            }

            // 编辑/新建表单
            if (state.editing) {
                item {
                    ProviderForm(
                        form = state.form,
                        error = state.error,
                        testing = state.testing,
                        onUpdate = viewModel::updateForm,
                        onTest = { viewModel.testConnection() },
                        onPullModels = viewModel::pullModelsFromApi,
                        onSave = viewModel::save,
                        onCancel = viewModel::cancelEdit
                    )
                }
            }

            // 服务商列表
            item {
                Text("已保存服务商", style = MaterialTheme.typography.titleMedium)
            }
            if (state.providers.isEmpty()) {
                item {
                    Text(
                        "暂无服务商，点击「新建服务商」或「预置 DeepSeek」添加",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(state.providers, key = { it.id }) { provider ->
                ProviderCard(
                    provider = provider,
                    onEdit = { viewModel.startEdit(provider) },
                    onDelete = { viewModel.delete(provider) },
                    onTest = { viewModel.testConnection(provider) }
                )
            }
        }
    }
}

/** 编辑/新建表单 */
@Composable
private fun ProviderForm(
    form: ProviderFormState,
    error: String?,
    testing: Boolean,
    onUpdate: ((ProviderFormState) -> ProviderFormState) -> Unit,
    onTest: () -> Unit,
    onPullModels: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit
) {
    var newModel by remember { mutableStateOf("") }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                if (form.id == null) "新建服务商" else "编辑服务商",
                style = MaterialTheme.typography.titleMedium
            )

            OutlinedTextField(
                value = form.name,
                onValueChange = { v -> onUpdate { it.copy(name = v) } },
                label = { Text("名称") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = form.baseUrl,
                onValueChange = { v -> onUpdate { it.copy(baseUrl = v) } },
                label = { Text("Base URL") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = form.apiKey,
                onValueChange = { v -> onUpdate { it.copy(apiKey = v) } },
                label = { Text(if (form.id == null) "API Key" else "API Key（留空保持不变）") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                // Key 密文存储，不回显明文
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                supportingText = if (form.id != null) {
                    { Text("已加密入库，不回显明文") }
                } else null
            )

            // 模型列表（增删）
            Text("模型列表", style = MaterialTheme.typography.labelLarge)
            form.models.forEach { model ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(model, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onUpdate { it.copy(models = it.models - model) } }) {
                        Icon(Icons.Default.Delete, contentDescription = "删除模型")
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newModel,
                    onValueChange = { newModel = it },
                    label = { Text("添加模型") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                IconButton(onClick = {
                    val model = newModel.trim()
                    if (model.isNotEmpty()) {
                        onUpdate { it.copy(models = it.models + model) }
                        newModel = ""
                    }
                }) {
                    Icon(Icons.Default.Add, contentDescription = "添加模型")
                }
            }
            // 从 API 拉取模型列表（DeepSeek GET /models），成功后整体替换上方列表
            OutlinedButton(
                onClick = onPullModels,
                enabled = !testing,
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Text(if (testing) "拉取中…" else "从 API 拉取模型")
            }

            // 默认参数
            Text("默认参数", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = form.temperature,
                    onValueChange = { v -> onUpdate { it.copy(temperature = v) } },
                    label = { Text("temperature") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = form.topP,
                    onValueChange = { v -> onUpdate { it.copy(topP = v) } },
                    label = { Text("top_p") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = form.maxTokens,
                    onValueChange = { v -> onUpdate { it.copy(maxTokens = v) } },
                    label = { Text("max_tokens") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                OutlinedTextField(
                    value = form.timeoutSeconds,
                    onValueChange = { v -> onUpdate { it.copy(timeoutSeconds = v) } },
                    label = { Text("超时（秒）") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }

            // 启用开关
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("启用", modifier = Modifier.weight(1f))
                Switch(
                    checked = form.enabled,
                    onCheckedChange = { v -> onUpdate { it.copy(enabled = v) } }
                )
            }

            if (error != null) {
                Text(error, color = MaterialTheme.colorScheme.error)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSave) { Text("保存") }
                OutlinedButton(onClick = onTest, enabled = !testing) {
                    Text(if (testing) "测试中…" else "测试连接")
                }
                TextButton(onClick = onCancel) { Text("取消") }
            }
        }
    }
}

/** 单个服务商卡片 */
@Composable
private fun ProviderCard(
    provider: ProviderEntity,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTest: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    provider.name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (provider.enabled) "启用" else "停用",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (provider.enabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                provider.baseUrl,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val models = parseModels(provider.modelsJson)
            if (models.isNotEmpty()) {
                Text("模型：" + models.joinToString("、"), style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onTest) { Text("测试") }
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除") }
            }
        }
    }
}

// 卡片展示用的轻量 JSON 解析（modelsJson -> 模型名列表）
private val displayJson = Json { ignoreUnknownKeys = true }

private fun parseModels(modelsJson: String): List<String> = runCatching {
    (displayJson.parseToJsonElement(modelsJson) as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?: emptyList()
}.getOrDefault(emptyList())
