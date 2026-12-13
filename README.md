# NeonChat (Gemini-Style OpenAI-Compatible Android App)

一个对齐 Gemini App 视觉与交互手感的原生 Android 客户端（Kotlin + Jetpack Compose + Material 3），支持任意 OpenAI 兼容接口。

## 核心功能
- **Gemini App 风格 UI**：深/浅色 Material 3 主题、顶部胶囊模型切换器、侧边栏多会话历史、底部悬浮输入条。
- **多接口自由切换**：内置 DeepSeek、高校 MaaS（如 `maas.whu.edu.cn/v1`）、Gemini OpenAI 兼容接口、本地 ModelHub / Ollama 预设，支持新增/编辑/删除任意 Base URL 与 API Key。
- **自动读取 `/v1/models`**：一键拉取服务端所有可用模型，支持关键词搜索与手动输入模型 ID。
- **流式输出与深度思考折叠**：原生 SSE 流式渲染 + 一键中断；自动识别 `reasoning_content` 与 `<think>` 标签并折叠展示。
- **多模态识图**：支持从相册选图自动压缩为 Base64 发送给多模态模型。
- **内置防 400 开关**：默认不强行发送超大 `max_tokens`，也可在设置中按需开启。

## 两种零门槛打包 APK 方式
### 方式 A：GitHub Actions 云端自动编 APK（手机也能操作）
1. 在 GitHub 新建一个仓库（公开或私有均可），把本压缩包解压后的全部文件传上去。
2. 打开仓库顶部的 **Actions** → **Build Android APK** → 点击 **Run workflow**（或 push 自动触发）。
3. 等约 2~3 分钟，在运行结果的 **Artifacts** 里直接下载 `GeminiLikeChat-debug-apk` 解压安装即可。

### 方式 B：本地 Android Studio / Antigravity 编译
1. 用 Android Studio（Ladybug 或更高版本，JDK 17）打开解压后的根目录，等待 Gradle 同步完成。
2. 点击 `Build -> Build Bundle(s) / APK(s) -> Build APK(s)`，或在终端执行 `gradle assembleDebug`。
