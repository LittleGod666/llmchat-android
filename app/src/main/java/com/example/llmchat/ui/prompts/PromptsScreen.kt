package com.example.llmchat.ui.prompts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.llmchat.data.local.entity.PromptTemplateEntity
import kotlinx.coroutines.launch

/**
 * 提示词库页（契约 §6，T5）：
 * 模板列表（标题 + 内容预览 + {{变量}} chips）+ 编辑（变量自动提取）+
 * 「复制到剪贴板 / 插入聊天」入口（填变量对话框 → ApplyPromptTemplate 替换）+ 删除。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PromptsScreen(onBack: () -> Unit) {
    // 契约 §6：ViewModel 在屏内通过 hiltViewModel() 获取
    val viewModel: PromptsViewModel = hiltViewModel()
    val templates by viewModel.templates.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    // 编辑对话框状态
    var editing by remember { mutableStateOf<PromptTemplateEntity?>(null) }
    var showEdit by remember { mutableStateOf(false) }

    // 变量填写对话框状态（复制 / 插入聊天 共用）
    var fillTarget by remember { mutableStateOf<PromptTemplateEntity?>(null) }
    var fillForInsert by remember { mutableStateOf(false) }
    var showFill by remember { mutableStateOf(false) }

    /** 复制最终文本到剪贴板；insert=true 时为「插入聊天」入口 */
    val copyFinal: (PromptTemplateEntity, Map<String, String>, Boolean) -> Unit = { template, values, insert ->
        val finalText = viewModel.render(template, values)
        clipboard.setText(AnnotatedString(finalText))
        scope.launch {
            val msg = if (insert) {
                // TODO：插入聊天的具体接线（把 finalText 带入聊天输入框）待聊天页集成，
                // 当前先复制最终文本，便于粘贴使用
                "已复制最终文本（插入聊天待聊天页集成）"
            } else {
                "已复制到剪贴板"
            }
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("提示词库") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                editing = null
                showEdit = true
            }) {
                Icon(Icons.Default.Add, contentDescription = "新建模板")
            }
        }
    ) { padding ->
        if (templates.isEmpty()) {
            Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text("暂无提示词模板，点击右下角 + 新建", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                templates.forEach { template ->
                    TemplateListItem(
                        template = template,
                        variables = viewModel.extractVariables(template.content),
                        onEdit = {
                            editing = template
                            showEdit = true
                        },
                        onCopy = {
                            val vars = viewModel.extractVariables(template.content)
                            if (vars.isEmpty()) {
                                // 无变量：直接复制内容
                                copyFinal(template, emptyMap(), false)
                            } else {
                                fillTarget = template
                                fillForInsert = false
                                showFill = true
                            }
                        },
                        onInsert = {
                            // TODO：插入聊天入口 —— 具体接线（携带模板打开聊天页）待聊天页集成，
                            // 当前提供「填变量 → ApplyPromptTemplate → 复制最终文本」路径
                            val vars = viewModel.extractVariables(template.content)
                            if (vars.isEmpty()) {
                                copyFinal(template, emptyMap(), true)
                            } else {
                                fillTarget = template
                                fillForInsert = true
                                showFill = true
                            }
                        },
                        onDelete = { viewModel.delete(template) }
                    )
                }
                Spacer(Modifier.height(72.dp))
            }
        }
    }

    // 编辑对话框
    if (showEdit) {
        TemplateEditDialog(
            original = editing,
            extractVariables = { viewModel.extractVariables(it) },
            onSave = { title, content ->
                viewModel.save(editing, title, content)
                showEdit = false
            },
            onDelete = { template ->
                viewModel.delete(template)
                showEdit = false
            },
            onDismiss = { showEdit = false }
        )
    }

    // 变量填写对话框（复制 / 插入聊天）
    if (showFill) {
        fillTarget?.let { template ->
            FillVariablesDialog(
                template = template,
                variables = viewModel.extractVariables(template.content),
                forInsert = fillForInsert,
                onConfirm = { values ->
                    copyFinal(template, values, fillForInsert)
                    showFill = false
                },
                onDismiss = { showFill = false }
            )
        }
    }
}

/** 模板列表条目：标题 + 内容预览 + {{变量}} chips + 操作按钮 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TemplateListItem(
    template: PromptTemplateEntity,
    variables: List<String>,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onInsert: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = template.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onEdit) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "编辑",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = template.content,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (variables.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                // {{变量}} 占位符 chips（自动从内容提取）
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    variables.forEach { name ->
                        VariableChip(name)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onCopy) { Text("复制到剪贴板") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onInsert) { Text("插入聊天") }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "删除",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

/** 单个 {{变量}} chip（纯展示） */
@Composable
private fun VariableChip(name: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            text = "{{$name}}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/**
 * 模板编辑对话框：标题 + 内容（多行）+ 自动提取的 {{变量}} chips；保存 / 删除。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TemplateEditDialog(
    original: PromptTemplateEntity?,
    extractVariables: (String) -> List<String>,
    onSave: (title: String, content: String) -> Unit,
    onDelete: (PromptTemplateEntity) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf(original?.title ?: "") }
    var content by remember { mutableStateOf(original?.content ?: "") }
    var titleError by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .fillMaxWidth()
                    .heightIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = if (original == null) "新建模板" else "编辑模板",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it; titleError = null },
                    label = { Text("标题（必填）") },
                    singleLine = true,
                    isError = titleError != null,
                    supportingText = titleError?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("内容（多行，支持 {{变量}} 占位符）") },
                    minLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )

                // 自动从内容提取 {{变量}} 显示为 chips
                val variables = extractVariables(content)
                if (variables.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("检测到变量：", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        variables.forEach { name -> VariableChip(name) }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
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
                            if (title.isBlank()) {
                                titleError = "标题不能为空"
                            } else {
                                onSave(title.trim(), content)
                            }
                        }) { Text("保存") }
                    }
                }
            }
        }
    }
}

/**
 * 变量填写对话框：为每个 {{变量}} 提供输入框，确认后用 ApplyPromptTemplate
 * 得到最终文本（未填变量保留占位）并复制到剪贴板。
 */
@Composable
private fun FillVariablesDialog(
    template: PromptTemplateEntity,
    variables: List<String>,
    forInsert: Boolean,
    onConfirm: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit
) {
    // 变量名 → 填写值
    val values = remember(template.id) { mutableStateMapOf<String, String>() }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .fillMaxWidth()
                    .heightIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = if (forInsert) "插入聊天 · 填写变量" else "复制内容 · 填写变量",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "模板：${template.title}；未填写的变量将保留 {{变量}} 占位",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))

                variables.forEach { name ->
                    OutlinedTextField(
                        value = values[name] ?: "",
                        onValueChange = { values[name] = it },
                        label = { Text(name) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { onConfirm(values.toMap()) }) {
                        Text(if (forInsert) "填入并复制" else "复制到剪贴板")
                    }
                }
            }
        }
    }
}
