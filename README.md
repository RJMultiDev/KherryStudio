# Kherry Studio

Kherry Studio 是用 Kotlin 和 Compose Multiplatform 开发的 AI 工作区，面向 Android、iOS、Windows、Linux 和实验性的 macOS Native、Windows Native。功能以 [Cherry Studio 社区版](https://github.com/CherryHQ/cherry-studio#-key-features) 为参考。

## 已实现的工作区功能

| 区域 | 可用功能 |
| --- | --- |
| 对话 | SQLite 历史和草稿、全文搜索、重命名、置顶、删除、消息复制、图片问答、编辑分支、标签页、可复用的对话预设、流式回复、停止和重新生成、Markdown 导出 |
| 模型 | 默认 GPT‑6.2 Astra，跨供应商选模和搜索、OpenAI 兼容、Anthropic Messages、Ollama、LM Studio、桌面 Codex OAuth、并行比较 2 至 4 个模型 |
| 富文本 | GFM、代码高亮、Mermaid 围栏、LaTeX 独立公式块和公式围栏 |
| 资料库 | Markdown 笔记、提示词模板、图片和 WAV 文件、知识集合、目录导入、关键词检索和可选的向量索引、在聊天中引用本地片段 |
| 文档 | 提取文本、文字型 PDF、DOCX、XLSX 和 PPTX，对图片使用当前视觉模型识别文字 |
| 创作工具 | 文档文本翻译、图片生成与编辑、麦克风录音、音频文件转写、语音合成和播放。媒体功能取决于所选供应商和模型 |
| 网页 | Brave 搜索、公开 HTTPS 页面正文提取、把网页存为知识资料和网页应用快捷方式、本地单文件 HTML 应用 |
| 工作区 | 快速问答与剪贴板操作、颜色和布局设置、Windows 和 Linux 系统托盘及独立置顶窗口 |
| 数据与集成 | 本地 JSON 和 HTTPS WebDAV 备份恢复、本机 OpenAI 兼容文本网关 |

在「工作区工具」打开独立功能。在对话的「更多」菜单中管理当前对话、提取附件文字或对比草稿。桌面端可用 Ctrl+K 打开快速问答。

## 连接模型

- 点击聊天顶栏的模型按钮，可按供应商名称或模型 ID 搜索并切换。「设置 → 模型供应商」可搜索预设、添加兼容 API 并获取模型列表。
- Windows 和 Linux 安装官方 Codex CLI 并将其加入 PATH 后，在「添加供应商 → OpenAI Codex」里使用 ChatGPT 登录。系统浏览器完成授权，Codex CLI 管理独立的本地登录会话。
- 打开「设置 → 模型请求」即可切换原生 Ktor 请求或外部 Node.js 请求。Node.js 模式支持 Windows 和 Linux，需要 PATH 中的 Node.js 22 或更新版本，可在同一页检测。Codex OAuth 请求由 Codex CLI 处理。
- 「设置 → 聊天与外观 → 桌面显示」可覆盖 HiDPI 缩放。设置后对当前应用窗口和独立对话窗口即时生效。

## 数据与兼容范围

Room KMP 使用打包的 SQLite 驱动，自动升级已有数据库或首次导入旧版 JSON。备份包含历史、资料库、布局和供应商配置，排除 API Key。勾选「记住 API Key」后，密钥以明文存于本机 SQLite。

图片问答、从图片提取文字、翻译和媒体生成会把所选输入发送给当前供应商。图片问答需要视觉模型，图片会随对话保存在本地。对聊天启用知识集合时，只把检索出的本地片段附到聊天请求。向量索引须手动构建，会将文本段发送给所选 Embedding 模型。PDF 提取适用于文字层，扫描型 PDF 可将页面导成图片后识别。Office 导入和翻译使用提取出的纯文本。网页应用可在内置浏览器打开，也可切换到系统浏览器。本地 HTML 由环回服务托管，快速问答可从支持系统托盘的桌面环境启动，快捷键作用于应用窗口内。主题采用 Compose 的配色和布局选项。

## 开发与构建

使用 JDK 21 和 Gradle Wrapper 9.6.1。Gradle Wrapper 及用于本项目的 Kotlin、Compose、Material 3 和协程版本与 `Orbit-new` 一致。

- Windows 和 Linux 桌面运行：`./gradlew :composeApp:run`（Windows 可使用 `gradlew.bat`）。
- macOS（Apple Silicon，实验性）：`./gradlew :composeApp:runDebugExecutableMacosArm64`。macOS 使用 Kotlin/Native 和 AppKit 触控板滚动，运行时无需 JDK。当前 Mermaid 显示源码，网页通过系统浏览器打开，Node.js 请求、Codex OAuth 和独立对话窗口仍限 JVM 桌面版。
- 桌面测试：`./gradlew :composeApp:desktopTest`。
- Linux 安装包：在 Linux 上安装 `fakeroot` 后运行 `./gradlew :composeApp:packageDeb`。
- Windows JVM 安装包：在 Windows 上运行 `gradlew.bat :composeApp:packageMsi`，需要 WiX 3。
- Windows x64 Native 安装包和便携包可从 [Windows Native 工作流](.github/workflows/windows-compose-runtime.yml) 下载。安装 `KherryStudio-Windows-x64-Native-MSI` 后，从开始菜单打开「Kherry Studio (Native)」。便携包 `KherryStudio-Windows-Native-Experimental` 解压后可直接启动 `KherryStudio.exe`。两种包均无需 JVM，启动时不弹出控制台。内嵌网页和 Mermaid 图表使用 Microsoft WebView2 Evergreen Runtime。
- 已准备好 Windows Native 发布目录时，在 Windows 上运行 `gradlew.bat :windowsNativeApp:packageMsi "-PwindowsNativePackageDir=C:\path\to\native-package"` 生成 MSI。需要 WiX 3，产物位于 `windowsNativeApp/build/installer/`。
- Android（8.0 及以上）：设置 Android SDK 路径并安装 SDK 平台 37.0 和 Build Tools 37.0.0 后运行 `./gradlew :androidApp:assembleDebug`。APK 位于 `androidApp/build/outputs/apk/debug/`，可用 `adb install -r` 安装。
- iOS：在 macOS 上安装 Xcode 和 XcodeGen 后，进入 `iosApp` 运行 `xcodegen generate`，用 Xcode 打开生成的项目并选择连接的 iPhone。真机安装需要配置 Apple 签名。

Android 的目标 API 为 37（Android 17）。连接局域网模型时，Android 17 可能会要求授予本地网络权限。

GitHub Actions 上传 Android Debug APK、Windows JVM MSI、Linux DEB、Windows x64 Native MSI 和便携包、iOS ARM64 真机 Release IPA 和 macOS Apple Silicon 原生应用 ZIP。CI 生成的 IPA 未签名，安装前需要为 `dev.rjmultidev.kherrystudio` 配置 Apple 签名和适用的描述文件。

### 原生桌面 Compose

初次检出使用 `git clone --recurse-submodules https://github.com/RJMultiDev/KherryStudio.git`。已有检出先运行 `git submodule sync --recursive`，再运行 `git submodule update --init --recursive`。

[`cmp-pc-native`](https://github.com/RJMultiDev/cmp-pc-native) 提供 Windows、Linux 和 macOS 三端原生 Compose 入口。三端使用 `application { Window(...) { Studio(...) } }`。Windows 原生入口和 MSI 打包位于 `windowsNativeApp`，macOS 使用 JetBrains AppKit 窗口。Linux 同时提供 JVM DEB 和实验性的 x64 原生压缩包。

#### Linux x64 原生版

下载 Actions 中的 `KherryStudio-linux-x64-native`，解开压缩包和其中的 tar.gz，运行 `./launch.sh`。启动脚本会从自身目录加载 `libCmpLinux.so`。Ubuntu 24.04 需要 SDL2、Fontconfig、GL、D-Bus、libcurl 和系统字体。

本地构建需要 JDK 21。先按 [Linux 准备指南](native-compose/docs/native-desktop.md) 安装构建工具，另装 `libcurl4-openssl-dev libdbus-1-dev`，然后在仓库根目录执行：

```bash
./native-compose/tools/prepare-linux.sh
./gradlew :linuxNativeApp:linkDebugExecutableLinuxX64
LD_LIBRARY_PATH="$PWD/native-compose/build/linux" linuxNativeApp/build/bin/linuxX64/debugExecutable/KherryStudio.kexe
```

原生版与 JVM 版共用 XDG 数据目录下的 `KherryStudio/studio.db`。试用时可以设置独立的 `XDG_DATA_HOME`。原生版暂缺 Node.js、Codex OAuth、PDF 提取、录音、语音播放、图片拖放和独立窗口等功能。Mermaid 显示源码。

#### Android Native 实验

[NDK 28.2 原生画布示例](https://github.com/RJMultiDev/cmp-pc-native#android-native-实验) 位于独立库中。KherryStudio 的 Android APK 仍使用官方 Android Compose。
