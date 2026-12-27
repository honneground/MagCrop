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
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.FileKitDialogParent
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import io.github.vinceglb.filekit.dialogs.FileKitPickerException
import java.awt.Dimension
import java.awt.Window
import java.io.File
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import magcrop.ui.App
import magcrop.ui.CropController
import magcrop.ui.InstallStep
import magcrop.ui.LocalImageStore
import magcrop.ui.MagCropTheme
import magcrop.ui.Notice
import magcrop.ui.UpdateCheck
import magcrop.ui.UpdateSource
import magcrop.ui.onKey
import magcrop.ui.resources.Res
import magcrop.ui.resources.app_name
import magcrop.ui.resources.drop_hint
import magcrop.ui.resources.ic_app
import magcrop.ui.resources.pick
import magcrop.ui.resources.pick_failed
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val extensions = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")

/** Images can also be given as arguments, so the system can open them with MagCrop. */
fun main(args: Array<String>) = application {
    val scope = rememberCoroutineScope()
    val store = remember { FileStore(File(picturesFolder(), "MagCrop")) }
    val folder = remember { settingsFolder() }
    val controller = remember {
        CropController(store, SettingsFile(File(folder, "saved-crops.txt")), SettingsFile(File(folder, "settings.txt")), scope)
    }
    val updates = remember {
        // Not set when started without Gradle or the packaged launcher.
        val version = System.getProperty("magcrop.version") ?: return@remember null
        val source = System.getProperty("magcrop.update.source")?.let { UpdateSource.read(File(it)) } ?: UpdateSource()
        UpdateCheck(DesktopUpdater(version, File(folder, "update"), source), SettingsFile(File(folder, "update.txt")), scope, controller::isIdle)
    }
    // The update waits until this program has ended.
    LaunchedEffect(updates?.step) { if (updates?.step == InstallStep.Restarting) exitApplication() }
    val picker = remember { FilePicker(controller, store, scope) }
    LaunchedEffect(Unit) { controller.open(args.map(::File)) }
    Window(
        onCloseRequest = ::exitApplication,
        state = rememberWindowState(position = WindowPosition.PlatformDefault, size = DpSize(1100.dp, 760.dp)),
        title = stringResource(Res.string.app_name),
        icon = painterResource(Res.drawable.ic_app),
        onKeyEvent = { onKey(it, controller, picker::open) },
    ) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(420, 560)
            picker.parent = window
        }
        MagCrop(controller, store, updates, picker::open)
    }
}

/** The app with support for dropping files anywhere on it. */
@Composable
fun MagCrop(controller: CropController, store: FileStore, updates: UpdateCheck?, onPick: () -> Unit) {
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
        MagCropTheme(controller.settings) {
            Box(Modifier.fillMaxSize().dragAndDropTarget({ it.dragData() is DragData.FilesList }, target)) {
                App(controller, onPick, Res.string.drop_hint, updates)
            }
        }
    }
}

/** Folders stand for the images directly inside them. */
private fun CropController.open(files: List<File>) = open(
    files.flatMap { if (it.isDirectory) it.listFiles().orEmpty().filter { file -> file.isImage }.sorted() else listOf(it) }.map { it.path },
)

private val File.isImage get() = isFile && extension.lowercase() in extensions

/** Shows the file dialog of the system. */
private class FilePicker(private val controller: CropController, private val store: FileStore, private val scope: CoroutineScope) {
    var parent: Window? = null
    private var isOpen = false

    fun open() {
        if (isOpen) return
        isOpen = true
        scope.launch {
            try {
                val files = FileKit.openFilePicker(
                    FileKitType.File(extensions),
                    FileKitMode.Multiple(),
                    dialogSettings = FileKitDialogSettings(getString(Res.string.pick), parent?.let { FileKitDialogParent.awt(it) }),
                )
                controller.open(files.orEmpty().map { it.file })
            } catch (e: FileKitPickerException) {
                store.warn("Could not show the file dialog", e)
                controller.notice = Notice(Res.string.pick_failed)
            } finally {
                isOpen = false
            }
        }
    }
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
