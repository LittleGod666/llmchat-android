package com.example.llmchat.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 单例 DataStore（文件名 settings）
private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * 设置数据存储（DataStore<Preferences> 封装）。
 * T5 设置页读写、T4 压缩引擎读取，均注入本类使用。
 * 每个键提供 suspend Flow 读取 + suspend 写入方法。
 */
@Singleton
class SettingsDataStore @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val dataStore: DataStore<Preferences> get() = context.settingsDataStore

    // ---------- 键定义 ----------
    private val keyThemeMode = stringPreferencesKey("theme_mode")                 // system | light | dark
    private val keyContextWindow = intPreferencesKey("context_window")            // 上下文窗口（token）
    private val keyMaxResponseTokens = intPreferencesKey("max_response_tokens")   // 最大回复 token
    private val keyCompactionThresholdPct = floatPreferencesKey("compaction_threshold_pct") // 压缩触发阈值
    private val keyRecentTurnsK = intPreferencesKey("recent_turns_k")             // 保留最近 K 轮
    private val keySummaryModel = stringPreferencesKey("summary_model")           // 摘要模型
    private val keyAutoCompact = booleanPreferencesKey("auto_compact")            // 自动压缩开关
    private val keyTokenCalibFactor = floatPreferencesKey("token_calib_factor")   // token 校准系数

    // ---------- 读取（Flow） ----------

    /** 主题模式：system / light / dark */
    val themeMode: Flow<String> = dataStore.data.map { it[keyThemeMode] ?: "system" }

    /** 上下文窗口大小（token），默认 65536 */
    val contextWindow: Flow<Int> = dataStore.data.map { it[keyContextWindow] ?: 65536 }

    /** 最大回复 token 数，默认 4096 */
    val maxResponseTokens: Flow<Int> = dataStore.data.map { it[keyMaxResponseTokens] ?: 4096 }

    /** 压缩触发阈值（占上下文窗口比例），默认 0.75 */
    val compactionThresholdPct: Flow<Float> = dataStore.data.map { it[keyCompactionThresholdPct] ?: 0.75f }

    /** 摘要层保留最近 K 轮，默认 6 */
    val recentTurnsK: Flow<Int> = dataStore.data.map { it[keyRecentTurnsK] ?: 6 }

    /** 摘要模型（空表示用当前会话模型） */
    val summaryModel: Flow<String> = dataStore.data.map { it[keySummaryModel] ?: "" }

    /** 是否自动压缩，默认 true */
    val autoCompact: Flow<Boolean> = dataStore.data.map { it[keyAutoCompact] ?: true }

    /** token 估算校准系数，默认 1.0 */
    val tokenCalibFactor: Flow<Float> = dataStore.data.map { it[keyTokenCalibFactor] ?: 1.0f }

    // ---------- 写入（suspend） ----------

    suspend fun setThemeMode(value: String) {
        dataStore.edit { it[keyThemeMode] = value }
    }

    suspend fun setContextWindow(value: Int) {
        dataStore.edit { it[keyContextWindow] = value }
    }

    suspend fun setMaxResponseTokens(value: Int) {
        dataStore.edit { it[keyMaxResponseTokens] = value }
    }

    suspend fun setCompactionThresholdPct(value: Float) {
        dataStore.edit { it[keyCompactionThresholdPct] = value }
    }

    suspend fun setRecentTurnsK(value: Int) {
        dataStore.edit { it[keyRecentTurnsK] = value }
    }

    suspend fun setSummaryModel(value: String) {
        dataStore.edit { it[keySummaryModel] = value }
    }

    suspend fun setAutoCompact(value: Boolean) {
        dataStore.edit { it[keyAutoCompact] = value }
    }

    suspend fun setTokenCalibFactor(value: Float) {
        dataStore.edit { it[keyTokenCalibFactor] = value }
    }
}
