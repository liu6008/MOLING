# MOLING

MOLING 是一个本地优先的 Android AI 自动化助手。它通过用户主动授权的无障碍服务与 Shizuku / ADB 能力，让大模型在手机上调用工具、执行多步骤任务。

[官网](https://moapp390.surge.sh/) · [下载 APK](https://github.com/liu6008/MOLING/releases/latest) · [用户协议](TERMS.md) · [隐私政策](PRIVACY.md) · [免责声明](DISCLAIMER.md) · [许可证](LICENSE)

> **重要提示**：本项目会申请无障碍、屏幕读取、通知读取、联系人、短信、通话记录、日历、定位、相机、麦克风、存储、安装应用等敏感权限，并可执行点击、输入、shell 命令和自动化操作。使用前请完整阅读 [用户协议](TERMS.md)、[隐私政策](PRIVACY.md) 与 [免责声明](DISCLAIMER.md)，并仅在你自己拥有或已获明确授权的设备上使用。

## 功能特性

- **三种模式与工作区**：输入栏胶囊一键切换「对话 / 工作 / 完全」；默认对话模式；工作模式只允许修改所选工作区内的文件，首次进入需选择目录；完全模式开放全部能力。
- **完整实时无障碍读屏**：每次读屏实时扫描当前界面，不跨调用缓存；保留列表中的重复条目，按角色、文案、状态与坐标输出，超长时分页提示而非静默截断。执行无障碍点击/长按/滑动时显示可调大小的黑色触摸点，3 秒自动消失。
- **应用内使用说明**：设置 → 功能与扩展 → 使用说明，带可点击目录与运行时动态生成的工具大全。
- **全量加密备份与恢复**：一键把所有设置、模型、提示词、聊天记录、长期记忆、日记、待办目标、插件、技能、智能体、数据库与应用文件打包为密码加密压缩包 `.mlbak`（PBKDF2 + AES-256-GCM，可选包含 API 密钥）；导入时带阶段进度条，密码错误立即提示，兼容旧版备份。
- **语音合成多服务商**：支持 Edge、DeepSeek、讯飞、小米 MiMo、OpenAI 兼容；AI 气泡底部提供复制与朗读按钮、朗读进度条与暂停/继续；相同内容命中缓存直接播放；切换服务商保留各自密钥。
- **更新链路加固**：更新清单优先从 GitHub 读取、失败回退官网；只接受受信任 HTTPS 地址、强制 SHA-256 与固定发布证书签名校验，签名不一致直接删除安装包。
- **Shell 危险命令保护**：完全模式 `sys.shell` / `sys.shell_app` 默认拦截 `rm -rf`、`pm uninstall`、`settings put`、`dd`、`reboot` 等危险命令，并写入本地审计日志；开关与日志入口在 设置 → 权限与自动化 → Shell 安全。
- **权限按需申请**：启动时不再自动申请相机、麦克风、定位、存储、通知等运行时权限；需要时到 设置 → 权限与自动化 → 常用运行时权限 手动授予。
- **架构说明**：见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。
- **模型输出不设上限**：请求默认不发送 `max_tokens`，由模型服务商按其最大输出能力返回，避免长回复或长工具调用参数被截断；旧版本保存的输出上限会一次性迁移为 0（不限）；如需手动限制，可在模型编辑页填写正整数（0=不限）。
- **流式参数收尾修复**：兼容部分服务商末尾片段重复发送（第一遍不完整、第二遍完整），收尾时自动替换/去重并校验 JSON；不完整的工具参数不会传给工具执行；自动续写会合并重复前缀，避免同一段回答出现两遍；旧任务/重复发送的回调不会再生出重复气泡。
- **多模型接入**：支持任何 OpenAI 兼容接口，适合接入 DeepSeek、OpenAI、通义千问、智谱、本地 Ollama / vLLM 或自建中转服务。
- **AI 工具调用**：围绕系统操作、网络访问、文件处理、OCR、TTS、搜索等能力提供 190 个左右的工具（实际数量随插件加载情况变化）。
- **界面自动化**：通过无障碍服务实现读屏、点击、滑动、输入等操作；通过 Shizuku / ADB 执行更高级的系统命令。
- **智能体与群聊**：支持多智能体运行、子代理、群聊协作、定时任务与后台执行。
- **API 技能管理中心**：可独立配置搜索、网页抓取、OCR、TTS 等技能及其服务商与密钥。
- **MCP 与 JS 插件**：支持连接本地 MCP 服务，以及加载带授权声明的 JavaScript 插件。
- **本地记忆与提示词**：支持长期记忆、提示词模板、对话历史与配置导出。
- **悬浮窗与状态栏**：展示工具执行状态、回合轮数、耗时、上下文占用等信息。
- **工具按需加载**：默认开启 Tool Search，按任务检索并加载工具，节省上下文。
- **思考强度**：深度思考开关旁提供极低 / 低 / 中 / 高 / 极高五档强度（默认中，思考模式默认关闭）。
- **聊天内可视化卡片**：AI 可通过 `ui.table`、`ui.chart`、`ui.view` 在聊天记录中直接生成表格、折线图/面积图/柱状图/堆叠柱/横向柱/饼图/环形图/散点图/雷达图，以及指标卡、进度条、步骤条、时间线、对比卡、流程图与思维导图；全部使用原生 Canvas 本地绘制（不依赖 WebView），随浅/深色主题自动适配，卡片随聊天记录持久化并直接完整展示全部内容（不折叠）；普通回复中的 Markdown 表格也会自动识别为可视化表格卡片。
- **消息操作**：长按消息弹出圆角气泡菜单；支持复制、选择文本、修改/因果撤回、重新生成与朗读（未配置 TTS 时回退微软 Edge 第三方免费通道，仅供个人低频体验，详见免责声明）。
- **聊天输入栏**：白色圆角输入框 + 发送按钮 + 加号附件面板；面板以动画展开并自适应屏幕高度，提供相册、拍摄与文件入口。
- **AI 结构化提问**：模型需要确认时使用底部卡片收集单选、多选、补充回答，支持拒绝。
- **默认提示词与协议**：内置新版中文默认提示词，不覆盖用户自定义提示词；应用内提供完整用户协议、隐私政策与 GPL-3.0 开源许可入口。
- **应用状态感知**：工具名动态附带 Termux / MT 管理器的安装、运行与授权状态。
- **启动静默维护**：启动时静默检查更新，并清理更新目录中已过期的安装包与残留临时文件。
- **文件与任务工具**：支持文件局部编辑 `file.edit`、通配符查找 `file.glob`、内容搜索 `file.grep`、网页正文抓取 `web.fetch`、任务清单 `todo.write` 与定时任务管理工具。
- **持久终端与后台任务**：可查询、读取、停止 Termux 后台任务；可通过 FIFO 持久会话连续交互，并统一设置默认工作目录。
- **智能体协作增强**：支持上下文字代理 `agent.fork`、等待结果 `agent.wait`、可用模型查询 `agent.models`、创建/更新跨回合目标、关系链追踪、删除子智能体 `agent.delete` 与受控 JSON 工作流 `workflow.run`。

## 系统兼容说明

- 最低支持 Android 8.0（API 26），最高按 Android 13（API 33）目标编译。
- Android 11 及以上：可通过无障碍服务截图；没有 Shizuku 时仍可截图。
- Android 8.0 至 Android 10：无障碍截图接口不可用，截屏工具需要 Shizuku 授权后通过 `screencap` 完成；其他核心功能不受影响。
- Android 8.0 至 Android 10 的存储权限使用传统 `WRITE_EXTERNAL_STORAGE` 授权；Android 11 及以上使用“所有文件访问权限”。

## 当前版本

- 版本：`4.10`
- versionCode：`193`
- 包名：`com.autopilot.app.mod`
- 最低系统：Android 8.0（API 26）
- 目标系统：Android 13（API 33）
- 支持架构：`armeabi-v7a`、`arm64-v8a`、`x86`、`x86_64`

## 安装

1. 从 [Releases](https://github.com/liu6008/MOLING/releases/latest) 下载最新的 `MOLING-v4.10.apk`。
2. 核对 `SHA256SUMS.txt` 中的 SHA-256。
3. 在 Android 设备上允许“安装未知应用”后安装。
4. 首次启动阅读并同意应用内《用户协议》与《隐私政策》，按需授予权限并配置自己的模型 API。

> 官方发布版使用固定签名证书。签名校验失败时，应用会提示“该签名不对，请支持正版”并退出。请勿安装来源不明的改包版本。

## 从源码构建

环境要求：

- JDK 17
- Android SDK Platform 33 与 Build-Tools 33.0.1
- Gradle 8.2（仓库已包含 Gradle Wrapper）

步骤：

```bash
git clone https://github.com/liu6008/MOLING.git
cd MOLING

# 可选：创建不提交的 local.properties，写入本机 Android SDK 路径
# sdk.dir=/path/to/Android/sdk

./gradlew assembleRelease
```

产物位置：

```text
app/build/outputs/apk/release/app-release-unsigned.apk
```

该产物默认未签名。自行签名示例：

```bash
zipalign -f -p 4 app-release-unsigned.apk aligned.apk
apksigner sign --ks your-release.keystore --ks-key-alias your-alias \
  --ks-pass pass:YOUR_PASSWORD --key-pass pass:YOUR_PASSWORD \
  --min-sdk-version 26 --out MOLING-local.apk aligned.apk
```

### 签名校验说明

源码包含 `SignatureGuard`，用于确认 release 包由官方证书签名。官方签名证书的 SHA-256 为：

```text
029dfa9c0ae4eee698618ea86fe64a00bd9ad0cefd7600a590844ec50ec71ca6
```

如果你使用自己的密钥构建 release APK，应用会拒绝启动。这属于预期行为；本地开发可修改 `app/src/main/java/com/autopilot/app/util/SignatureGuard.kt` 中的 `EXPECTED_SHA256`，或使用 debug 构建进行调试。请勿将修改签名后的构建冒充官方版发布。

## 目录结构

```text
.
├── app/
│   ├── build.gradle
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/
│       ├── java/com/autopilot/app/
│       └── res/
├── gradle/wrapper/
├── build.gradle
├── gradle.properties
├── gradlew
├── gradlew.bat
├── settings.gradle
├── TERMS.md
├── PRIVACY.md
├── DISCLAIMER.md
├── SECURITY.md
├── THIRD_PARTY_NOTICES.md
└── LICENSE
```

## 权限与安全

MOLING 是自动化工具，不是普通聊天应用。使用前请理解：

- 无障碍服务可以读取屏幕并模拟操作。
- Shizuku / ADB 可以执行 shell 命令和系统级操作。
- 通知读取、联系人、短信、通话记录、日历、定位、相机、麦克风等权限可能接触敏感信息。
- 模型工具调用可能读取你的文件、截图、屏幕内容或设备信息并发送给你配置的模型服务。

请只在个人设备或已授权的测试设备上开启这些能力，并定期检查已启用工具与日志。

## 隐私与第三方服务

- 应用不设账号系统，不内置官方模型 API 密钥；模型地址与密钥由使用者自行配置。
- API 密钥通过 Android Keystore 生成密钥并使用 AES-GCM 加密后保存在本机。
- 为完成对话和工具调用，你主动提交的文本、截图、文件内容或系统信息会被发送到你配置的模型服务或其工具服务商。
- 应用会访问官网更新清单以检查新版本；该请求不包含模型密钥或对话内容，托管平台可能记录常规访问日志。
- 长期记忆会备份到公共 `Download/魔记忆备份/memory_backup.json`，卸载应用不会自动删除该备份及你导出的其他文件。
- 第三方服务的数据处理遵循其各自隐私政策。
- 「微软 Edge（第三方免费通道）」是非官方第三方朗读通道，与 Microsoft Corporation 无隶属、合作或背书关系；仅供个人低频体验，请勿商用、批量或高频调用。商业或正式场景请改用官方 Azure Speech 或其他合规付费服务；详见 [用户协议](TERMS.md) 与 [免责声明](DISCLAIMER.md)。
- 完整条款见 [用户协议](TERMS.md)、[隐私政策](PRIVACY.md) 与 [免责声明](DISCLAIMER.md)。

## 反馈与贡献

- 问题反馈：请使用 GitHub Issues，并附上设备型号、Android 版本、复现步骤与相关日志。
- 提交日志或截图前请先删除个人信息、账号、密钥和设备唯一标识。
- 请勿在 Issue、PR、截图或日志中提交真实 API Key、签名密钥、密码或他人隐私。

## 许可证

本项目采用 [GNU General Public License v3.0](LICENSE)。第三方依赖及其许可证见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。