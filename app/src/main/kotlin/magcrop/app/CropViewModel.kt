package magcrop.app

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import magcrop.core.CropRect

/** Something to tell the user. [result] is a file that was just exported and can be deleted again. */
class Notice(@param:StringRes val text: Int, val result: Uri? = null, val count: Int = 0)

sealed interface Screen {
    data object Start : Screen
    data object Loading : Screen
    class Editing(val editor: Editor) : Screen
    data class Exporting(val done: Int, val total: Int, val cancelling: Boolean = false) : Screen
    class Finished(val session: Session) : Screen
}

class CropViewModel(application: Application) : AndroidViewModel(application) {
    private val resolver get() = getApplication<Application>().contentResolver

    var screen by mutableStateOf<Screen>(Screen.Start)
        private set
    var saving by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Notice?>(null)
    private var session: Session? = null
    private var loadJob: Job? = null

    fun open(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (screen is Screen.Exporting) {
            notice = Notice(R.string.busy)
            return
        }
        session = null
        load {
            val items = withContext(Dispatchers.IO) {
                uris.distinct().mapIndexed { index, uri ->
                    ensureActive()
                    BatchItem(index, uri, readSizeOrNull(uri))
                }
            }
            val opened = Session(items)
            session = opened
            edit(opened, opened.openItems.firstOrNull())
        }
    }

    /** Uses another image as the reference. */
    fun select(item: BatchItem) {
        val editing = screen as? Screen.Editing ?: return
        if (saving || item == editing.editor.item || !item.isOpen) return
        load { edit(editing.editor.session, item) }
    }

    /** Continues with images that were skipped or not reached before cancelling. */
    fun continueRest() {
        val current = (screen as? Screen.Finished)?.session ?: return
        load { edit(current, current.openItems.firstOrNull()) }
    }

    /** Leaves the current screen. Returns to the results if this batch already has some. */
    fun back() {
        val current = screen
        if (current is Screen.Exporting) return cancelExport()
        loadJob?.cancel()
        val finished = session?.takeIf { it.isBatch && it.savedResults.isNotEmpty() }
        if (finished != null && current !is Screen.Finished) {
            screen = Screen.Finished(finished)
        } else {
            session = null
            screen = Screen.Start
        }
    }

    fun export() {
        val editor = (screen as? Screen.Editing)?.editor ?: return
        if (saving) return
        if (editor.session.isBatch) exportBatch(editor) else exportSingle(editor)
    }

    private fun exportSingle(editor: Editor) {
        saving = true
        viewModelScope.launch {
            notice = when (val outcome = exportOne(editor.item, editor.state.crop)) {
                is Outcome.Saved -> Notice(R.string.saved, outcome.result)
                is Outcome.Failed -> Notice(if (outcome.reason == R.string.write_failed) R.string.save_failed else outcome.reason)
                Outcome.Skipped -> null
            }
            saving = false
        }
    }

    private fun exportBatch(editor: Editor) {
        val session = editor.session
        val (chosen, skipped) = session.plan(editor.image.size).partition { it.second != null }
        // Leaving the editor also releases the displayed image, which frees memory for the batch.
        screen = Screen.Exporting(0, chosen.size)
        skipped.forEach { (item, _) -> item.outcome = Outcome.Skipped }
        chosen.forEach { (item, _) -> item.outcome = null }
        viewModelScope.launch {
            for ((item, crop) in chosen) {
                val progress = screen as Screen.Exporting
                if (progress.cancelling) break
                item.outcome = exportOne(item, crop!!)
                screen = (screen as Screen.Exporting).let { it.copy(done = it.done + 1) }
            }
            screen = Screen.Finished(session)
        }
    }

    /** The image being processed is finished first. Results already exported are kept. */
    fun cancelExport() {
        val progress = screen as? Screen.Exporting ?: return
        screen = progress.copy(cancelling = true)
    }

    private suspend fun exportOne(item: BatchItem, crop: CropRect): Outcome = withContext(Dispatchers.IO) {
        try {
            Outcome.Saved(resolver.exportCrop(item.uri, crop))
        } catch (e: UnreadableImageException) {
            failed(e, R.string.open_failed)
        } catch (e: OutOfMemoryError) {
            failed(e, R.string.too_large)
        } catch (e: Exception) {
            failed(e, R.string.write_failed)
        }
    }

    fun deleteResult(uri: Uri) {
        viewModelScope.launch {
            val left = delete(listOf(uri))
            notice = if (left.isEmpty()) Notice(R.string.deleted) else Notice(R.string.delete_failed, count = left.size)
        }
    }

    /** Deletes the results of this batch and returns to the editor with the same rectangle. */
    fun deleteAndRedo() {
        val current = (screen as? Screen.Finished)?.session ?: return
        load {
            // Finish even if the user leaves, so the records match the files.
            val left = withContext(NonCancellable) {
                delete(current.savedResults).toSet().also { left ->
                    for (item in current.items) {
                        val outcome = item.outcome
                        if (item.size != null && !(outcome is Outcome.Saved && outcome.result in left)) item.outcome = null
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (left.isNotEmpty()) notice = Notice(R.string.delete_failed, count = left.size)
            edit(current, current.openItems.firstOrNull())
        }
    }

    /** Returns the files that could not be deleted. */
    private suspend fun delete(uris: List<Uri>): List<Uri> = withContext(Dispatchers.IO) {
        uris.filter { uri ->
            try {
                resolver.delete(uri, null, null)
                false
            } catch (e: SecurityException) {
                Log.w(TAG, "Could not delete", e)
                resolver.exists(uri) // A file that is already gone does not count as a failure.
            }
        }
    }

    private fun load(block: suspend () -> Unit) {
        loadJob?.cancel()
        screen = Screen.Loading
        loadJob = viewModelScope.launch { block() }
    }

    /** Opens [first]. An unreadable image is marked as failed and the next one is tried. */
    private suspend fun edit(session: Session, first: BatchItem?) {
        var item = first
        while (item != null) {
            val failure = try {
                val image = withContext(Dispatchers.IO) { resolver.loadImage(item.uri) }
                screen = Screen.Editing(Editor(session, item, image))
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                failed(e, R.string.too_large)
            } catch (e: Exception) {
                failed(e, R.string.open_failed)
            }
            item.outcome = failure
            item = session.openItems.firstOrNull()
        }
        if (session.isBatch) {
            screen = Screen.Finished(session)
        } else {
            notice = Notice((session.items.single().outcome as Outcome.Failed).reason)
            screen = Screen.Start
        }
    }

    private fun readSizeOrNull(uri: Uri) =
        try {
            resolver.readSize(uri)
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the size", e)
            null
        }

    private fun failed(cause: Throwable, @StringRes reason: Int): Outcome.Failed {
        Log.w(TAG, "Could not process the image", cause)
        return Outcome.Failed(reason)
    }

    private companion object {
        const val TAG = "MagCrop"
    }
}
