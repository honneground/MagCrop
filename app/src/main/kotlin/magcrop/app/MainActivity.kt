package magcrop.app

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.AtomicFile
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.core.util.readText
import androidx.core.util.writeText
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import magcrop.ui.App
import magcrop.ui.CropController
import magcrop.ui.Folder
import magcrop.ui.LocalImageStore
import magcrop.ui.MagCropTheme
import magcrop.ui.Notice
import magcrop.ui.Screen
import magcrop.ui.TextFile
import magcrop.ui.UpdateCheck
import magcrop.ui.isDark
import magcrop.ui.resources.Res
import magcrop.ui.resources.folder_pick_failed
import magcrop.ui.resources.folder_unavailable
import magcrop.ui.resources.share_hint

/** Replaces the file as a whole, so a crash cannot leave half of it. */
class PrivateFile(file: File) : TextFile {
    private val file = AtomicFile(file)

    override fun read(): String? = if (file.baseFile.exists()) file.readText() else null
    override fun write(text: String) = file.writeText(text)
}

/** Keeps the app's state while the activity is recreated, for example after rotating the screen. */
class CropViewModel(application: Application) : AndroidViewModel(application) {
    val store = GalleryStore(application.contentResolver)
    val controller = CropController(store, PrivateFile(File(application.filesDir, "saved-crops.txt")), PrivateFile(File(application.filesDir, "settings.txt")), viewModelScope)
    val updates = UpdateCheck(AndroidUpdater(application), PrivateFile(File(application.filesDir, "update.txt")), viewModelScope, controller::isIdle)

    init {
        forgetFolders(controller.settings.folder?.address)
    }

    /** Remembers the folder that the user has picked for the results. */
    fun useFolder(folder: Uri) {
        val resolver = getApplication<Application>().contentResolver
        try {
            resolver.takePersistableUriPermission(folder, FOLDER_ACCESS)
            controller.settings.folder = Folder(folder.toString(), resolver.folderName(folder))
            forgetFolders(folder.toString())
        } catch (e: SecurityException) {
            store.warn("Could not get lasting access to the folder", e)
            controller.notice = Notice(Res.string.folder_unavailable)
        }
    }

    /** Gives back the access to all folders but the one in use. */
    private fun forgetFolders(current: String?) {
        val resolver = getApplication<Application>().contentResolver
        for (permission in resolver.persistedUriPermissions) if (permission.uri.toString() != current) resolver.releasePersistableUriPermission(permission.uri, FOLDER_ACCESS)
    }
}

private const val FOLDER_ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

class MainActivity : ComponentActivity() {
    private val model: CropViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openShared(intent)
        setContent {
            val controller = model.controller
            val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(), ::open)
            val folderPicker = rememberLauncherForActivityResult(OpenDocumentTree()) { if (it != null) model.useFolder(it) }
            BackHandler(enabled = controller.screen != Screen.Start, onBack = controller::back)
            CompositionLocalProvider(LocalImageStore provides model.store) {
                val dark = controller.settings.isDark()
                // The icons of the system bars have to fit the theme of the app.
                LaunchedEffect(dark) {
                    val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                    enableEdgeToEdge(style, style)
                }
                MagCropTheme(controller.settings) {
                    App(
                        controller,
                        { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                        Res.string.share_hint,
                        model.updates,
                        onPickFolder = {
                            try {
                                folderPicker.launch(controller.settings.folder?.address?.toUri())
                            } catch (e: ActivityNotFoundException) {
                                model.store.warn("There is no app to choose a folder", e)
                                controller.notice = Notice(Res.string.folder_pick_failed)
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model.updates.onReturn()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openShared(intent)
    }

    private fun openShared(intent: Intent) {
        val stream = Intent.EXTRA_STREAM
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, stream, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, stream, Uri::class.java)
            else -> null
        }
        open(uris.orEmpty())
    }

    private fun open(uris: List<Uri>) = model.controller.open(uris.map(Uri::toString))
}
