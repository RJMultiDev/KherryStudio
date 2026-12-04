package studio.kherry

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.path
import okio.Path.Companion.toPath

internal suspend fun verifyWindowsCodexTransport() {
    val fixture = checkNotNull(windowsEnv("KHERRY_CODEX_FIXTURE"))
    val directory = FileKit.filesDir.path.toPath() / "fixture-codex"
    windowsCodexService(directory) { listOf("node.exe", fixture) }.use { service ->
        check(service.account() == null)
        val account = service.login { check(it == "https://auth.openai.com/authorize?state=fixture") }
        check(account == CodexAccount("fixture@example.test", "plus"))
        check(service.models() == listOf("gpt-6.2-astra", "gpt-6.2-sol"))
        val images = listOf(
            ChatImage("image.png", "image/png", "YQ=="),
            ChatImage("second.jpg", "image/jpeg", "Yg=="),
        )
        val messages = listOf(
            Message("system", "Answer in Chinese"),
            Message("user", "first", images = images),
            Message("assistant", "old answer"),
            Message("user", "latest", images = images),
        )
        val emitted = mutableListOf<String>()
        service.reply("gpt-6.2-astra", messages) { emitted.add(it) }
        check(emitted == listOf("第一段", "继续"))
        service.logout()
        check(service.account() == null)
    }
    println("KherryStudio Windows Native replayed Codex sign-in and streamed a reply via stdio")
}
