package com.example.llmchat.ui.conversations

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.llmchat.data.local.dao.PersonaDao
import com.example.llmchat.data.local.dao.ProviderDao
import com.example.llmchat.data.local.entity.PersonaEntity
import com.example.llmchat.data.repository.ConversationListItem
import com.example.llmchat.data.repository.ConversationRepository
import com.example.llmchat.data.repository.ProviderRepository
import com.example.llmchat.domain.usecase.ImportConversation
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 会话列表界面状态 */
data class ConversationsUiState(
    val query: String = "",
    val items: List<ConversationListItem> = emptyList(),
    val personas: List<PersonaEntity> = emptyList()
)

/** 导入进行中状态 */
data class ImportUiState(
    val running: Boolean = false,
    val phase: String = "",
    val detail: String = "",
    val error: String? = null
)

/** 主页余额胶囊状态 */
data class BalanceUiState(
    val visible: Boolean = false,
    val providerName: String = "",
    val display: String = "", // 如 "¥12.34" 或 "¥12.34 / $1.00"
    val loading: Boolean = false,
    val failed: Boolean = false
)

/**
 * 会话列表 ViewModel（契约 §6：hiltViewModel() 在 ConversationsScreen 内部获取）。
 * 会话列表 + 末条消息预览 + 搜索（标题 LIKE + 消息内容补搜，见 ConversationRepository.observeSearch）；
 * 新建会话可选 Persona（直接读 PersonaDao——PersonaRepository 属 T5，不越界引用）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ConversationsViewModel @Inject constructor(
    private val repository: ConversationRepository,
    personaDao: PersonaDao,
    private val providerDao: ProviderDao,
    private val providerRepository: ProviderRepository,
    @ApplicationContext private val context: Context,
    private val importConversation: ImportConversation
) : ViewModel() {

    private val queryFlow = MutableStateFlow("")

    /** 导入状态 */
    private val _importState = MutableStateFlow(ImportUiState())
    val importState: StateFlow<ImportUiState> = _importState

    /** 余额胶囊状态 */
    private val _balanceState = MutableStateFlow(BalanceUiState())
    val balanceState: StateFlow<BalanceUiState> = _balanceState

    init {
        refreshBalance()
    }

    /**
     * 刷新主页余额：取第一个启用的服务商（与聊天兜底链同源），
     * 失败静默显示「余额不可用」，不影响主流程。
     */
    fun refreshBalance() {
        viewModelScope.launch {
            _balanceState.value = _balanceState.value.copy(loading = true, failed = false)
            val provider = providerDao.observeAll().first().firstOrNull { it.enabled }
            if (provider == null) {
                _balanceState.value = BalanceUiState()
                return@launch
            }
            _balanceState.value = _balanceState.value.copy(visible = true, providerName = provider.name)
            val result = providerRepository.fetchBalance(provider.id)
            _balanceState.value = result.fold(
                onSuccess = { balance ->
                    val display = balance.infos.joinToString(" / ") { info ->
                        val symbol = when (info.currency) {
                            "CNY" -> "¥"
                            "USD" -> "$"
                            else -> info.currency + " "
                        }
                        symbol + info.totalBalance
                    }
                    BalanceUiState(
                        visible = true,
                        providerName = provider.name,
                        display = if (display.isBlank()) "余额不可用" else display,
                        loading = false,
                        failed = !balance.isAvailable
                    )
                },
                onFailure = {
                    BalanceUiState(visible = true, providerName = provider.name, loading = false, failed = true)
                }
            )
        }
    }

    val uiState: StateFlow<ConversationsUiState> = queryFlow
        .flatMapLatest { q ->
            val listFlow = if (q.isBlank()) repository.observeListItems()
            else repository.observeSearch(q)
            combine(listFlow, personaDao.observeAll()) { items, personas ->
                ConversationsUiState(query = q, items = items, personas = personas)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConversationsUiState())

    /** 搜索框输入 */
    fun setQuery(q: String) {
        queryFlow.value = q
    }

    /**
     * 新建会话（可带 personaId：人格的 providerId / model / paramsJson 作为会话默认值），
     * 创建成功后回调 onCreated(conversationId) 导航到聊天页。
     */
    fun createConversation(title: String, personaId: Long?, onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            val persona = personaId?.let { id -> uiState.value.personas.firstOrNull { it.id == id } }
            val id = repository.createConversation(
                title = title.ifBlank { "新会话" },
                personaId = personaId,
                providerId = persona?.providerId,
                model = persona?.model ?: "",
                paramsJson = persona?.paramsJson ?: "{}"
            )
            onCreated(id)
        }
    }

    /** 置顶切换 */
    fun togglePinned(id: Long) {
        viewModelScope.launch { repository.togglePinned(id) }
    }

    /** 归档切换 */
    fun toggleArchived(id: Long) {
        viewModelScope.launch { repository.toggleArchived(id) }
    }

    /** 删除会话（连带消息） */
    fun deleteConversation(id: Long) {
        viewModelScope.launch { repository.deleteConversation(id) }
    }

    /** 导出 Markdown（仓库内拼装字符串） */
    suspend fun exportMarkdown(id: Long): String = repository.exportMarkdown(id)

    /** 导出 JSON（仓库内拼装字符串） */
    suspend fun exportJson(id: Long): String = repository.exportJson(id)

    // ==================== 会话导入（JSON / TXT） ====================

    /** 启动导入：读文件 → 解析 → 落库 →（超预算）预压缩；完成回调 onDone(conversationId) */
    fun startImport(uri: Uri, onDone: (Long) -> Unit) {
        if (_importState.value.running) return
        viewModelScope.launch {
            _importState.value = ImportUiState(running = true, phase = "读取文件")
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("无法读取所选文件")
                if (bytes.size > 30_000_000) throw IllegalStateException("文件过大（超过 30MB）")
                val fileName = queryDisplayName(uri) ?: "import.json"
                val result = importConversation(fileName, bytes) { p ->
                    _importState.value = ImportUiState(
                        running = p.phase != ImportConversation.Phase.DONE,
                        phase = phaseLabel(p.phase),
                        detail = p.message
                    )
                }
                if (result.error != null) {
                    _importState.value = ImportUiState(error = result.error)
                } else {
                    _importState.value = ImportUiState(
                        running = false,
                        phase = "导入完成",
                        detail = "共 ${result.messageCount} 条消息，约 ${result.estimatedTokens} token" +
                            (if (result.preCompacted) "，已自动预压缩" else "") +
                            (result.preCompactError?.let { "（预压缩失败：$it，已保留原文）" } ?: "")
                    )
                    onDone(result.conversationId)
                }
            } catch (e: Exception) {
                _importState.value = ImportUiState(error = e.message ?: "导入失败")
            }
        }
    }

    /** 关闭导入错误/完成提示 */
    fun dismissImportNotice() {
        _importState.value = ImportUiState()
    }

    private fun phaseLabel(p: ImportConversation.Phase): String = when (p) {
        ImportConversation.Phase.PARSING -> "解析中…"
        ImportConversation.Phase.CONVERTING -> "转换消息中…"
        ImportConversation.Phase.COMPACTING -> "预压缩中…"
        ImportConversation.Phase.DONE -> "导入完成"
        ImportConversation.Phase.FAILED -> "导入失败"
    }

    /** SAF Uri → 显示文件名 */
    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
