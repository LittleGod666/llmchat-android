package com.example.llmchat.ui.conversations

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.llmchat.data.local.dao.PersonaDao
import com.example.llmchat.data.local.entity.PersonaEntity
import com.example.llmchat.data.repository.ConversationListItem
import com.example.llmchat.data.repository.ConversationRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 会话列表界面状态 */
data class ConversationsUiState(
    val query: String = "",
    val items: List<ConversationListItem> = emptyList(),
    val personas: List<PersonaEntity> = emptyList()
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
    personaDao: PersonaDao
) : ViewModel() {

    private val queryFlow = MutableStateFlow("")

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
}
