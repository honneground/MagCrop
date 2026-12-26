package magcrop.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual suspend fun <T> inBackground(block: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.IO, block)

@Composable
actual fun systemColorScheme(dark: Boolean): ColorScheme? = null

@Composable
actual fun KeepScreenOn() = Unit

@Composable
actual fun rememberTick(): () -> Unit = {}

actual fun Modifier.excludeSystemGestures(): Modifier = this

@Composable
internal actual fun BusyHero(size: Dp, container: Color, content: Color) = ComposeBusyHero(size, container, content)
