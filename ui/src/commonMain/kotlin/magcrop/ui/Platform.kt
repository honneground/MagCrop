package magcrop.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope

/** Colours chosen by the system, such as from the wallpaper, or null if there are none. */
@Composable
expect fun systemColorScheme(dark: Boolean): ColorScheme?

/**
 * Runs work that takes a while. Must not be nested.
 *
 * Where everything shares one thread, this first waits until the screen shows the latest state, because nothing can be drawn during the work.
 */
internal expect suspend fun <T> inBackground(block: suspend CoroutineScope.() -> T): T

/** Keeps the screen on while this is shown. */
@Composable
expect fun KeepScreenOn()

/** A light tap that can be felt when an edge snaps. Does nothing on devices without one. */
@Composable
expect fun rememberTick(): () -> Unit

/** Keeps swipes near the screen edge from being taken as the system's back gesture. */
expect fun Modifier.excludeSystemGestures(): Modifier
