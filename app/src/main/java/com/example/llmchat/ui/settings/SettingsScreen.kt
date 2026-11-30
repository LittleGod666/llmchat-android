package com.example.llmchat.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.launch

/**
 * 设置页（契约 §6，T5）：
 * 主题三态（跟随系统/浅色/深色）、压缩策略配置（上下文窗口/最大回复/阈值%/最近 K 轮/
 * 摘要模型/自动压缩/token 校准系数）、网络安全说明、导出/备份/恢复入口、关于。
 * 数字输入均带校验，保存后落 SettingsDataStore（T4 压缩引擎可读）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    // 契约 §6：ViewModel 在屏内通过 hiltViewModel() 获取
    val viewModel: SettingsViewModel = hiltViewModel()

    val themeMode by viewModel.themeMode.collectAsState()
    val contextWindow by viewModel.contextWindow.collectAsState()
    val maxResponseTokens by viewModel.maxResponseTokens.collectAsState()
    val compactionThresholdPct by viewModel.compactionThresholdPct.collectAsState()
    val recentTurnsK by viewModel.recentTurnsK.collectAsState()
    val summaryModel by viewModel.summaryModel.collectAsState()
    val autoCompact by viewModel.autoCompact.collectAsState()
    val tokenCalibFactor by viewModel.tokenCalibFactor.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {

            // ==================== 外观：主题 ====================
            SectionTitle("外观")
            Text(
                text = "主题模式",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            val themeOptions = listOf("跟随系统", "浅色", "深色")
            val themeValues = listOf("system", "light", "dark")
            val selectedThemeIndex = themeValues.indexOf(themeMode).coerceAtLeast(0)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                themeOptions.forEachIndexed { index, label ->
                    SegmentedButton(
                        selected = index == selectedThemeIndex,
                        onClick = { viewModel.setThemeMode(themeValues[index]) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = themeOptions.size)
                    ) {
                        Text(label)
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

            // ==================== 压缩策略 ====================
            SectionTitle("压缩策略")
            Text(
                text = "以下配置供压缩引擎（T4）读取：预算 = 上下文窗口 − 最大回复 − 5%",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))

            // 数字输入：本地文本随库值初始化；点「保存」统一校验后写入
            var contextWindowText by remember(contextWindow) { mutableStateOf(contextWindow.toString()) }
            var maxResponseText by remember(maxResponseTokens) { mutableStateOf(maxResponseTokens.toString()) }
            // 阈值按百分比展示（库里存 0~1 比例）
            var thresholdText by remember(compactionThresholdPct) {
                mutableStateOf((compactionThresholdPct * 100).toInt().toString())
            }
            var recentTurnsText by remember(recentTurnsK) { mutableStateOf(recentTurnsK.toString()) }
            var summaryModelText by remember(summaryModel) { mutableStateOf(summaryModel) }
            var calibText by remember(tokenCalibFactor) { mutableStateOf(tokenCalibFactor.toString()) }

            var contextWindowError by remember { mutableStateOf<String?>(null) }
            var maxResponseError by remember { mutableStateOf<String?>(null) }
            var thresholdError by remember { mutableStateOf<String?>(null) }
            var recentTurnsError by remember { mutableStateOf<String?>(null) }
            var calibError by remember { mutableStateOf<String?>(null) }

            OutlinedTextField(
                value = contextWindowText,
                onValueChange = { contextWindowText = it; contextWindowError = null },
                label = { Text("上下文窗口（token）") },
                singleLine = true,
                isError = contextWindowError != null,
                supportingText = contextWindowError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = maxResponseText,
                onValueChange = { maxResponseText = it; maxResponseError = null },
                label = { Text("最大回复（token）") },
                singleLine = true,
                isError = maxResponseError != null,
                supportingText = maxResponseError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = thresholdText,
                onValueChange = { thresholdText = it; thresholdError = null },
                label = { Text("压缩触发阈值（%）") },
                singleLine = true,
                isError = thresholdError != null,
                supportingText = thresholdError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = recentTurnsText,
                onValueChange = { recentTurnsText = it; recentTurnsError = null },
                label = { Text("保留最近 K 轮") },
                singleLine = true,
                isError = recentTurnsError != null,
                supportingText = recentTurnsError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = summaryModelText,
                onValueChange = { summaryModelText = it },
                label = { Text("摘要模型（留空 = 当前会话模型）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = calibText,
                onValueChange = { calibText = it; calibError = null },
                label = { Text("token 校准系数（如 1.0）") },
                singleLine = true,
                isError = calibError != null,
                supportingText = calibError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )

            // 自动压缩开关（立即写入）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("自动压缩", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "上下文接近阈值时自动触发压缩",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = autoCompact, onCheckedChange = { viewModel.setAutoCompact(it) })
            }

            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    // 统一校验后写入 SettingsDataStore
                    var valid = true

                    val cw = contextWindowText.trim().toIntOrNull()
                    if (cw == null || cw < 1024 || cw > 1_048_576) {
                        contextWindowError = "请输入 1024~1048576 的整数"
                        valid = false
                    }

                    val mr = maxResponseText.trim().toIntOrNull()
                    if (mr == null || mr < 256 || mr > 1_048_576) {
                        maxResponseError = "请输入 256~1048576 的整数"
                        valid = false
                    } else if (cw != null && mr >= cw) {
                        maxResponseError = "须小于上下文窗口"
                        valid = false
                    }

                    val th = thresholdText.trim().toIntOrNull()
                    if (th == null || th < 1 || th > 100) {
                        thresholdError = "请输入 1~100 的整数"
                        valid = false
                    }

                    val rk = recentTurnsText.trim().toIntOrNull()
                    if (rk == null || rk < 1 || rk > 100) {
                        recentTurnsError = "请输入 1~100 的整数"
                        valid = false
                    }

                    val calib = calibText.trim().toFloatOrNull()
                    if (calib == null || calib < 0.1f || calib > 10.0f) {
                        calibError = "请输入 0.1~10 的数值"
                        valid = false
                    }

                    if (valid && cw != null && mr != null && th != null && rk != null && calib != null) {
                        viewModel.setContextWindow(cw)
                        viewModel.setMaxResponseTokens(mr)
                        viewModel.setCompactionThresholdPct(th)
                        viewModel.setRecentTurnsK(rk)
                        viewModel.setSummaryModel(summaryModelText)
                        viewModel.setTokenCalibFactor(calib)
                        scope.launch { snackbarHostState.showSnackbar("设置已保存") }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("保存压缩设置")
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

            // ==================== 安全说明 ====================
            SectionTitle("安全说明")
            Text(
                text = "· 网络请求默认仅使用 HTTPS 加密连接。" +
                    "API Key 使用 Android Keystore 加密存储，不落明文。\n" +
                    "· 如需连接自建 HTTP（明文）服务，须在 AndroidManifest 的 " +
                    "networkSecurityConfig 中显式配置 domain-config 放行该域名，" +
                    "并配合 usesCleartextTraffic；未显式放行的明文流量会被系统阻止。" +
                    "请仅在可信内网环境开启，谨防密钥泄露。",
                style = MaterialTheme.typography.bodyMedium
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

            // ==================== 导出 / 备份 / 恢复 ====================
            SectionTitle("导出 / 备份 / 恢复")
            // 说明：全量 JSON 导出依赖 ConversationRepository（T3）等数据面，
            // 由集成阶段接线；当前提供「设置导出为文本复制」的简单实现。
            OutlinedButton(
                onClick = {
                    // 简单实现：把当前设置导出为文本并复制到剪贴板
                    val text = buildString {
                        appendLine("LLMChat 设置导出（文本）")
                        appendLine("themeMode=$themeMode")
                        appendLine("contextWindow=$contextWindow")
                        appendLine("maxResponseTokens=$maxResponseTokens")
                        appendLine("compactionThresholdPct=$compactionThresholdPct")
                        appendLine("recentTurnsK=$recentTurnsK")
                        appendLine("summaryModel=$summaryModel")
                        appendLine("autoCompact=$autoCompact")
                        appendLine("tokenCalibFactor=$tokenCalibFactor")
                    }
                    clipboard.setText(AnnotatedString(text))
                    scope.launch { snackbarHostState.showSnackbar("设置文本已复制到剪贴板") }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("导出设置（复制文本）")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    // TODO：导出全部数据为 JSON 的实现放集成阶段，
                    // 由 ConversationRepository（T3）统一会话/消息导出后落盘或分享
                    scope.launch {
                        snackbarHostState.showSnackbar("导出全部数据（JSON）将在集成阶段接入 ConversationRepository")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("导出全部数据（JSON）")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    // TODO：备份恢复（导入 JSON 反序列化写库）留集成阶段与导出配套实现
                    scope.launch { snackbarHostState.showSnackbar("恢复备份将在集成阶段接入（TODO）") }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("恢复备份")
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

            // ==================== 关于 ====================
            SectionTitle("关于")
            Text("LLMChat", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "版本：1.0.0（占位，版本号/构建信息待接入 BuildConfig）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "本地优先的多模型聊天客户端：Room + DataStore + OkHttp SSE，支持人格、提示词模板与长对话压缩。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(32.dp))
        }
    }
}

/** 小节标题 */
@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}
