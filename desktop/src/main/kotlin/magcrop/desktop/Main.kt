package magcrop.desktop

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import magcrop.core.Axis
import magcrop.ui.App
import magcrop.ui.CropController
import magcrop.ui.LocalImageStore
import magcrop.ui.MagCropTheme
import magcrop.ui.Screen
import magcrop.ui.resources.Res
import magcrop.ui.resources.app_name
import magcrop.ui.resources.drop_hint
import magcrop.ui.resources.ic_app
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val extensions = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")

/** Images can also be given as arguments, so the system can open them with MagCrop. */
fun main(args: Array<String>) = application {
    val scope = rememberCoroutineScope()
    val store = remember { FileStore(File(picturesFolder(), "MagCrop")) }
    val controller = remember { CropController(store, SettingsFile(File(settingsFolder(), "saved-crops.txt")), scope) }
    LaunchedEffect(Unit) { controller.open(args.map(::File)) }
    Window(
        onCloseRequest = ::exitApplication,
        state = rememberWindowState(position = WindowPosition.PlatformDefault, size = DpSize(1100.dp, 760.dp)),
        title = stringResource(Res.string.app_name),
        icon = painterResource(Res.drawable.ic_app),
        onKeyEvent = { onKey(it, controller) { controller.open(pickFiles(null)) } },
    ) {
        LaunchedEffect(Unit) { window.minimumSize = Dimension(420, 560) }
        MagCrop(controller, store) { controller.open(pickFiles(window)) }
    }
}

/** The app with support for dropping files anywhere on it. */
@Composable
fun MagCrop(controller: CropController, store: FileStore, onPick: () -> Unit) {
    val target = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val files = (event.dragData() as? DragData.FilesList)?.readFiles().orEmpty().map { File(URI(it)) }
                controller.open(files)
                return files.isNotEmpty()
            }
        }
    }
    CompositionLocalProvider(LocalImageStore provides store) {
        MagCropTheme {
            Box(Modifier.fillMaxSize().dragAndDropTarget({ it.dragData() is DragData.FilesList }, target)) {
                App(controller, onPick, Res.string.drop_hint)
            }
        }
    }
}

/** Folders stand for the images directly inside them. */
private fun CropController.open(files: List<File>) = open(
    files.flatMap { if (it.isDirectory) it.listFiles().orEmpty().filter { file -> file.isImage }.sorted() else listOf(it) }.map { it.path },
)

private val File.isImage get() = isFile && extension.lowercase() in extensions

private fun pickFiles(parent: Frame?): List<File> {
    val dialog = FileDialog(parent, null as String?, FileDialog.LOAD).apply {
        isMultipleMode = true
        // Windows only understands the pattern, other systems only the filter.
        file = extensions.joinToString(";") { "*.$it" }
        setFilenameFilter { folder, name -> File(folder, name).isImage }
        isVisible = true
    }
    return dialog.files.toList()
}

/** Escape goes back, arrow keys move the selected edge, by 10 pixels with Shift. */
internal fun onKey(event: KeyEvent, controller: CropController, onPick: () -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val state = (controller.screen as? Screen.Editing)?.editor?.state
    val command = event.isCtrlPressed || event.isMetaPressed
    val step = if (event.isShiftPressed) 10 else 1
    val axis = state?.selected?.axis
    when {
        command && event.key == Key.O -> onPick()
        command && event.key == Key.Z && state != null -> state.undo()
        event.key == Key.Escape && controller.screen != Screen.Start -> controller.back()
        event.key == Key.DirectionLeft && axis == Axis.VERTICAL -> state.nudge(-step)
        event.key == Key.DirectionRight && axis == Axis.VERTICAL -> state.nudge(step)
        event.key == Key.DirectionUp && axis == Axis.HORIZONTAL -> state.nudge(-step)
        event.key == Key.DirectionDown && axis == Axis.HORIZONTAL -> state.nudge(step)
        else -> return false
    }
    return true
}

/** The usual place for app data on each system. */
private fun settingsFolder(): File {
    val home = System.getProperty("user.home")
    val system = System.getProperty("os.name")
    return when {
        system.startsWith("Windows") -> File(System.getenv("APPDATA") ?: "$home/AppData/Roaming", "MagCrop")
        system.startsWith("Mac") -> File(home, "Library/Application Support/MagCrop")
        else -> File(System.getenv("XDG_CONFIG_HOME")?.ifEmpty { null } ?: "$home/.config", "magcrop")
    }
}

/** On Windows the folder may have been moved, for example into OneDrive. */
private fun picturesFolder(): File {
    val standard = File(System.getProperty("user.home"), "Pictures")
    if (!System.getProperty("os.name").startsWith("Windows")) return standard
    return try {
        val key = """HKCU\Software\Microsoft\Windows\CurrentVersion\Explorer\User Shell Folders"""
        val output = ProcessBuilder("reg", "query", key, "/v", "My Pictures").start().inputStream.bufferedReader().readText()
        val path = output.substringAfter("REG_EXPAND_SZ", "").trim().replace("%USERPROFILE%", System.getProperty("user.home"), ignoreCase = true)
        File(path).takeIf { path.isNotEmpty() && it.isDirectory } ?: standard
    } catch (_: java.io.IOException) {
        standard
    }
}
