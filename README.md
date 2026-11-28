# Kherry Studio

Kherry Studio 是一个使用 Kotlin 和 Compose Multiplatform 开发的 AI 聊天客户端，项目目标是将 [Cherry Studio](https://github.com/CherryHQ/cherry-studio) 的工作区体验带到 iOS、Windows 和 Linux。

初版支持创建和切换对话、发送多轮文本消息，以及配置 OpenAI 兼容的 HTTPS 服务、模型 ID 和 API Key。在「模型服务设置」填入服务的 API 根路径（例如 `https://api.openai.com/v1`）。应用会在该路径下调用 `/chat/completions`。对话和设置仅在应用运行期间保留。

## 开发与构建

使用 JDK 21。Gradle Wrapper 及用于本项目的 Kotlin、Compose、Material 3 和协程版本与 `Orbit-new` 一致。

- 桌面运行：`./gradlew :composeApp:run`（Windows 可使用 `gradlew.bat`）。
- Linux 安装包：在 Linux 上安装 `fakeroot` 后运行 `./gradlew :composeApp:packageDeb`。
- Windows 安装包：在 Windows 上运行 `gradlew.bat :composeApp:packageMsi`，需要 WiX 3。
- iOS：在 macOS 上安装 Xcode 和 XcodeGen 后，进入 `iosApp` 运行 `xcodegen generate`，用 Xcode 打开生成的项目，选择模拟器运行。

GitHub Actions 上传 Windows MSI、Linux DEB 和 iOS ARM64 模拟器应用。iOS 真机分发需要 Apple 签名配置。

后续复刻范围包括对话持久化、流式回复、Markdown、多模型服务、助手和知识库。
