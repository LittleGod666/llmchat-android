package com.example.llmchat.ui.conversations

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.llmchat.data.local.entity.PersonaEntity
import com.example.llmchat.data.repository.ConversationListItem
import com.example.llmchat.data.repository.ConversationRepository
import kotlinx.coroutines.launch

/**
 * 会话列表页（契约 §6 签名逐字一致，T3 实现）：
 * 会话列表（标题 + 末条消息预览 + 时间 + 置顶图标）、搜索框、置顶/归档/删除（菜单）、
 * 导出 Markdown/JSON（复制 + 分享）、新建会话（对话框选 Persona，读 PersonaDao）、
 * 导航入口：onOpenProviders / onOpenPersonas / onOpenPrompts / onOpenSettings / onOpenCompaction。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationsScreen(
    onOpenChat: (Long) -> Unit, onOpenProviders: () -> Unit, onOpenPersonas: () -> Unit,
    onOpenPrompts: () -> Unit, onOpenSettings: () -> Unit, onOpenCompaction: (Long) -> Unit
) {
    val viewModel: ConversationsViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsState()
    val balanceState by viewModel.balanceState.collectAsState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    var topMenuOpen by remember { mutableStateOf(false) }
    var showNewDialog by remember { mutableStateOf(false) }
    var deletingItemId by remember { mutableStateOf<Long?>(null) }

    val importState by viewModel.importState.collectAsState()

    /** 导入会话：SAF 文件选择（JSON / TXT/MD），完成自动跳转新会话 */
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.startImport(it) { id -> onOpenChat(id) } }
    }

    /** 导出：复制到剪贴板 + 系统分享 */
    fun export(conversationId: Long, markdown: Boolean) {
        scope.launch {
            val text = if (markdown) viewModel.exportMarkdown(conversationId)
            else viewModel.exportJson(conversationId)
            if (text.isNotBlank()) {
                clipboard.setText(AnnotatedString(text))
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                context.startActivity(
                    Intent.createChooser(send, if (markdown) "导出 Markdown" else "导出 JSON")
                )
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("会话") },
                    actions = {
                        IconButton(onClick = { topMenuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多")
                        }
                        DropdownMenu(expanded = topMenuOpen, onDismissRequest = { topMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("导入会话（JSON/TXT）") },
                                onClick = {
                                    topMenuOpen = false
                                    importLauncher.launch(arrayOf("application/json", "text/plain", "text/markdown", "*/*"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("服务商管理") },
                                onClick = { topMenuOpen = false; onOpenProviders() }
                            )
                            DropdownMenuItem(
                                text = { Text("人格管理") },
                                onClick = { topMenuOpen = false; onOpenPersonas() }
                            )
                            DropdownMenuItem(
                                text = { Text("提示词模板") },
                                onClick = { topMenuOpen = false; onOpenPrompts() }
                            )
                            DropdownMenuItem(
                                text = { Text("设置") },
                                onClick = { topMenuOpen = false; onOpenSettings() }
                            )
                        }
                    }
                )
                BalanceChip(
                    state = balanceState,
                    onRefresh = { viewModel.refreshBalance() }
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showNewDialog = true }) {
                Icon(Icons.Filled.Add, contentDescription = "新建会话")
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // 搜索框
            OutlinedTextField(
                value = state.query,
                onValueChange = { viewModel.setQuery(it) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                placeholder = { Text("搜索会话与消息…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "搜索") },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setQuery("") }) {
                            Icon(Icons.Filled.Close, contentDescription = "清空")
                        }
                    }
                },
                singleLine = true
            )

            if (state.items.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (state.query.isBlank()) "暂无会话，点击右下角新建" else "没有匹配的会话",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 8.dp, vertical = 4.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(state.items, key = { it.conversation.id }) { item ->
                        ConversationRow(
                            item = item,
                            onOpen = { onOpenChat(item.conversation.id) },
                            onTogglePinned = { viewModel.togglePinned(item.conversation.id) },
                            onToggleArchived = { viewModel.toggleArchived(item.conversation.id) },
                            onOpenCompaction = { onOpenCompaction(item.conversation.id) },
                            onExportMarkdown = { export(item.conversation.id, markdown = true) },
                            onExportJson = { export(item.conversation.id, markdown = false) },
                            onDelete = { deletingItemId = item.conversation.id }
                        )
                    }
                }
            }
        }
    }

    // 新建会话对话框（选 Persona）
    if (showNewDialog) {
        NewConversationDialog(
            personas = state.personas,
            onDismiss = { showNewDialog = false },
            onCreate = { title, personaId ->
                showNewDialog = false
                viewModel.createConversation(title, personaId) { id -> onOpenChat(id) }
            }
        )
    }

    // 删除确认
    deletingItemId?.let { id ->
        AlertDialog(
            onDismissRequest = { deletingItemId = null },
            title = { Text("删除会话？") },
            text = { Text("将同时删除该会话的全部消息，此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteConversation(id)
                    deletingItemId = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deletingItemId = null }) { Text("取消") }
            }
        )
    }

    // 导入会话：进行中进度 / 失败提示
    if (importState.running || importState.error != null) {
        AlertDialog(
            onDismissRequest = { if (!importState.running) viewModel.dismissImportNotice() },
            title = { Text(if (importState.error != null) "导入失败" else "导入会话") },
            text = {
                Column {
                    if (importState.running) {
                        Text(importState.phase.ifBlank { "处理中…" })
                        if (importState.detail.isNotBlank()) {
                            Text(
                                importState.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                        )
                    } else {
                        Text(importState.error ?: "")
                    }
                }
            },
            confirmButton = {
                if (importState.error != null) {
                    TextButton(onClick = { viewModel.dismissImportNotice() }) { Text("确定") }
                }
            }
        )
    }
}

/**
 * 主页余额胶囊（DeepSeek /user/balance）：顶栏下方一行；
 * 点击刷新；查询失败/账户不可用显示「余额不可用」。
 */
@Composable
private fun BalanceChip(state: BalanceUiState, onRefresh: () -> Unit) {
    if (!state.visible) return
    Surface(
        tonalElevation = 1.dp,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clickable(onClick = onRefresh)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                text = if (state.failed) "余额不可用" else state.display,
                style = MaterialTheme.typography.labelLarge,
                color = if (state.failed) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = state.providerName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.weight(1f))
            if (state.loading) {
                Text(
                    text = "刷新中…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = "刷新余额",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/** 单个会话行：标题 + 末条消息预览 + 时间 + 置顶图标；行内菜单提供 置顶/归档/导出/上下文/删除 */
@Composable
private fun ConversationRow(
    item: ConversationListItem,
    onOpen: () -> Unit,
    onTogglePinned: () -> Unit,
    onToggleArchived: () -> Unit,
    onOpenCompaction: () -> Unit,
    onExportMarkdown: () -> Unit,
    onExportJson: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val conversation = item.conversation

    Surface(
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (conversation.pinned) {
                        Icon(
                            Icons.Filled.PushPin,
                            contentDescription = "置顶",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = conversation.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (conversation.archived) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "已归档",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = item.lastMessage?.content?.replace('\n', ' ')?.ifBlank { "暂无消息" } ?: "暂无消息",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = ConversationRepository.formatTime(conversation.updatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "会话操作")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(if (conversation.pinned) "取消置顶" else "置顶") },
                    onClick = { menuOpen = false; onTogglePinned() }
                )
                DropdownMenuItem(
                    text = { Text(if (conversation.archived) "取消归档" else "归档") },
                    onClick = { menuOpen = false; onToggleArchived() }
                )
                DropdownMenuItem(
                    text = { Text("上下文（压缩）") },
                    onClick = { menuOpen = false; onOpenCompaction() }
                )
                DropdownMenuItem(
                    text = { Text("导出 Markdown") },
                    onClick = { menuOpen = false; onExportMarkdown() }
                )
                DropdownMenuItem(
                    text = { Text("导出 JSON") },
                    onClick = { menuOpen = false; onExportJson() }
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("删除") },
                    onClick = { menuOpen = false; onDelete() }
                )
            }
        }
    }
}

/**
 * 新建会话对话框：标题（可选）+ Persona 选择（读 PersonaDao 列出，T5 的 PersonaRepository 不越界引用）。
 */
@Composable
private fun NewConversationDialog(
    personas: List<PersonaEntity>,
    onDismiss: () -> Unit,
    onCreate: (title: String, personaId: Long?) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var selectedPersonaId by remember { mutableStateOf<Long?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建会话") },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("会话标题（可留空，首条消息自动生成）") },
                    singleLine = true
                )
                Text(
                    text = "选择人格",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                )
                Column(modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    PersonaOption(
                        name = "不使用人格",
                        selected = selectedPersonaId == null,
                        onClick = { selectedPersonaId = null }
                    )
                    personas.forEach { persona ->
                        PersonaOption(
                            name = persona.name,
                            selected = selectedPersonaId == persona.id,
                            onClick = { selectedPersonaId = persona.id }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(title, selectedPersonaId) }) { Text("创建") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun PersonaOption(name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(text = name, style = MaterialTheme.typography.bodyMedium)
    }
}
