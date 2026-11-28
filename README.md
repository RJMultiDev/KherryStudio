# Kherry Studio

Kherry Studio 是一个使用 Kotlin 和 Compose Multiplatform 开发的 AI 聊天客户端，项目目标是将 [Cherry Studio](https://github.com/CherryHQ/cherry-studio) 的工作区体验带到 iOS、Windows 和 Linux。

## 聊天与供应商

- 创建和切换对话。Room KMP 使用打包的 SQLite 驱动，将对话内容、草稿和当前对话保存在设备本地。首次启动会导入旧版 JSON 文件中的历史和供应商配置。
- 助手回复逐段显示，支持停止生成和重新生成。中断时保留已收到的文本，并标记为未完成。
- 助手消息支持 Markdown，包括标题、列表、链接、表格和代码块。
- 从「模型供应商」添加、编辑、删除和切换配置。内置 OpenAI、DeepSeek、Google Gemini 和 OpenRouter 预设，也可填写自定义 OpenAI 兼容的 HTTPS API 根地址。
- 供应商可以维护多个模型 ID，通过兼容的 `/models` 接口测试连接并导入模型，也可以手动填写。供应商、模型和当前选择会保存到本地。
- 「聊天与外观」可保存系统提示词和主题。API Key 默认只保留在当前会话，勾选「记住 API Key」后以明文保存在设备的 SQLite 数据库。

## 开发与构建

使用 JDK 21。Gradle Wrapper 及用于本项目的 Kotlin、Compose、Material 3 和协程版本与 `Orbit-new` 一致。

- 桌面运行：`./gradlew :composeApp:run`（Windows 可使用 `gradlew.bat`）。
- Linux 安装包：在 Linux 上安装 `fakeroot` 后运行 `./gradlew :composeApp:packageDeb`。
- Windows 安装包：在 Windows 上运行 `gradlew.bat :composeApp:packageMsi`，需要 WiX 3。
- iOS：在 macOS 上安装 Xcode 和 XcodeGen 后，进入 `iosApp` 运行 `xcodegen generate`，用 Xcode 打开生成的项目，选择模拟器运行。

GitHub Actions 上传 Windows MSI、Linux DEB 和 iOS ARM64 模拟器应用。iOS 真机分发需要 Apple 签名配置。
