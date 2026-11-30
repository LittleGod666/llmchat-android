package com.example.llmchat.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.llmchat.data.local.entity.MessageEntity
import com.example.llmchat.data.repository.ConversationRepository

/**
 * 聊天页（契约 §6 签名逐字一致，T3 实现）：
 * 气泡式消息列表（用户右 / 助手左）、SSE 流式增量渲染（MarkdownText 自绘）、
 * 输入框（多行 + 发送/停止 + 插入提示词 TODO 回调）、消息长按菜单（复制/编辑/删除/重新生成）、
 * 顶栏 token 占用条（LinearProgressIndicator + 已用/预算）、手动「压缩」按钮（触发后显示进度）、
 * 导航入口 onOpenCompaction(conversationId)。深浅色随 LlmChatTheme。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    conversationId: Long, onBack: () -> Unit, onOpenCompaction: (Long) -> Unit
) {
    val viewModel: ChatViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsState()
    val notice by viewModel.notice.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current

    // 一次性提示
    LaunchedEffect(notice) {
        notice?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearNotice()
        }
    }

    // 编辑消息对话框状态（其后消息保留并标记已编辑）
    var editingMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var editText by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = state.conversation?.title ?: "聊天",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        // 手动「压缩」按钮
                        TextButton(
                            onClick = { viewModel.compact() },
                            enabled = !state.isCompacting && !state.isGenerating
                        ) { Text("压缩") }
                        // 「上下文」导航入口
                        TextButton(onClick = { onOpenCompaction(conversationId) }) { Text("上下文") }
                    }
                )
                // 顶栏 token 占用条
                TokenUsageBar(used = state.usedTokens, budget = state.budgetTokens)
                // 压缩进度
                if (state.isCompacting) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "正在压缩上下文…",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                    )
                }
                HorizontalDivider(thickness = 0.5.dp)
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val listState = rememberLazyListState()
        // 键盘可见性：弹出/收起输入法时自动滚到底部
        val imeVisible = WindowInsets.isImeVisible
        // 新消息 / 流式增长 / 键盘弹起时滚到底
        LaunchedEffect(state.messages.size, state.isGenerating, imeVisible) {
            if (state.messages.isNotEmpty()) {
                if (imeVisible) {
                    // 键盘弹出动画期间布局高度持续变化，立即滚动会被 clamp 到中途位置；
                    // 等布局稳定后瞬时滚到底，并做一次延迟校正
                    delay(350)
                    listState.scrollToItem(state.messages.size - 1)
                    delay(250)
                    listState.scrollToItem(state.messages.size - 1)
                } else {
                    listState.animateScrollToItem(state.messages.size - 1)
                }
            }
        }
        // 整列只做一次 imePadding：键盘弹起时输入栏贴键盘、消息区自适应缩高。
        // （修复：此前 LazyColumn 与 bottomBar/ChatInputBar 各做一次 imePadding，
        //   键盘弹起双重扣减导致消息区被压成空白）
        Column(modifier = Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (state.messages.isEmpty() && !state.isGenerating) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text("开始和 AI 对话吧", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.messages, key = { it.id }) { message ->
                        val isLast = message.id == state.messages.lastOrNull()?.id
                        MessageBubble(
                            message = message,
                            isStreamingThis = state.isGenerating && isLast && message.role == "assistant",
                            canRegenerate = isLast && message.role == "assistant" && !state.isGenerating,
                            onCopy = {
                                clipboard.setText(AnnotatedString(viewModel.copyText(message)))
                            },
                            onEdit = {
                                editText = message.content
                                editingMessage = message
                            },
                            onDelete = { viewModel.deleteMessage(message) },
                            onRegenerate = { viewModel.regenerate() }
                        )
                    }
                }
            }
            ChatInputBar(
                isGenerating = state.isGenerating,
                onSend = { viewModel.send(it) },
                onStop = { viewModel.stop() },
                onInsertPrompt = { viewModel.onInsertPrompt() }
            )
        }
    }

    // 编辑消息对话框
    editingMessage?.let { target ->
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            title = { Text("编辑消息") },
            text = {
                Column {
                    OutlinedTextField(
                        value = editText,
                        onValueChange = { editText = it },
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        minLines = 4
                    )
                    Text(
                        "后续消息将保留，并标记本条为「已编辑」",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.editMessage(target.id, editText)
                    editingMessage = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) { Text("取消") }
            }
        )
    }
}

/** 顶栏 token 占用条：LinearProgressIndicator + 「已用/预算」文字 */
@Composable
private fun TokenUsageBar(used: Int, budget: Int) {
    val ratio = if (budget <= 0) 0f else (used.toFloat() / budget).coerceIn(0f, 1f)
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        LinearProgressIndicator(
            progress = { ratio },
            modifier = Modifier.fillMaxWidth().height(6.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = "上下文已用 $used / $budget token",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 单条消息气泡（用户右 / 助手左），长按弹出 复制/编辑/删除/重新生成 菜单 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: MessageEntity,
    isStreamingThis: Boolean,
    canRegenerate: Boolean,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRegenerate: () -> Unit
) {
    val isUser = message.role == "user"
    var menuOpen by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Surface(
                shape = if (isUser) RoundedCornerShape(14.dp, 4.dp, 14.dp, 14.dp)
                else RoundedCornerShape(4.dp, 14.dp, 14.dp, 14.dp),
                color = if (isUser) colors.primaryContainer else colors.surfaceVariant,
                modifier = Modifier.combinedClickable(
                    onClick = {},
                    onLongClick = { menuOpen = true }
                )
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    when {
                        message.content.isEmpty() && message.status == "pending" -> Text(
                            text = "思考中…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant
                        )

                        // SSE 流式增量渲染：流式中追加光标
                        isStreamingThis -> MarkdownText(
                            markdown = message.content + "▍"
                        )

                        else -> MarkdownText(markdown = message.content)
                    }
                }
            }

            // 元信息：时间 / 已编辑 / 已停止 / 错误
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = ConversationRepository.formatTime(message.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant
                )
                if (message.rawJson?.contains("\"edited\"") == true) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "已编辑",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
                if (message.status == "stopped") {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "已停止",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
                if (message.status == "error") {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = message.error ?: "出错",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.error
                    )
                }
            }

            // 长按菜单：复制 / 编辑 / 删除 / 重新生成
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("复制") },
                    onClick = { menuOpen = false; onCopy() }
                )
                DropdownMenuItem(
                    text = { Text("编辑") },
                    onClick = { menuOpen = false; onEdit() }
                )
                if (canRegenerate) {
                    DropdownMenuItem(
                        text = { Text("重新生成") },
                        onClick = { menuOpen = false; onRegenerate() }
                    )
                }
                DropdownMenuItem(
                    text = { Text("删除") },
                    onClick = { menuOpen = false; onDelete() }
                )
            }
        }
    }
}

/**
 * 输入框：多行输入 + 发送/停止按钮 + 插入提示词入口（TODO 回调）。
 * 流式生成中显示停止按钮。
 */
@Composable
private fun ChatInputBar(
    isGenerating: Boolean,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onInsertPrompt: () -> Unit
) {
    var text by rememberSaveable { mutableStateOf("") }
    Surface(tonalElevation = 2.dp) {
        Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("输入消息…") },
                    minLines = 1,
                    maxLines = 5
                )
                Spacer(modifier = Modifier.width(8.dp))
                if (isGenerating) {
                    FilledIconButton(onClick = onStop) {
                        Icon(Icons.Filled.Stop, contentDescription = "停止生成")
                    }
                } else {
                    FilledIconButton(
                        onClick = {
                            if (text.isNotBlank()) {
                                onSend(text)
                                text = ""
                            }
                        },
                        enabled = text.isNotBlank()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 插入提示词入口（TODO 回调，待 T5 PromptRepository 接线）
                TextButton(onClick = onInsertPrompt) {
                    Text("插入提示词", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
