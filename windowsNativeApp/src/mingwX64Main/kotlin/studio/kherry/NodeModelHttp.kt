package studio.kherry

import io.ktor.client.HttpClient

internal actual fun nodeModelHttp(): HttpClient = error("Windows Native 的 Node.js 请求尚未接入。")
internal actual suspend fun nodeRuntimeVersion(): String = error("Windows Native 的 Node.js 请求尚未接入。")
