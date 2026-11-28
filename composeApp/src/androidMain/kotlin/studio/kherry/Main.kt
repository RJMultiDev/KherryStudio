package studio.kherry

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.room.Room
import androidx.room.RoomDatabase
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.init
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

internal lateinit var androidAppContext: Context
    private set

private var activityReference = WeakReference<StudioActivity>(null)

class StudioActivity : ComponentActivity() {
    private var microphonePermission: CancellableContinuation<Boolean>? = null
    private var localNetworkPermission: CompletableDeferred<Boolean>? = null

    private val requestMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val pending = microphonePermission
        microphonePermission = null
        pending?.resume(granted)
    }

    private val requestLocalNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val pending = localNetworkPermission
        localNetworkPermission = null
        pending?.complete(granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidAppContext = applicationContext
        activityReference = WeakReference(this)
        FileKit.init(this)
        PDFBoxResourceLoader.init(applicationContext)
        enableEdgeToEdge()
        setContent {
            var closeRequested by remember { mutableStateOf(false) }
            BackHandler { closeRequested = true }
            Studio(closeRequested = closeRequested) { saved ->
                if (saved) finish() else closeRequested = false
            }
        }
    }

    override fun onDestroy() {
        if (activityReference.get() === this) {
            activityReference.clear()
            microphonePermission?.cancel()
        }
        localNetworkPermission?.complete(false)
        localNetworkPermission = null
        super.onDestroy()
    }

    internal suspend fun requestLocalNetworkPermission(): Boolean {
        if (checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) return true
        localNetworkPermission?.let { return it.await() }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false

        val pending = CompletableDeferred<Boolean>()
        localNetworkPermission = pending
        try {
            requestLocalNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } catch (failure: IllegalStateException) {
            localNetworkPermission = null
            pending.complete(false)
        }
        return pending.await()
    }

    internal suspend fun requestRecordingPermission(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        return suspendCancellableCoroutine { continuation ->
            if (microphonePermission?.isActive == true) {
                continuation.resume(false)
            } else {
                microphonePermission = continuation
                requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}

internal suspend fun mayRecordAudio(): Boolean =
    activityReference.get()?.requestRecordingPermission() == true

internal suspend fun mayAccessLocalNetwork(): Boolean = withContext(Dispatchers.Main.immediate) {
    activityReference.get()?.requestLocalNetworkPermission() == true
}

internal actual fun createHttpClient(): HttpClient = HttpClient(OkHttp) {
    configureChatHttp()
    install(LocalNetworkPermission)
    engine {
        config {
            followRedirects(false)
            followSslRedirects(false)
        }
    }
}

internal actual fun readStudioFile(): String? =
    File(androidAppContext.filesDir, "studio.json").takeIf { it.isFile }?.readText()

internal actual fun studioDatabaseBuilder(): RoomDatabase.Builder<StudioDatabase> =
    Room.databaseBuilder(androidAppContext, StudioDatabase::class.java, "studio.db")

internal actual val canDetachWorkspaceWindow: Boolean = false

@Composable
internal actual fun DetachedWorkspaceWindow(
    title: String,
    pinned: Boolean,
    close: () -> Unit,
    content: @Composable () -> Unit,
) = Unit

internal actual fun copyText(text: String) {
    val clipboard = androidAppContext.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("Kherry Studio", text))
}

internal actual fun clipboardText(): String? =
    androidAppContext.getSystemService(ClipboardManager::class.java).primaryClip
        ?.getItemAt(0)?.coerceToText(androidAppContext)?.toString()

internal actual fun decodeMediaImage(bytes: ByteArray): ImageBitmap? =
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
