package com.example.llmchat.ui.compaction

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.llmchat.context.CompactionEngine
import com.example.llmchat.data.repository.CompactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 时间线卡片数据 */
data class TimelineBatchCard(
    val id: Long,
    val summaryLevel: Int,
    val tokensSaved: Int,
    val userEdited: Boolean,
    val degraded: Boolean,
    val createdAt: Long,
    val fromPreview: String,
    val toPreview: String
)

/** 压缩时间线 ViewModel */
@HiltViewModel
class CompactionTimelineViewModel @Inject constructor(
    private val repository: CompactionRepository
) : ViewModel() {

    private val _cards = MutableStateFlow<List<TimelineBatchCard>>(emptyList())
    val cards: StateFlow<List<TimelineBatchCard>> = _cards.asStateFlow()

    private var loadedFor = -1L

    fun load(conversationId: Long) {
        if (loadedFor == conversationId) return
        loadedFor = conversationId
        viewModelScope.launch {
            repository.observeBatches(conversationId).collect { batches ->
                _cards.value = batches.map { b ->
                    // 覆盖消息范围：显示被覆盖消息首尾内容摘要
                    val msgs = repository.coveredMessages(
                        conversationId, b.coveredMsgFrom, b.coveredMsgTo
                    )
                    TimelineBatchCard(
                        id = b.id,
                        summaryLevel = b.summaryLevel,
                        tokensSaved = b.tokensSaved,
                        userEdited = b.userEdited,
                        degraded = b.summaryContent.startsWith(CompactionEngine.DEGRADED_PREFIX),
                        createdAt = b.createdAt,
                        fromPreview = preview(msgs.firstOrNull()?.content),
                        toPreview = preview(msgs.lastOrNull()?.content)
                    )
                }
            }
        }
    }

    private fun preview(content: String?): String {
        val text = content?.trim().orEmpty()
        return if (text.length <= 24) text else text.take(24) + "…"
    }
}

/**
 * 压缩历史时间线（契约 §6）：每批卡片显示摘要层级 summaryLevel、覆盖消息范围
 * （被覆盖消息首尾内容摘要）、tokensSaved、「已编辑」徽标（userEdited）、
 * 「已降级压缩」标记，点击 onOpenBatch(batchId) 进入批次详情。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompactionTimelineScreen(
    conversationId: Long, onBack: () -> Unit, onOpenBatch: (Long) -> Unit
) {
    val vm: CompactionTimelineViewModel = hiltViewModel()
    val cards by vm.cards.collectAsState()
    LaunchedEffect(conversationId) { vm.load(conversationId) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("压缩时间线") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        if (cards.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("暂无压缩记录", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(cards, key = { it.id }) { card ->
                    TimelineBatchCardItem(card = card, onClick = { onOpenBatch(card.id) })
                }
            }
        }
    }
}

@Composable
private fun TimelineBatchCardItem(card: TimelineBatchCard, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), onClick = onClick) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LevelBadge(card.summaryLevel)
                Spacer(modifier = Modifier.width(8.dp))
                if (card.userEdited) {
                    TagBadge(text = "已编辑", container = MaterialTheme.colorScheme.primaryContainer)
                    Spacer(modifier = Modifier.width(6.dp))
                }
                if (card.degraded) {
                    TagBadge(text = "已降级压缩", container = MaterialTheme.colorScheme.errorContainer)
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    "节省约 ${card.tokensSaved} tokens",
                    style = MaterialTheme.typography.labelMedium
                )
            }
            Text(
                "覆盖范围：${card.fromPreview} … ${card.toPreview}",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                formatTime(card.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun LevelBadge(summaryLevel: Int) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            "摘要层级 L$summaryLevel",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun TagBadge(text: String, container: androidx.compose.ui.graphics.Color) {
    Surface(shape = RoundedCornerShape(4.dp), color = container) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium
        )
    }
}

/** 时间显示 yyyy-MM-dd HH:mm（契约 §9） */
internal fun formatTime(ts: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ts))
