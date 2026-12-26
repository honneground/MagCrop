package magcrop.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val background: CoroutineDispatcher = Dispatchers.IO

@Composable
actual fun systemColorScheme(dark: Boolean): ColorScheme? = null

@Composable
actual fun KeepScreenOn() = Unit

@Composable
actual fun rememberTick(): () -> Unit = {}

actual fun Modifier.excludeSystemGestures(): Modifier = this
