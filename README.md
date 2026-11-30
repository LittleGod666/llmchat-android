# LLMChat — Android 15 大模型聊天应用

Kotlin + Jetpack Compose 原生 Android 聊天客户端（minSdk 31 / Android 12+，targetSdk 36，可在 Android 15 设备正常运行）。支持多服务商 API 管理、自定义提示词、人格（Persona）、SSE 流式对话，以及核心亮点功能 **【可编辑记忆压缩】**：自动上下文压缩的摘要可查看、可编辑、可回滚，并带「遗漏检查」，确保自动压缩不丢失不该丢失的内容。

## 功能清单

- **多服务商 API 管理**：自定义 baseUrl / API Key（Android Keystore AES-256-GCM 加密存储）/ 模型列表 / 采样参数；DeepSeek 官方预置（`https://api.deepseek.com/v1`，deepseek-chat / deepseek-reasoner）；「测试连接」一键验证；OpenAI 兼容协议适配器接口，其它兼容服务商零成本接入。
- **自定义提示词**：模板库（`{{变量}}` 占位符，自动提取、填值替换、待填提醒），一键复制/插入。
- **自定义人格（Persona）**：名称 / emoji 头像 / 系统提示词 / 绑定服务商+模型+采样参数 / 开场白。
- **上下文压缩引擎**：三层上下文装配（持久层 system → 摘要层 → 原文层）+ 滚动摘要（金字塔「摘要的摘要」）+ 原文可追溯；token 启发式估算（中/英/代码加权，每模型校准系数）；自动压缩（阈值可配）+ 手动「压缩」按钮；失败降级「保头保尾截断」并标记。
- **★ 可编辑记忆压缩**（详见下节）。
- **聊天体验**：SSE 流式输出、停止/重新生成/编辑/删除/复制消息、Markdown 自绘渲染（标题/列表/表格/代码块高亮+复制按钮）、顶栏 token 占用条、深浅色主题（Material 3 动态取色）。
- **会话管理**：搜索（标题+内容）、置顶、归档、自动标题、导出 Markdown/JSON。

## 【可编辑记忆压缩】使用说明

自动压缩会把旧消息折叠成摘要以节省 token；本功能让你随时检查、修改摘要内容，防止关键信息被压缩丢失：

1. **压缩历史入口**：聊天页顶栏「上下文」→ 进入压缩历史时间线。每批显示摘要层级（L*n*）、覆盖的消息范围、节省 token、「已编辑」徽标、「已降级压缩」标记。
2. **批次详情**：点任意批次进入详情页：
   - **编辑摘要**：多行编辑器直接修改摘要文本，「保存」即生成新版本（`我的编辑版`）；保存时若摘要超预算会提示精简或合并；内容冲突（别处已更新）会提示并刷新，不会静默覆盖。
   - **版本回滚**：版本历史列出 `模型原始版` / `我的编辑版` / `合并版`，任选两条做行级 diff 对比，一键「回滚到此版本」。
   - **遗漏检查**：压缩时抽取的「关键事实清单」与当前摘要逐条对照，未命中的标红「疑似遗漏」，点「补入摘要」一键追加进编辑器再保存。
   - **撤销压缩**：作废该批次、被覆盖的原文消息放回上下文，token 占用即时刷新（有二次确认）。
3. **编辑保护**：你编辑过的摘要（`user_edited=true`）参与自动合并时必须以你的版本为基底，且需要在批次详情确认后才落库——**自动合并绝不静默覆盖你的编辑**。
4. **被覆盖原文**：批次详情内可逐条展开查看，消息永不物理删除。

## 技术栈

| 层 | 选型 |
|---|---|
| 语言/UI | Kotlin 2.1 + Jetpack Compose + Material 3 |
| 架构 | 单 Activity + Navigation Compose；MVVM + MVI（StateFlow/Channel） |
| 依赖注入 | Hilt 2.52 |
| 持久化 | Room 2.6.1（7 实体：providers/personas/conversations/messages/compaction_batches/summary_revisions/prompt_templates）+ DataStore |
| 网络 | OkHttp 4.12 + kotlinx.serialization；SSE 响应体流式读取 |
| Key 安全 | Android Keystore AES-256-GCM，DB 只存密文 |
| Token 估算 | 加权字符启发式（中文≈1字/token、英文≈4字符/token、符号≈3字符/token） |

## 编译步骤

**环境要求**：JDK 17+（本机使用 Android Studio 自带 JBR 21）、Android SDK（已装 platform android-36 与 build-tools 36.0.0）。

```powershell
# Windows PowerShell
$env:JAVA_HOME = "D:\Android Studio\jbr"     # 换成本机 JDK 路径
.\gradlew.bat assembleDebug
```

产物：`app\build\outputs\apk\debug\app-debug.apk`（安装到 Android 12+ 设备即可运行）。

**Android Studio 打开**：`File → Open` 选择本目录，等待 Gradle Sync 完成，直接 Run 即可。如 SDK 路径不同，修改 `local.properties` 的 `sdk.dir`。

> 依赖仓库已配置阿里云镜像（settings.gradle.kts）+ google()/mavenCentral() 兜底，国内网络可直接构建。

## 目录结构

```
app/src/main/java/com/example/llmchat/
├── di/                 # Hilt 模块（Database/Network/Dispatcher）
├── data/
│   ├── local/          # Room 实体/DAO/AppDatabase、SettingsDataStore
│   ├── remote/         # （预留）
│   ├── provider/       # LlmProviderAdapter 接口 + OpenAiCompatAdapter（SSE）
│   ├── security/       # CryptoManager（Keystore AES-GCM）
│   └── repository/     # Conversation/Provider/Persona/Prompt/Compaction 仓库
├── domain/
│   ├── model/          # ApiMessage/ChatRequest/StreamChunk/TokenUsage
│   └── usecase/        # BuildContext/GenerateSummary/MergeSummary/SaveRevision/
│                       # RevertRevision/Uncompact/CheckCoverage/ApplyPromptTemplate
├── context/            # 上下文压缩引擎：TokenEstimator/ContextWindowManager/CompactionEngine
└── ui/
    ├── navigation/     # NavGraph（MainActivity）
    ├── chat/           # 聊天页（流式、MarkdownText 自绘渲染、token 占用条）
    ├── conversations/  # 会话列表（搜索/置顶/归档/导出）
    ├── compaction/     # ★ 压缩历史时间线 + 批次详情（编辑/回滚/遗漏检查/撤销）
    ├── providers/      # 服务商管理
    ├── personas/       # 人格管理
    ├── prompts/        # 提示词库
    ├── settings/       # 设置（压缩策略/主题）
    └── theme/          # Material 3 主题
docs/CONTRACT.md        # 团队共享契约（实体/接口/签名规范）
```

## 测试

单元测试（纯 JVM，JUnit4，位于 `app/src/test/`）：

```powershell
.\gradlew.bat testDebugUnitTest
```

| 测试类 | 覆盖 |
|---|---|
| `TokenEstimatorTest` | 中/英/混合/符号加权、校准系数、消息开销 |
| `ContextWindowManagerTest` | 三层装配顺序、摘要排序、pinned+K 轮原文层、预算公式、超预算丢弃顺序（非 pinned 先丢） |
| `LineDiffTest` | 行级 LCS diff 的增/删/改 |
| `ApplyPromptTemplateTest` | 变量替换、缺失保留占位、提取去重保序、待填清单 |

说明：`MergeSummary` 的编辑保护为「merge() 出预览 → confirmMerge() 二次确认落库」两段式，其中合并计划校验逻辑依赖 DAO 与摘要引擎协作，纯 JVM 测试无法覆盖（需 Android 运行时或 mock 框架），以集成验证为准。
