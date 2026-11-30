package com.example.llmchat.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.llmchat.data.local.SettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 设置页 ViewModel：包装 T1 的 SettingsDataStore（Flow 读 + suspend 写），
 * 对 UI 暴露 StateFlow 与写入方法；写入即持久化，供 T4 压缩引擎读取。
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsDataStore: SettingsDataStore
) : ViewModel() {

    /** 主题模式：system / light / dark */
    val themeMode: StateFlow<String> = settingsDataStore.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "system")

    /** 上下文窗口（token） */
    val contextWindow: StateFlow<Int> = settingsDataStore.contextWindow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 65536)

    /** 最大回复 token */
    val maxResponseTokens: StateFlow<Int> = settingsDataStore.maxResponseTokens
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 4096)

    /** 压缩触发阈值（0~1 比例；UI 按百分比展示） */
    val compactionThresholdPct: StateFlow<Float> = settingsDataStore.compactionThresholdPct
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0.75f)

    /** 保留最近 K 轮 */
    val recentTurnsK: StateFlow<Int> = settingsDataStore.recentTurnsK
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 6)

    /** 摘要模型（空 = 用当前会话模型） */
    val summaryModel: StateFlow<String> = settingsDataStore.summaryModel
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    /** 自动压缩开关 */
    val autoCompact: StateFlow<Boolean> = settingsDataStore.autoCompact
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** token 估算校准系数 */
    val tokenCalibFactor: StateFlow<Float> = settingsDataStore.tokenCalibFactor
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1.0f)

    fun setThemeMode(value: String) {
        viewModelScope.launch { settingsDataStore.setThemeMode(value) }
    }

    fun setContextWindow(value: Int) {
        viewModelScope.launch { settingsDataStore.setContextWindow(value) }
    }

    fun setMaxResponseTokens(value: Int) {
        viewModelScope.launch { settingsDataStore.setMaxResponseTokens(value) }
    }

    /** 入参为百分比数值（如 75），落库为 0~1 比例（0.75） */
    fun setCompactionThresholdPct(percent: Int) {
        viewModelScope.launch { settingsDataStore.setCompactionThresholdPct(percent / 100f) }
    }

    fun setRecentTurnsK(value: Int) {
        viewModelScope.launch { settingsDataStore.setRecentTurnsK(value) }
    }

    fun setSummaryModel(value: String) {
        viewModelScope.launch { settingsDataStore.setSummaryModel(value.trim()) }
    }

    fun setAutoCompact(value: Boolean) {
        viewModelScope.launch { settingsDataStore.setAutoCompact(value) }
    }

    fun setTokenCalibFactor(value: Float) {
        viewModelScope.launch { settingsDataStore.setTokenCalibFactor(value) }
    }
}
