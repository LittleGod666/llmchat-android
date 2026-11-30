package com.example.llmchat.ui.personas

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.llmchat.data.local.entity.PersonaEntity
import com.example.llmchat.data.local.entity.ProviderEntity

/**
 * 人格管理页（契约 §6，T5）：
 * 人格列表（emoji 头像 + 名称 + 绑定模型）+ 编辑对话框 + 新建/删除。
 * 编辑项：名称、emoji 头像、系统提示词、绑定 provider（下拉，读 ProviderDao.observeAll）、
 * 模型名（下拉/手填）、采样参数 temperature/top_p/max_tokens（存 paramsJson）、开场白。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonasScreen(onBack: () -> Unit) {
    // 契约 §6：ViewModel 在屏内通过 hiltViewModel() 获取，不跨模块传递
    val viewModel: PersonasViewModel = hiltViewModel()
    val personas by viewModel.personas.collectAsState()
    val providers by viewModel.providers.collectAsState()

    // 编辑对话框状态：null = 不显示；非 null = 编辑该人格（新建时传“空白草稿”）
    var editing by remember { mutableStateOf<PersonaEntity?>(null) }
    var showDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("人格管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                editing = null
                showDialog = true
            }) {
                Icon(Icons.Default.Add, contentDescription = "新建人格")
            }
        }
    ) { padding ->
        if (personas.isEmpty()) {
            Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text("暂无人格，点击右下角 + 新建", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                personas.forEach { persona ->
                    PersonaListItem(
                        persona = persona,
                        providers = providers,
                        onClick = {
                            editing = persona
                            showDialog = true
                        }
                    )
                }
            }
        }
    }

    if (showDialog) {
        PersonaEditDialog(
            original = editing,
            providers = providers,
            onSave = { name, avatar, systemPrompt, providerId, model, params, greeting ->
                viewModel.save(editing, name, avatar, systemPrompt, providerId, model, params, greeting)
                showDialog = false
            },
            onDelete = { persona ->
                viewModel.delete(persona)
                showDialog = false
            },
            onDismiss = { showDialog = false }
        )
    }
}

/** 列表条目：emoji 头像 + 名称 + 绑定模型信息 */
@Composable
private fun PersonaListItem(
    persona: PersonaEntity,
    providers: List<ProviderEntity>,
    onClick: () -> Unit
) {
    val providerName = providers.firstOrNull { it.id == persona.providerId }?.name
    val modelText = buildString {
        if (providerName != null) append(providerName)
        if (persona.model.isNotBlank()) {
            if (isNotEmpty()) append(" / ")
            append(persona.model)
        }
        if (isEmpty()) append("未绑定模型")
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // emoji 头像（文本输入即可）
            Surface(
                modifier = Modifier.size(44.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = persona.avatar.ifBlank { "🙂" },
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(persona.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = modelText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (persona.greeting.isNotBlank()) {
                    Text(
                        text = "开场白：" + persona.greeting,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                Icons.Default.Edit,
                contentDescription = "编辑",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 人格编辑对话框：名称 / emoji 头像 / 系统提示词 / 绑定 provider + 模型名 /
 * 采样参数 temperature、top_p、max_tokens / 开场白；支持保存与删除。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PersonaEditDialog(
    original: PersonaEntity?,
    providers: List<ProviderEntity>,
    onSave: (
        name: String,
        avatar: String,
        systemPrompt: String,
        providerId: Long?,
        model: String,
        params: PersonaParams,
        greeting: String
    ) -> Unit,
    onDelete: (PersonaEntity) -> Unit,
    onDismiss: () -> Unit
) {
    // 表单状态（编辑时用原值初始化）
    var name by remember { mutableStateOf(original?.name ?: "") }
    var avatar by remember { mutableStateOf(original?.avatar ?: "") }
    var systemPrompt by remember { mutableStateOf(original?.systemPrompt ?: "") }
    var providerId by remember { mutableStateOf(original?.providerId) }
    var model by remember { mutableStateOf(original?.model ?: "") }
    val initParams = remember { PersonaParams.fromJson(original?.paramsJson ?: "{}") }
    var temperature by remember { mutableStateOf(initParams.temperature?.toString() ?: "") }
    var topP by remember { mutableStateOf(initParams.topP?.toString() ?: "") }
    var maxTokens by remember { mutableStateOf(initParams.maxTokens?.toString() ?: "") }
    var greeting by remember { mutableStateOf(original?.greeting ?: "") }

    // 校验错误提示
    var nameError by remember { mutableStateOf<String?>(null) }
    var temperatureError by remember { mutableStateOf<String?>(null) }
    var topPError by remember { mutableStateOf<String?>(null) }
    var maxTokensError by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .fillMaxWidth()
                    .heightIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = if (original == null) "新建人格" else "编辑人格",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; nameError = null },
                    label = { Text("名称（必填）") },
                    singleLine = true,
                    isError = nameError != null,
                    supportingText = nameError?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = avatar,
                    onValueChange = { avatar = it },
                    label = { Text("emoji 头像（如 🤖）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text("系统提示词（多行）") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                // 绑定 provider：下拉选择（数据来自 T1 ProviderDao.observeAll）
                ProviderDropdown(
                    providers = providers,
                    selectedId = providerId,
                    onSelect = { providerId = it }
                )

                // 模型名：下拉（取所选服务商 modelsJson）+ 手填
                ModelDropdown(
                    modelOptions = PersonasViewModel.parseModels(
                        providers.firstOrNull { it.id == providerId }?.modelsJson ?: "[]"
                    ),
                    model = model,
                    onModelChange = { model = it }
                )

                Text(
                    text = "采样参数（留空表示不传给接口）",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = temperature,
                        onValueChange = { temperature = it; temperatureError = null },
                        label = { Text("temperature") },
                        singleLine = true,
                        isError = temperatureError != null,
                        supportingText = temperatureError?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = topP,
                        onValueChange = { topP = it; topPError = null },
                        label = { Text("top_p") },
                        singleLine = true,
                        isError = topPError != null,
                        supportingText = topPError?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = maxTokens,
                        onValueChange = { maxTokens = it; maxTokensError = null },
                        label = { Text("max_tokens") },
                        singleLine = true,
                        isError = maxTokensError != null,
                        supportingText = maxTokensError?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = greeting,
                    onValueChange = { greeting = it },
                    label = { Text("开场白（新会话首条消息）") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 编辑已有人格时显示删除按钮
                    if (original != null) {
                        OutlinedButton(onClick = { onDelete(original) }) {
                            Icon(Icons.Default.Delete, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("删除")
                        }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    Row {
                        TextButton(onClick = onDismiss) { Text("取消") }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = {
                            // 校验：名称必填；数值字段合法才保存
                            var valid = true
                            if (name.isBlank()) {
                                nameError = "名称不能为空"
                                valid = false
                            }
                            val temp = temperature.trim()
                            val tempValue = if (temp.isEmpty()) null else temp.toDoubleOrNull()
                            if (temp.isNotEmpty() && (tempValue == null || tempValue < 0.0 || tempValue > 2.0)) {
                                temperatureError = "范围 0~2"
                                valid = false
                            }
                            val tp = topP.trim()
                            val tpValue = if (tp.isEmpty()) null else tp.toDoubleOrNull()
                            if (tp.isNotEmpty() && (tpValue == null || tpValue < 0.0 || tpValue > 1.0)) {
                                topPError = "范围 0~1"
                                valid = false
                            }
                            val mt = maxTokens.trim()
                            val mtValue = if (mt.isEmpty()) null else mt.toIntOrNull()
                            if (mt.isNotEmpty() && (mtValue == null || mtValue < 1)) {
                                maxTokensError = "正整数"
                                valid = false
                            }
                            if (valid) {
                                onSave(
                                    name.trim(),
                                    avatar.trim(),
                                    systemPrompt,
                                    providerId,
                                    model.trim(),
                                    PersonaParams(tempValue, tpValue, mtValue),
                                    greeting
                                )
                            }
                        }) {
                            Text("保存")
                        }
                    }
                }
            }
        }
    }
}

/** 绑定服务商下拉（首项“不绑定”） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderDropdown(
    providers: List<ProviderEntity>,
    selectedId: Long?,
    onSelect: (Long?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = providers.firstOrNull { it.id == selectedId }?.name ?: "不绑定"

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        OutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            label = { Text("绑定服务商") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            DropdownMenuItem(
                text = { Text("不绑定") },
                onClick = {
                    onSelect(null)
                    expanded = false
                }
            )
            providers.forEach { provider ->
                DropdownMenuItem(
                    text = { Text(provider.name) },
                    onClick = {
                        onSelect(provider.id)
                        expanded = false
                    }
                )
            }
        }
    }
}

/** 模型名下拉（取服务商 modelsJson 的可选模型）+ 支持手填 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelDropdown(
    modelOptions: List<String>,
    model: String,
    onModelChange: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        OutlinedTextField(
            value = model,
            onValueChange = {
                onModelChange(it)
                expanded = true
            },
            label = { Text("模型名（下拉选择或手填）") },
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.Editable)
                .fillMaxWidth()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            if (modelOptions.isEmpty()) {
                DropdownMenuItem(
                    text = { Text("（服务商未配置模型，可直接手填）") },
                    onClick = { expanded = false }
                )
            } else {
                modelOptions.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option) },
                        onClick = {
                            onModelChange(option)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}
