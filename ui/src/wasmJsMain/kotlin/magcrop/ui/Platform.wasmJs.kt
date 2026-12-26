package magcrop.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** Browsers run everything on one thread. */
internal actual val background: CoroutineDispatcher = Dispatchers.Default

@Composable
actual fun systemColorScheme(dark: Boolean): ColorScheme? = null

@Composable
actual fun KeepScreenOn() = Unit

@Composable
actual fun rememberTick(): () -> Unit = ::vibrate

/** Only some phones support this. */
@OptIn(ExperimentalWasmJsInterop::class)
private fun vibrate(): Unit = js("{ if (navigator.vibrate) navigator.vibrate(8); }")

actual fun Modifier.excludeSystemGestures(): Modifier = this
