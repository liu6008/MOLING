# MOLING 架构说明

这份文档只讲“为什么这样分层”和“改代码前先看哪里”，不逐行解释实现。MOLING 是单人维护的 Android 本地优先 AI Agent，目标是稳定、可回退、在老机器上也能跑，而不是追求大团队式的架构漂亮。

## 一、整体分层

```
UI 层（ChatActivity / SettingsFragment / 各种 Activity）
        ↓ 只负责展示、用户操作、弹窗确认
核心层（core/）
  AgentLoop / LlmClient / ToolPolicy / UpdateManager / BackupManager
  AutomationService / ShizukuManager / ShellGuard / TtsStore
        ↓ 统一处理流程、权限、安全边界与持久化
工具层（tools/ + enhance/）
  ToolRegistry 注册所有工具；每个工具只做一件事
        ↓
数据层（data/ + 各 Store）
  SharedPreferences / SQLite / 本地文件 / Keystore 加密
```

## 二、核心模块

### 1. 聊天与任务执行

- `ChatActivity.kt`：聊天界面、历史消息、输入栏、模式切换、气泡操作（复制/朗读）。它是历史遗留的巨类，单人维护阶段不强行大拆，先保证行为稳定。
- `ai/AgentLoop.kt`：一次用户请求的完整循环：拼上下文 → 调模型 → 解析工具调用 → 执行工具 → 把结果回填给模型 → 直到回答完成。所有工具执行前统一经过 `ToolPolicy` 检查。
- `ai/LlmClient.kt`：把用户配置的模型接口统一成聊天调用，处理流式/非流式、工具参数收尾修复和自动续写。
- `ai/ToolPolicy.kt`：三种模式（对话 / 工作 / 完全）的工具白名单与工作区路径守卫。工作模式的写入/移动/删除必须在工作区内，路径先 canonical 再判断，防止 `../` 和软链接逃逸。
- `data/InteractionMode.kt`、`data/Store.kt`：当前模式、工作区、模型、开关等持久化设置。

### 2. 无障碍与系统能力

- `core/AutomationService.kt`：无障碍服务。每次读屏实时扫描当前界面，保留列表重复条目，输出角色/文案/状态/坐标；执行点击、长按、滑动时显示可配置的触摸提示点（默认开启，3 秒消失）。
- `core/ShizukuManager.kt`：通过 Shizuku 执行需要 shell 权限的操作。
- `core/ShellGuard.kt`：完全模式 `sys.shell` / `sys.shell_app` 的危险命令保护与本地审计日志。默认拦截 `rm -rf`、`pm uninstall`、`settings put`、`dd`、`reboot`、`su` 等；开关和日志查看在 设置 → 权限与自动化 → Shell 安全。
- `core/TermuxBridge.kt`、`core/TermuxSessionManager.kt`：Termux 集成与持久会话。

### 3. 工具系统

- `tools/Tool.kt`：`Tool` 接口、`ToolRegistry` 工具注册表、`ToolContext` 工具运行上下文。
- `tools/*.kt` 与 `enhance/*.java`：按领域注册工具（文件、系统、网络、文本、设备、TTS、记忆、子智能体等）。`EnhanceTools` 会接管部分同名工具，保证最终注册表里只有一个同名实现。
- `ai/ToolTaxonomy.kt`：工具分类、同义词和懒加载分组，供 Tool Search 按需加载，避免把全部工具都塞进提示词。
- 应用内「使用说明 → 工具大全」会从运行时注册表动态生成工具清单，所以工具数量随插件变化，README 里的数字只是量级参考。

### 4. 朗读（TTS）

- `tts/TtsStore.kt`：统一读写语音合成配置，服务商、密钥、模型、音色、风格、输出格式、流式输出、自动播放都在这里；多个服务商各自保留密钥，切换不覆盖。
- `tts/TtsEngine.kt`：按服务商分发到 Edge / DeepSeek / 讯飞 / 小米 MiMo / OpenAI 兼容适配器。
- `tts/TtsPlayer.kt`、`tts/TtsStreamPlayback.kt`、`tts/DeepSeekStreamPlayback.kt`：播放、流式播放、暂停/继续、进度回调与缓存复用。
- `tts/WavCompat.kt`：兼容只带裸 PCM、WAV 头不完整等第三方返回，DeepSeek 合成音频靠它补头后播放。
- UI 入口：设置 → 朗读与音色只放「缓存保留天数」「AI 自选发言人/风格」；服务商与密钥统一在 设置 → 功能与扩展 → API 技能管理中心 → 语音合成。

### 5. 更新

- `core/UpdateManager.kt`：
  1. 先请求 GitHub 上的 `update.json`，失败时回退到官网 `moapp390.surge.sh/update.json`；
  2. 只接受 HTTPS 且域名在白名单内的 `apkUrl`，并要求清单带 64 位 SHA-256；
  3. 下载后校验文件大小、SHA-256，再校验 APK 签名证书 SHA-256 是否等于固定发布证书；
  4. 任一步失败都删除文件并提示，不会进入安装器。
- `ui/UpdateDialog.kt`：检查更新、下载进度、安装确认。更新清单的发布约定见 `MOLING_发布与交付流程.md`（主仓库根目录 `update.json` 与官网保持一致）。

### 6. 备份与数据

- `data/BackupManager.kt`：全量加密备份 `.mlbak`，PBKDF2 + AES-256-GCM；v2 格式带 HMAC-SHA256 验密值，密码错误立即提示，同时兼容 v1 旧备份。
- `core/Crypto.kt`：API 密钥等敏感字段的 Keystore 加密。
- `data/ChatStore.kt`、`MemoryStore.kt`、`AgentDb.kt` 等：聊天记录、长期记忆、待办/目标/日记等本地数据。
- `ui/SettingsFragment.kt`：数据与备份入口，包含导出/导入进度与失败提示。

## 三、修改约定

1. 改工具前先看 `ToolPolicy`：新增工具要明确它在三种模式里是否允许，工作模式下是否涉及文件路径。
2. 改完全模式的能力前先看 `ShellGuard`：危险命令不要绕过审计日志。
3. 改 TTS 前先看 `TtsStore`：服务商配置只有一套真实来源，不要让设置页和 API 技能管理中心互相覆盖。
4. 改更新流程时保留固定证书校验：即使更新清单被替换，签名不对也必须拒绝安装。
5. 老机器优先：最低 Android 8.0（API 26），32 位兼容；不引入需要高版本系统或重依赖的能力。
6. 当前阶段不做的方向：上架 Google Play / F-Droid、商业双许可、拆巨类、补完整 CI、开启强混淆。它们不是永远不做，而是对单人自用项目优先级低、回归风险高。

## 四、目录速查

```
app/src/main/java/com/autopilot/app/
  ChatActivity.kt          聊天主界面
  core/                    执行引擎、更新、备份、安全、系统能力
  ai/                      模型调用、AgentLoop、ToolPolicy、工具分类
  tools/                   工具实现与注册
  enhance/                 旧版 Java 工具实现与接管
  tts/                     语音合成与播放
  data/                    Store、备份、模型、聊天/记忆持久化
  ui/                      设置页、使用说明、更新弹窗等
  agent/                   子智能体运行时与界面
  plugins/                 插件加载与沙箱
```
