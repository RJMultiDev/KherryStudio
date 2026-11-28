package studio.kherry

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Kherry Studio",
        state = rememberWindowState(width = 1100.dp, height = 760.dp),
    ) {
        Studio()
    }
}

private val client = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(20))
    .build()

internal actual suspend fun postJson(url: String, key: String, body: String): Pair<Int, String> =
    runInterruptible(Dispatchers.IO) {
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
        if (key.isNotBlank()) request.header("Authorization", "Bearer $key")
        val response = client.send(request.build(), HttpResponse.BodyHandlers.ofString())
        response.statusCode() to response.body()
    }
