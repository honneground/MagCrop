@file:OptIn(ExperimentalWasmJsInterop::class)

package magcrop.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.js.Promise
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.await
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val turn = Mutex()

/** Browsers run everything on one thread. One job at a time leaves gaps for drawing and input. */
internal actual suspend fun <T> inBackground(block: suspend CoroutineScope.() -> T): T = turn.withLock {
    nextPaint().await<JsAny?>()
    coroutineScope(block)
}

/** Ends once the browser has shown the next frame. Hidden pages have no frames, so those do not wait. */
private fun nextPaint(): Promise<JsAny?> = js(
    "new Promise((done) => { if (document.hidden) done(); else { requestAnimationFrame(() => setTimeout(done)); setTimeout(done, 200); } })",
)

@Composable
actual fun systemColorScheme(dark: Boolean): ColorScheme? = null

@Composable
actual fun KeepScreenOn() = Unit

@Composable
actual fun rememberTick(): () -> Unit = ::vibrate

/** Only some phones support this. */
private fun vibrate(): Unit = js("{ if (navigator.vibrate) navigator.vibrate(8); }")

actual fun Modifier.excludeSystemGestures(): Modifier = this
