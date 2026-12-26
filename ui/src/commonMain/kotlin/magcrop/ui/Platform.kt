package magcrop.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineDispatcher

/** Colours chosen by the system, such as from the wallpaper, or null if there are none. */
@Composable
expect fun systemColorScheme(dark: Boolean): ColorScheme?

/** For work that takes a while. */
internal expect val background: CoroutineDispatcher

/** Keeps the screen on while this is shown. */
@Composable
expect fun KeepScreenOn()

/** A light tap that can be felt when an edge snaps. Does nothing on devices without one. */
@Composable
expect fun rememberTick(): () -> Unit

/** Keeps swipes near the screen edge from being taken as the system's back gesture. */
expect fun Modifier.excludeSystemGestures(): Modifier
