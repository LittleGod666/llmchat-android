# 安卓开发环境与远程真机工作流说明（可复用指南）

> 本文档提炼自 LLMChat 项目（Android 15 / Kotlin / Compose）在本机（Windows 被控机）+ RDP 远程开发场景下**实测可行**的完整工作流。其他 Android 项目可直接照搬配置与命令。

---

## 1. 本机环境（被控机）

| 项 | 路径 / 值 |
|---|---|
| Android Studio | `D:\Android Studio`（自带 JBR：`D:\Android Studio\jbr`，OpenJDK 21） |
| Android SDK | `C:\Users\Administrator\AppData\Local\Android\Sdk` |
| 已装平台 | android-34 / android-36 / android-36.1（build-tools 34.0.0 / 36.0.0 / 36.1.0） |
| adb | `...\Sdk\platform-tools\adb.exe`（版本 36.0.2） |
| Git | `D:\Git`（credential.helper=manager，GCM 凭据管理器存有 GitHub 凭据） |
| 可复用的 gradle wrapper | `D:\AndroidStudioProject\F1\gradle\wrapper\gradle-wrapper.jar`（bbb / F2 同路径可备选） |

> 注意：compileSdk 用已装平台（如 36）即可在 Android 15 设备正常运行；不必为 targetSdk 单独下载平台，但需在 `gradle.properties` 加 `android.suppressUnsupportedCompileSdk=<版本>` 抑制警告。

---

## 2. 工程构建（命令行，无需打开 Android Studio）

### 2.1 新项目必做配置

**`local.properties`**（不要提交 git）：
```properties
sdk.dir=C\:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk
```

**`gradle.properties`**（本项目实测要点）：
```properties
android.useAndroidX=true
android.suppressUnsupportedCompileSdk=36
# 沙箱/受限环境下禁 Kotlin daemon（daemon 要写 %LOCALAPPDATA% 会失败）
kotlin.compiler.execution.strategy=in-process
# 注册 Android Studio 自带 JBR，避免 AGP 下载新 JDK
org.gradle.java.installations.paths=D\:\\Android Studio\\jbr
```

**仓库镜像**（`settings.gradle.kts`，国内网络实测必要）：
```kotlin
pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google(); mavenCentral(); gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google(); mavenCentral()
    }
}
```

**gradle wrapper**：直接从已有项目复制 `gradle-wrapper.jar` + `gradlew(.bat)`，`gradle-wrapper.properties` 的 distributionUrl 用腾讯镜像：
```properties
distributionUrl=https\://mirrors.cloud.tencent.com/gradle/gradle-8.14.3-bin.zip
```
> Gradle 版本选 8.14.3：8.11 在 JDK 24 下跑测试任务报 "Type T not present"。

### 2.2 构建命令（PowerShell）

```powershell
$env:JAVA_HOME = 'D:\Android Studio\jbr'
$env:GRADLE_USER_HOME = 'C:\<项目>\.gradle-home'      # 重定向进工作区（沙箱禁写 ~/.gradle 时必须）
$env:ANDROID_SDK_HOME = 'C:\<项目>\.android-home'     # 同上
.\gradlew.bat assembleDebug          # 出 APK：app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat testDebugUnitTest      # 跑 JVM 单元测试
```

`.gitignore` 必含：`.gradle-home/`、`.android-home/`、`build/`、`local.properties`。

### 2.3 实测踩过的构建坑

| 坑 | 解法 |
|---|---|
| AGP 默认 buildTools 35.0.0 未装 | `app/build.gradle.kts` 钉 `buildToolsVersion = "36.0.0"` |
| `JdkImageTransform` 内部起 javac.exe 被沙箱拒绝（error=5） | Java source/target 降为 1.8（纯 Kotlin 工程无影响）；非沙箱机器可回 17 |
| Compose 构件 group 写成 `androidx.compose:ui`（BOM 失效） | 必须用 `androidx.compose.ui:ui`、`androidx.compose.material3:material3` 等 |
| AGP 8.9.x + Compose BOM 2024.12.01 + Kotlin 2.1.0 | 组合实测可用（libs.versions.toml 模板见本项目 `gradle/libs.versions.toml`） |
| 依赖下载走代理失败 | settings.gradle 配阿里云镜像在前、google()/mavenCentral() 兜底 |

---

## 3. 远程真机接入（RDP 场景）

RDP 自带 USB 重定向**带不动 ADB 复合设备**。三条实测路线：

### 3.1 SSH 反向隧道（推荐，被控机在公网/可开 22 端口时）

**原理**：手机 USB 插在「你面前的机器」上，把你那边的 adb server 端口反向隧道给被控机用。

1. **被控机**（一次性）：
   ```powershell
   Add-WindowsCapability -Online -Name OpenSSH.Server~~~~0.0.1.0
   Start-Service sshd; Set-Service sshd -StartupType Automatic
   New-NetFirewallRule -Name sshd -DisplayName 'OpenSSH Server' -Enabled True -Direction Inbound -Protocol TCP -Action Allow -LocalPort 22
   ```
   路由器/安全组把外网 22 转进该机器（与 RDP 3389 同理）。
2. **版本对齐铁律**：两台机器 adb 必须**同版本**（如都 36.0.2），否则高版本客户端会杀掉低版本服务端。直接把被控机的 `platform-tools` 文件夹拷过去最稳。
3. **你面前的机器**：
   ```powershell
   adb kill-server && adb devices      # 确认手机 device
   ssh -N -o StrictHostKeyChecking=accept-new -o ServerAliveInterval=30 -R 5037:127.0.0.1:5037 Administrator@被控机域名
   ```
   ⚠️ 转发目标必须写 `127.0.0.1` 而不是 `localhost`（localhost 可能解析成 IPv6 `::1`，adb server 只听 IPv4——连接通但握手被断）。
4. **被控机**（隧道建立前先释放本地 5037）：
   ```powershell
   adb kill-server                     # 本地 server 占用 5037 会让 -R 绑定失败
   $env:ADB_SERVER_SOCKET = 'tcp:127.0.0.1:5037'
   & 'C:\...\platform-tools\adb.exe' devices   # 即可看到远程手机
   ```
   之后所有 adb 命令都带上 `$env:ADB_SERVER_SOCKET` 环境变量。
5. 验证隧道是否真通（Node 一行探针）：
   ```js
   // 发送 ADB 握手 "host:version"（000c 是 12 位十六进制长度）
   net.connect(5037,'127.0.0.1').write('000chost:version')  // 收到 OKAY 即通
   ```

### 3.2 ADB 无线调试（同一局域网，Android 11+）
手机开发者选项开「无线调试」→ `adb pair IP:配对端口` → `adb connect IP:5555`；旧方法 `adb tcpip 5555` 也行。路由器不能开 AP 隔离。

### 3.3 VirtualHere（要当真 USB 用，含 fastboot）
你那边装 Server、被控机装 Client（免费版 1 设备），点 Use 后被控机把手机当本地 USB 设备。

> usbipd-win 不适合纯 Windows↔Windows（客户端只有 Linux/WSL）。

---

## 4. 真机测试工作流（adb 实用命令集）

```powershell
$adb = 'C:\Users\Administrator\AppData\Local\Android\Sdk\platform-tools\adb.exe'
$s = '<设备序列号>'                          # adb devices 里那一串
& $adb -s $s install -r 'C:\<项目>\app\build\outputs\apk\debug\app-debug.apk'
& $adb -s $s shell am start  -n <包名>/.MainActivity
& $adb -s $s shell am force-stop <包名>
& $adb -s $s shell screencap -p /sdcard/t.png; & $adb -s $s pull /sdcard/t.png <本地路径>
& $adb -s $s logcat -b crash -d -t 100       # ★ 崩溃专用缓冲区（Compose 闪退普通 logcat 里常看不到 FATAL）
& $adb -s $s logcat -d --pid=<PID> -t 300    # 只看本应用日志
& $adb -s $s shell pidof <包名>              # 取 PID
& $adb -s $s shell svc power stayon usb      # 测试期间保持屏幕常亮（息屏截图=全黑）
```

**模拟点击/输入**：
```
input tap x y                # 点击（坐标看截图）
input swipe x1 y1 x2 y2 ms   # 滑动
input text hello_world       # 输 ASCII（空格用 %s 或下划线）
input keyevent 66            # 回车（MIUI 输入法候选词必须回车才上屏，即使英文）
input keyevent 67            # 删除；4=返回；224=唤醒屏幕；123=光标到行尾
```

**精确坐标（Compose 界面）**：截图降采样坐标 ×实际/缩放比；更稳的是 uiautomator dump 拿 clickable 节点 bounds 求中心：
```powershell
& $adb -s $s shell uiautomator dump /sdcard/ui.xml
& $adb -s $s pull /sdcard/ui.xml
# 解析 <node clickable="true" bounds="[l,t][r,b]"> → 中心 ((l+r)/2, (t+b)/2)
```
> 注意：Compose 界面的 dump 里**文本常缺失**，按 bounds 区间找节点而不是按 text。

**实测经验**：
- 点击偶发吞点——每次操作后截图确认再进行下一步，别连发；
- 截图全黑 = 息屏了：`input keyevent 224` 唤醒 + `input swipe 720 2400 720 500 200` 上滑解锁；
- 时间戳/日志排查顺序：`logcat -d` → 看不到就 `-b crash` → 还不行加 `--pid`；
- 手机上配一次真实 API Key，后续测试都能复用。

---

## 5. Git / GitHub 同步（沙箱/代理环境）

### 5.1 推送（token 不落盘）
本机 git 全局配置了代理（`http.proxy=127.0.0.1:10909`）时 GitHub 直连不通——推送时**命令行级绕过**（不动全局配置）：
```powershell
git -c http.proxy= -c https.proxy= -c credential.helper= push
```
凭据不写入 .git/config：写一个临时 askpass 脚本（token 走环境变量）：
```cmd
@echo off
set "P=%~1"
if "%P:~0,8%"=="Username" (echo x-access-token) else (echo %GIT_ASKPASS_TOKEN%)
```
```powershell
$env:GIT_ASKPASS = '<路径>\tmp-ask.cmd'
$env:GIT_ASKPASS_TOKEN = '<PAT>'      # 只存在环境变量
git -c http.proxy= ... push
Remove-Item tmp-ask.cmd               # 用完即删
```
推送偶发 "remote end hung up"：加 `-c http.version=HTTP/1.1` 重试即可。

### 5.2 GitHub API（Node fetch；沙箱里 curl.exe 的 schannel 会报 SEC_E_NO_CREDENTIALS 不可用）
Node（OpenSSL 栈）实测可用：创建仓库 `POST /user/repos`、改可见性 `PATCH /repos/{owner}/{repo}`、创建 Release `POST /repos/.../releases`、上传 APK 资产 `POST https://uploads.github.com/repos/.../releases/{id}/assets?name=x.apk`（raw body + Content-Type: application/vnd.android.package-archive）。头：`Authorization: Bearer <PAT>` + `User-Agent` 必带。

### 5.3 泄密自查（提交历史扫描，公开仓库必做）
```powershell
# 全历史精确串搜索
git log -S '<疑似密钥串>' --all --oneline
# 全历史正则扫描（每个提交都过一遍）
git grep -E -i 'sk-[a-zA-Z0-9]{20,}|github_pat_|ghp_[A-Za-z0-9]|Bearer [A-Za-z0-9_\-\.]{25,}' (git rev-list --all)
# 文件名审计：历史上出现过的所有文件（含已删除）
git log --all --pretty=format: --name-only | Sort-Object -Unique
```
> 误报提醒：`apiKey` 变量名、uiautomator XML 的 `password="false"` 固定属性都是正常命中，看上下文区分。

---

## 6. 项目代码级踩坑备忘（通用 Compose/Kotlin 类）

| 坑 | 现象 → 解法 |
|---|---|
| kotlinx.serialization `encodeDefaults=false` | 带默认值的请求字段（如 `stream=true`）**不会序列化**→服务端按默认行为返回。关键字段去掉默认值 |
| LazyColumn item key 冲突 | 两个数据源（如 revisions/messages）都用 `it.id` 做 key → `Key "N" was already used` 闪退。key 加命名空间前缀 `rev-{id}`/`msg-{id}` |
| imePadding 双重扣减 | Scaffold bottomBar 内部 + 内容各挂一次 `imePadding()` → 键盘弹起内容区被压成空白。整列只做一次 |
| 键盘弹出动画期滚动 | `animateScrollToItem` 被变化中的布局 clamp 到中途。延迟 ~350ms 后 `scrollToItem` + 250ms 二次校正 |
| 兜底链要全路径覆盖 | 「会话→人格→全局默认」的解析逻辑在聊天/压缩/导入等多条路径都要同样兜底，漏一处就是运行时报错；错误返回值不要吞，要显示给用户 |

---

*本文档由 LLMChat 项目全程实测沉淀（2026-11-30 至 12-01）。构建/隧道/adb 命令均可直接复制使用。*
