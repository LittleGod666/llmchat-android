package com.example.llmchat.ui.compaction

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.llmchat.context.CompactionEngine
import com.example.llmchat.data.local.entity.CompactionBatchEntity
import com.example.llmchat.data.local.entity.MessageEntity
import com.example.llmchat.data.local.entity.SummaryRevisionEntity
import com.example.llmchat.data.repository.CompactionRepository
import com.example.llmchat.domain.usecase.CheckCoverage
import com.example.llmchat.domain.usecase.CoverageItem
import com.example.llmchat.domain.usecase.RevertRevision
import com.example.llmchat.domain.usecase.SaveRevision
import com.example.llmchat.domain.usecase.SaveRevisionResult
import com.example.llmchat.domain.usecase.Uncompact
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 批次详情 UI 状态 */
data class CompactionBatchUiState(
    val batch: CompactionBatchEntity? = null,
    val editorText: String = "",
    val editorInitialized: Boolean = false,
    val revisions: List<SummaryRevisionEntity> = emptyList(),
    /** 选中做 diff 的两条版本 id（按选择顺序） */
    val selectedRevisionIds: List<Long> = emptyList(),
    val diff: List<DiffLine> = emptyList(),
    val covered: List<MessageEntity> = emptyList(),
    val coverage: List<CoverageItem> = emptyList(),
    val coverageChecked: Boolean = false,
    /** 正在压缩中（GenerateSummary 进行中）：禁用编辑 */
    val isGenerating: Boolean = false,
    val message: String? = null,
    val uncompactDone: Boolean = false
)

/** 批次详情 ViewModel */
@HiltViewModel
class CompactionBatchViewModel @Inject constructor(
    private val repository: CompactionRepository,
    private val saveRevision: SaveRevision,
    private val revertRevision: RevertRevision,
    private val uncompactUseCase: Uncompact,
    private val checkCoverageUseCase: CheckCoverage,
    private val compactionEngine: CompactionEngine
) : ViewModel() {

    private val _ui = MutableStateFlow(CompactionBatchUiState())
    val ui: StateFlow<CompactionBatchUiState> = _ui.asStateFlow()

    private var loadedFor = -1L

    fun load(conversationId: Long, batchId: Long) {
        if (loadedFor == batchId) return
        loadedFor = batchId
        viewModelScope.launch {
            combine(
                repository.observeBatch(batchId),
                repository.observeRevisions(batchId),
                compactionEngine.generatingConversations
            ) { batch, revisions, generating ->
                Triple(batch, revisions, conversationId in generating)
            }.collect { (batch, revisions, generating) ->
                _ui.update { state ->
                    state.copy(
                        batch = batch,
                        revisions = revisions,
                        isGenerating = generating,
                        // 编辑器只在首次加载时用当前生效内容初始化，之后以用户输入为准
                        editorText = if (!state.editorInitialized && batch != null) {
                            batch.summaryContent
                        } else {
                            state.editorText
                        },
                        editorInitialized = state.editorInitialized || batch != null
                    )
                }
            }
        }
        // 被覆盖原文（coveredMsgFrom..coveredMsgTo 用 MessageDao.rangeIn 查出）
        viewModelScope.launch {
            val batch = repository.getBatch(batchId) ?: return@launch
            _ui.update {
                it.copy(covered = repository.coveredMessages(conversationId, batch.coveredMsgFrom, batch.coveredMsgTo))
            }
        }
    }

    fun onEditorChange(text: String) {
        _ui.update { it.copy(editorText = text) }
    }

    /** 保存：SaveRevision（乐观锁）；冲突提示「内容已在别处更新」并刷新；超预算提示 */
    fun save() {
        val state = _ui.value
        val batch = state.batch ?: return
        viewModelScope.launch {
            when (val result = saveRevision.save(batch.id, state.editorText, batch.updatedAt)) {
                is SaveRevisionResult.Success -> {
                    _ui.update {
                        it.copy(
                            batch = result.batch,
                            message = if (result.overBudget) {
                                "摘要超预算，建议精简或合并"
                            } else {
                                "已保存"
                            }
                        )
                    }
                }
                SaveRevisionResult.Conflict -> {
                    // 内容已在别处更新：刷新为最新生效内容
                    val latest = repository.getBatch(batch.id)
                    _ui.update {
                        it.copy(
                            batch = latest,
                            editorText = latest?.summaryContent ?: it.editorText,
                            message = "内容已在别处更新"
                        )
                    }
                }
                is SaveRevisionResult.NotFound -> {
                    _ui.update { it.copy(message = "批次不存在") }
                }
            }
        }
    }

    /** 勾选版本做 diff（最多两条） */
    fun toggleRevision(revisionId: Long) {
        val cur = _ui.value.selectedRevisionIds
        val next = when {
            revisionId in cur -> cur - revisionId
            cur.size < 2 -> cur + revisionId
            else -> cur.drop(1) + revisionId
        }
        val revisions = _ui.value.revisions
        val diff = if (next.size == 2) {
            val pair = next.mapNotNull { id -> revisions.find { it.id == id } }
                .sortedBy { it.createdAt }
            if (pair.size == 2) diffLines(pair[0].content, pair[1].content) else emptyList()
        } else {
            emptyList()
        }
        _ui.update { it.copy(selectedRevisionIds = next, diff = diff) }
    }

    /** 回滚到此版本：RevertRevision */
    fun revert(revisionId: Long) {
        val batchId = _ui.value.batch?.id ?: return
        viewModelScope.launch {
            val revision = _ui.value.revisions.find { it.id == revisionId }
            val result = revertRevision.revert(batchId, revisionId)
            _ui.update {
                it.copy(
                    message = if (result.success) "已回滚到所选版本" else result.message,
                    editorText = if (result.success) revision?.content ?: it.editorText else it.editorText
                )
            }
        }
    }

    /** 遗漏检查：CheckCoverage */
    fun checkCoverage() {
        val batchId = _ui.value.batch?.id ?: return
        viewModelScope.launch {
            val items = checkCoverageUseCase.check(batchId)
            _ui.update { it.copy(coverage = items, coverageChecked = true) }
        }
    }

    /** 补入摘要：把事实以「- 事实文本」追加进编辑器（用户保存即生效） */
    fun appendFact(fact: String) {
        _ui.update { state ->
            val base = state.editorText.trimEnd()
            state.copy(editorText = if (base.isEmpty()) "- $fact" else "$base\n- $fact")
        }
    }

    /** 撤销压缩：Uncompact（物理删 batch + revisions，原文回原文层） */
    fun uncompact() {
        val batchId = _ui.value.batch?.id ?: return
        viewModelScope.launch {
            val ok = uncompactUseCase.uncompact(batchId)
            _ui.update {
                it.copy(
                    uncompactDone = ok,
                    message = if (ok) "已撤销压缩" else "撤销失败：批次不存在"
                )
            }
        }
    }

    fun clearMessage() {
        _ui.update { it.copy(message = null) }
    }
}

/**
 * 压缩批次详情页（契约 §6，T4）：
 * 摘要编辑器（保存生成 user revision，乐观锁冲突提示、超预算提示）+ 版本历史列表
 * （来源标签：模型原始版/我的编辑版/合并版，任选两条行级 LCS diff 对比，一键回滚）
 * + 被覆盖原文可展开 + 遗漏检查面板（疑似遗漏标红 + 「补入摘要」一键追加）
 * + 「撤销压缩」（AlertDialog 二次确认）。顶部显示模型、创建时间、是否降级压缩、tokensSaved。
 * 压缩进行中禁用编辑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompactionBatchScreen(
    conversationId: Long, batchId: Long, onBack: () -> Unit
) {
    val vm: CompactionBatchViewModel = hiltViewModel()
    val ui by vm.ui.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showUncompactDialog by remember { mutableStateOf(false) }

    LaunchedEffect(conversationId, batchId) { vm.load(conversationId, batchId) }
    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbarHostState.showSnackbar(it)
            vm.clearMessage()
        }
    }
    LaunchedEffect(ui.uncompactDone) {
        if (ui.uncompactDone) onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("压缩批次详情") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // ---------- 顶部状态 ----------
            item {
                StatusCard(
                    batch = ui.batch,
                    isGenerating = ui.isGenerating
                )
            }
            // ---------- 摘要编辑器 ----------
            item {
                SectionCard(title = "摘要编辑器") {
                    OutlinedTextField(
                        value = ui.editorText,
                        onValueChange = vm::onEditorChange,
                        enabled = !ui.isGenerating,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                        placeholder = { Text("摘要内容") }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = vm::save,
                            enabled = !ui.isGenerating
                        ) { Text("保存") }
                        Spacer(modifier = Modifier.width(12.dp))
                        if (ui.isGenerating) {
                            Text(
                                "正在压缩中，暂不可编辑",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
            // ---------- 版本历史 ----------
            item {
                SectionCard(title = "版本历史") {
                    Text(
                        "勾选两条版本可进行对比",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    if (ui.revisions.isEmpty()) {
                        Text("暂无版本", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            items(ui.revisions, key = { "rev-${it.id}" }) { revision ->
                RevisionRow(
                    revision = revision,
                    selected = revision.id in ui.selectedRevisionIds,
                    onToggle = { vm.toggleRevision(revision.id) },
                    onRevert = { vm.revert(revision.id) }
                )
            }
            if (ui.diff.isNotEmpty()) {
                item {
                    SectionCard(title = "版本对比") {
                        DiffPanel(lines = ui.diff)
                    }
                }
            }
            // ---------- 被覆盖原文 ----------
            item {
                SectionCard(title = "被覆盖原文（${ui.covered.size} 条）") {
                    Text(
                        "这些消息已被本批次摘要覆盖，可展开逐条查看",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(ui.covered, key = { "msg-${it.id}" }) { message ->
                CoveredMessageRow(message = message)
            }
            // ---------- 遗漏检查面板 ----------
            item {
                SectionCard(title = "遗漏检查") {
                    Text(
                        "对照事实清单与当前摘要，未命中即「疑似遗漏」，可一键补入摘要后保存",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedButton(onClick = vm::checkCoverage) { Text("检查遗漏") }
                }
            }
            if (ui.coverageChecked) {
                items(ui.coverage) { item ->
                    CoverageRow(item = item, onAppend = { vm.appendFact(item.fact) })
                }
            }
            // ---------- 撤销压缩 ----------
            item {
                SectionCard(title = "危险操作") {
                    OutlinedButton(
                        onClick = { showUncompactDialog = true },
                        enabled = !ui.isGenerating
                    ) {
                        Text("撤销压缩", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (showUncompactDialog) {
        AlertDialog(
            onDismissRequest = { showUncompactDialog = false },
            title = { Text("撤销压缩") },
            text = { Text("将删除本批次的摘要与历史版本，被覆盖的原文恢复到对话上下文。此操作不可恢复，确定继续？") },
            confirmButton = {
                TextButton(onClick = {
                    showUncompactDialog = false
                    vm.uncompact()
                }) { Text("确定撤销") }
            },
            dismissButton = {
                TextButton(onClick = { showUncompactDialog = false }) { Text("取消") }
            }
        )
    }
}

// ---------- 子组件 ----------

@Composable
private fun StatusCard(batch: CompactionBatchEntity?, isGenerating: Boolean) {
    SectionCard(title = "批次状态") {
        if (batch == null) {
            Text("加载中…", style = MaterialTheme.typography.bodySmall)
            return@SectionCard
        }
        val degraded = batch.summaryContent.startsWith(CompactionEngine.DEGRADED_PREFIX)
        Text("模型：${batch.modelUsed.ifBlank { "-" }}", style = MaterialTheme.typography.bodyMedium)
        Text("创建时间：${formatTime(batch.createdAt)}", style = MaterialTheme.typography.bodyMedium)
        Text("摘要层级：L${batch.summaryLevel}", style = MaterialTheme.typography.bodyMedium)
        Text("节省约 ${batch.tokensSaved} tokens", style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (degraded) {
                SmallBadge("已降级压缩", MaterialTheme.colorScheme.errorContainer)
                Spacer(modifier = Modifier.width(6.dp))
            }
            if (batch.userEdited) {
                SmallBadge("已编辑（${batch.editCount} 次）", MaterialTheme.colorScheme.primaryContainer)
            }
            if (isGenerating) {
                Spacer(modifier = Modifier.width(6.dp))
                SmallBadge("压缩进行中", MaterialTheme.colorScheme.tertiaryContainer)
            }
        }
    }
}

@Composable
private fun RevisionRow(
    revision: SummaryRevisionEntity,
    selected: Boolean,
    onToggle: () -> Unit,
    onRevert: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = selected, onCheckedChange = { onToggle() })
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(revision.createdAt), style = MaterialTheme.typography.labelMedium)
                    Spacer(modifier = Modifier.width(8.dp))
                    SmallBadge(
                        text = sourceLabel(revision.source),
                        container = when (revision.source) {
                            "user" -> MaterialTheme.colorScheme.primaryContainer
                            "merged" -> MaterialTheme.colorScheme.tertiaryContainer
                            else -> MaterialTheme.colorScheme.secondaryContainer
                        }
                    )
                }
                Text(
                    revision.content.replace('\n', ' '),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onRevert) { Text("回滚到此版本") }
        }
    }
}

@Composable
private fun CoveredMessageRow(message: MessageEntity) {
    var expanded by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clickable { expanded = !expanded }
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallBadge(
                    text = roleLabel(message.role),
                    container = MaterialTheme.colorScheme.surfaceVariant
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "#${message.id}  " + message.content.replace('\n', ' '),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (expanded) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            if (expanded) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    message.content,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun CoverageRow(item: CoverageItem, onAppend: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        item.fact,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.covered) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                    Text(
                        if (item.covered) "已覆盖" else "疑似遗漏",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.covered) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                }
                if (!item.covered) {
                    TextButton(onClick = onAppend) { Text("补入摘要") }
                }
            }
        }
    }
}

@Composable
private fun DiffPanel(lines: List<DiffLine>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        lines.forEach { line ->
            val (sign, color, bg) = when (line.type) {
                DiffLineType.ADDED -> Triple("+ ", Color(0xFF1B5E20), Color(0xFFE8F5E9))
                DiffLineType.REMOVED -> Triple("- ", Color(0xFFB71C1C), Color(0xFFFFEBEE))
                DiffLineType.UNCHANGED -> Triple("  ", Color(0xFF616161), Color.Transparent)
            }
            Text(
                text = sign + line.text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = color,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bg, RoundedCornerShape(2.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            HorizontalDivider()
            content()
        }
    }
}

@Composable
private fun SmallBadge(text: String, container: Color) {
    Surface(shape = RoundedCornerShape(4.dp), color = container) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium
        )
    }
}

private fun sourceLabel(source: String): String = when (source) {
    "model" -> "模型原始版"
    "user" -> "我的编辑版"
    "merged" -> "合并版"
    else -> source
}

private fun roleLabel(role: String): String = when (role) {
    "user" -> "用户"
    "assistant" -> "助手"
    "system" -> "系统"
    else -> role
}
