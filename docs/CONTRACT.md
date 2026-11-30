# LLMChat 共享契约（所有模块必须逐字遵守）

工程根：`C:\Users\Administrator\Desktop\chat`，单模块 `app`，包根 `com.example.llmchat`
（源码目录 `app/src/main/java/com/example/llmchat/`）。

## 0. 构建环境（已探明，直接使用）

| 项 | 值 |
|---|---|
| JAVA_HOME | `D:\Android Studio\jbr`（OpenJDK 21） |
| Android SDK | `C:\Users\Administrator\AppData\Local\Android\Sdk` |
| 平台 | android-36 已装（compileSdk 36 / targetSdk 36 / minSdk 31） |

- `local.properties` 写 `sdk.dir=C\:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk`；
- `gradle.properties` 必须含 `android.suppressUnsupportedCompileSdk=36`；
- gradle wrapper 直接复制 `D:\AndroidStudioProject\F1\gradle\wrapper\gradle-wrapper.jar` 及
  `gradlew` / `gradlew.bat`（如缺失可换 bbb/F2 同路径）；`gradle-wrapper.properties` 的
  distributionUrl 用腾讯镜像 `https://mirrors.cloud.tencent.com/gradle/gradle-8.11.1-bin.zip`；
- 仓库（settings.gradle.kts pluginManagement + dependencyResolutionManagement）：
  阿里云镜像 `https://maven.aliyun.com/repository/public` 与
  `https://maven.aliyun.com/repository/google` 在前，google() / mavenCentral() 兜底。

## 1. 版本目录（gradle/libs.versions.toml 固定这些版本）

插件：android.application 8.9.2、kotlin(android/compose/serialization) 2.1.0、ksp 2.1.0-1.0.29、hilt 2.52。

依赖：
- androidx.core:core-ktx:1.15.0；androidx.activity:activity-compose:1.9.3
- androidx.compose:compose-bom:2024.12.01（ui、material3、material-icons-extended、ui-tooling-preview）
- androidx.lifecycle:lifecycle-runtime-ktx:2.8.7、lifecycle-viewmodel-compose:2.8.7
- androidx.navigation:navigation-compose:2.8.5
- com.google.dagger:hilt-android:2.52 + hilt-compiler(ksp) + androidx.hilt:hilt-navigation-compose:1.2.0
- androidx.room:room-runtime:2.6.1、room-ktx:2.6.1、room-compiler(ksp)
- androidx.datastore:datastore-preferences:1.1.1
- androidx.security:security-crypto:1.1.0-alpha06
- com.squareup.okhttp3:okhttp:4.12.0、logging-interceptor:4.12.0
- org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3、kotlinx-coroutines-android:1.9.0
- 测试：junit:4.13.2、kotlinx-coroutines-test:1.9.0

不用 Retrofit（SSE 用 OkHttp 响应体流式读取即可）；不用 Markwon（Markdown 自绘）。

## 2. Room 实体（data/local/entity/，字段与类型逐字一致）

```
@Entity(tableName = "providers")
ProviderEntity(id: Long = 0 PK autoGenerate, name: String, baseUrl: String,
  apiKeyEncrypted: String, protocol: String = "openai_compat",
  modelsJson: String = "[]", defaultParamsJson: String = "{}",
  enabled: Boolean = true, createdAt: Long)

@Entity(tableName = "personas")
PersonaEntity(id: Long = 0, name: String, avatar: String = "", systemPrompt: String = "",
  providerId: Long? = null, model: String = "", paramsJson: String = "{}",
  greeting: String = "", createdAt: Long)

@Entity(tableName = "conversations")
ConversationEntity(id: Long = 0, title: String, personaId: Long? = null,
  providerId: Long? = null, model: String = "", paramsJson: String = "{}",
  pinned: Boolean = false, archived: Boolean = false,
  contextConfigJson: String = "{}", createdAt: Long, updatedAt: Long)

@Entity(tableName = "messages", indices = [conversationId, supersededByBatch])
MessageEntity(id: Long = 0, conversationId: Long, role: String, content: String,
  tokenEstimate: Int = 0, status: String = "done",  // pending|streaming|done|error|stopped
  error: String? = null, pinned: Boolean = false,
  supersededByBatch: Long? = null, rawJson: String? = null, createdAt: Long)

@Entity(tableName = "compaction_batches", indices = [conversationId])
CompactionBatchEntity(id: Long = 0, conversationId: Long, summaryContent: String,
  summaryLevel: Int = 0, coveredMsgFrom: Long, coveredMsgTo: Long,
  modelUsed: String = "", tokensSaved: Int = 0,
  userEdited: Boolean = false, editCount: Int = 0,
  factsJson: String? = null, createdAt: Long, updatedAt: Long)

@Entity(tableName = "summary_revisions", indices = [batchId])
SummaryRevisionEntity(id: Long = 0, batchId: Long, content: String,
  source: String,  // model | user | merged
  createdAt: Long)

@Entity(tableName = "prompt_templates")
PromptTemplateEntity(id: Long = 0, title: String, content: String,
  variablesJson: String = "[]", createdAt: Long)
```

AppDatabase：`data/local/AppDatabase.kt`，version 1，含以上 7 个实体，导出 schema
（ksp arg `room.schemaLocation` 指到 `app/schemas`）。

## 3. DAO 约定（data/local/dao/，每实体一个 Dao，全部 suspend + Flow）

通用：`@Insert suspend fun insert(e): Long`、`@Update suspend fun update(e)`、
`@Delete suspend fun delete(e)`、`@Query("SELECT * FROM x WHERE id=:id") fun observeById(id): Flow<X?>`。

MessageDao 特有：
- `observeByConversation(conversationId: Long): Flow<List<MessageEntity>>`（按 createdAt,id 升序）
- `suspend latestByConversation(conversationId: Long): MessageEntity?`
- `suspend pinnedByConversation(conversationId: Long): List<MessageEntity>`
- `suspend rangeIn(conversationId: Long, fromId: Long, toId: Long): List<MessageEntity>`
- `suspend setSuperseded(ids: List<Long>, batchId: Long)`（UPDATE ... SET supersededByBatch=:batchId WHERE id IN (:ids)）
- `suspend clearSuperseded(batchId: Long)`（撤销压缩用）
- `suspend countByConversation(conversationId: Long): Int`

CompactionBatchDao 特有：`observeByConversation`、`observeById`、`suspend getById`。
SummaryRevisionDao 特有：`observeByBatch(batchId): Flow<List<SummaryRevisionEntity>>`、`insert` 返回 Long。
ConversationDao 特有：`observeAll()`（pinned DESC, updatedAt DESC）、`observeSearch(q)`、`suspend touch(id, updatedAt)`。

## 4. domain/model（T1 创建，全模块共用）

```kotlin
data class ApiMessage(val role: String, val content: String)   // role: system|user|assistant
data class TokenUsage(val promptTokens: Int = 0, val completionTokens: Int = 0)
sealed interface StreamChunk {
  data class Delta(val text: String) : StreamChunk
  data class Done(val usage: TokenUsage? = null) : StreamChunk
  data class Error(val httpCode: Int = 0, val message: String, val retryable: Boolean = false) : StreamChunk
}
data class ChatRequest(val messages: List<ApiMessage>, val model: String,
  val temperature: Double? = null, val topP: Double? = null,
  val maxTokens: Int? = null, val stream: Boolean = true)
```

## 5. data/provider（T2）

```kotlin
interface LlmProviderAdapter {
  fun streamChat(baseUrl: String, apiKey: String, request: ChatRequest): Flow<StreamChunk>
}
class OpenAiCompatAdapter @Inject constructor(client: OkHttpClient, json: Json) : LlmProviderAdapter
// POST {baseUrl}/chat/completions，body 用 kotlinx.serialization；SSE 逐行读 "data: "，"[DONE]" 结束；
// 解析 choices[0].delta.content；错误码映射到 StreamChunk.Error（401/429 retryable）。
```

- `data/security/CryptoManager.kt`（T2）：Android Keystore AES-GCM 加解密 API Key 的封装
  （fun encrypt(plain: String): String / fun decrypt(cipher: String): String，Base64 存储）。
- `data/repository/ProviderRepository.kt`（T2）：providers CRUD + `suspend testConnection(baseUrl, apiKey): Result<String>`
  （GET {baseUrl}/models，带 Bearer）+ save 时加密 key、读取时解密的接口约定：
  `suspend fun decryptedKey(id: Long): String`。

## 6. UI 接线契约（NavGraph 由 T1 写，签名逐字一致；各屏由对应组实现）

```kotlin
@Composable fun ui.conversations.ConversationsScreen(
  onOpenChat: (Long) -> Unit, onOpenProviders: () -> Unit, onOpenPersonas: () -> Unit,
  onOpenPrompts: () -> Unit, onOpenSettings: () -> Unit, onOpenCompaction: (Long) -> Unit)   // T3
@Composable fun ui.chat.ChatScreen(
  conversationId: Long, onBack: () -> Unit, onOpenCompaction: (Long) -> Unit)               // T3
@Composable fun ui.providers.ProvidersScreen(onBack: () -> Unit)                            // T2
@Composable fun ui.personas.PersonasScreen(onBack: () -> Unit)                              // T5
@Composable fun ui.prompts.PromptsScreen(onBack: () -> Unit)                                // T5
@Composable fun ui.settings.SettingsScreen(onBack: () -> Unit)                              // T5
@Composable fun ui.compaction.CompactionTimelineScreen(
  conversationId: Long, onBack: () -> Unit, onOpenBatch: (Long) -> Unit)                    // T4
@Composable fun ui.compaction.CompactionBatchScreen(
  conversationId: Long, batchId: Long, onBack: () -> Unit)                                  // T4
```

路由：`conversations`、`chat/{conversationId}`、`providers`、`personas`、`prompts`、
`settings`、`compaction/{conversationId}`、`compactionBatch/{conversationId}/{batchId}`
（Long navArgument）。

- `MainActivity`（@AndroidEntryPoint，enableEdgeToEdge + NavHost）+ `LlmChatApp`（@HiltAndroidApp）由 T1 写；
- `ui/theme/`（T1）：`LlmChatTheme`（Material3，动态取色 minSdk31 直接支持，深浅色跟随系统）；
- **T1 必须为上表每个 Screen 在对应包内生成可编译占位实现**（文件名 XxxScreen.kt，内部
  Scaffold + Text 占位 + 返回按钮），后续组直接整体替换该文件内容；
- ViewModel 一律 `hiltViewModel()` 在各屏内部获取，不跨模块传递。

## 7. data/repository 分工（文件不重叠）

| 文件 | 归属 |
|---|---|
| ProviderRepository.kt | T2 |
| ConversationRepository.kt（会话+消息 CRUD、导出 Markdown/JSON） | T3 |
| CompactionRepository.kt（批次/revision 读写、撤销、回滚） | T4 |
| PersonaRepository.kt、PromptRepository.kt | T5 |

## 8. T4 压缩引擎契约（核心新功能，详见 T4 任务书）

- `context/TokenEstimator.kt`：加权字符启发式——中文字符 1 字≈1 token；英文/数字 4 字符≈1 token；
  代码符号密集段 3 字符≈1 token；按混合比例加权求和；每模型校准系数（Map，默认 1.0）。
- `context/ContextWindowManager.kt`：三层装配（持久层 system：全局指令→人格→会话提示词；
  摘要层：各批次**当前生效版本**（默认最新 user 版，否则 model 版）按 summaryLevel 升序拼接；
  原文层：pinned + 最近 K 轮未被覆盖消息），预算 = contextWindow - maxResponseTokens - 5%。
- `context/CompactionEngine.kt` + `domain/usecase/`：`BuildContext`、`GenerateSummary`（分段结构化摘要：
  关键事实/结论与决定/用户偏好与约束/代码与文件状态/未决问题，同时产出 factsJson 事实清单）、
  `MergeSummary`（金字塔「摘要的摘要」）、`SaveRevision`（source=user，userEdited=true，editCount+1，
  updatedAt 校验乐观锁）、`RevertRevision`、`Uncompact`（clearSuperseded + 作废 batch）、
  `CheckCoverage`（factsJson 与当前摘要逐条对照返回未命中清单）。
- 编辑保护：`user_edited=true` 的批次参与 MergeSummary 时必须以用户版为基底且返回需确认标志，
  UI 弹确认，绝不静默覆盖。
- 摘要生成调用走 `LlmProviderAdapter.streamChat`（用设置中的摘要模型或当前会话模型），
  失败重试 2 次，仍失败降级「保头保尾截断」并在 UI 标记。

## 9. 通用约定

- 全部 Kotlin + coroutines/Flow；错误分类文案：401「API Key 无效」、429「请求限流，已退避重试」、
  超时「连接超时」、断网「网络不可用」；
- 中文 UI 文案；时间显示 `yyyy-MM-dd HH:mm`；
- 不引入本契约之外的新依赖；需要变更契约时在本文件追加「变更记录」并告知 lead。
