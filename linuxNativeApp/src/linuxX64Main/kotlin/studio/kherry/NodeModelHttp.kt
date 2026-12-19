package studio.kherry

import io.ktor.client.HttpClient

internal actual val nodeRequestsAvailable: Boolean = false

internal actual fun nodeModelHttp(): HttpClient = error("Node.js 请求在桌面端可用。")
internal actual suspend fun nodeRuntimeVersion(): String = error("Node.js 请求在桌面端可用。")
