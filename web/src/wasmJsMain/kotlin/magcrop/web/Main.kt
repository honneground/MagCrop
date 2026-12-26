package magcrop.web

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.window.ComposeViewport
import kotlinx.browser.document
import magcrop.ui.App
import magcrop.ui.CropController
import magcrop.ui.LocalImageStore
import magcrop.ui.MagCropTheme
import magcrop.ui.Screen
import magcrop.ui.onKey
import magcrop.ui.resources.Res
import magcrop.ui.resources.web_hint

fun main() = ComposeViewport(document.getElementById("app")!!) {
    val scope = rememberCoroutineScope()
    val store = remember { WebStore() }
    val controller = remember { CropController(store, StoredText("magcrop.saved-crops"), StoredText("magcrop.settings"), scope) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        onFiles { files ->
            // A running batch still needs its images. The controller tells the user to wait.
            val names = if (controller.screen is Screen.Exporting) List(files.length) { "" } else store.replaceSources(files)
            controller.open(names)
        }
        onBack {
            (controller.screen != Screen.Start).also { if (it) controller.back() }
        }
        focus.requestFocus()
        hideSplash()
    }
    CompositionLocalProvider(LocalImageStore provides store) {
        MagCropTheme {
            Box(Modifier.fillMaxSize().onKeyEvent { onKey(it, controller, ::pickFiles) }.focusRequester(focus).focusable()) {
                App(controller, ::pickFiles, Res.string.web_hint)
            }
        }
    }
}
