package magcrop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import magcrop.core.CropShape
import magcrop.core.EdgeMemory
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.StringResource

/** Something to tell the user, with a [count] or the name of a [folder] in it. [result] is a file that was just exported and can be deleted again. */
class Notice(val text: StringResource, val result: String? = null, val count: Int = 0, val folder: String? = null)

sealed interface Screen {
    data object Start : Screen
    data object Settings : Screen
    /** [fromStart] tells whether the start screen stays in view meanwhile. */
    data class Loading(val count: Int, val fromStart: Boolean) : Screen
    class Editing(val editor: Editor) : Screen
    data class Exporting(val done: Int, val total: Int, val cancelling: Boolean = false) : Screen
    class Finished(val session: Session) : Screen
}

/** The state of the app and everything the user can do. Call it from the main thread only. */
class CropController(private val store: ImageStore, savedCrops: TextFile, settingsFile: TextFile, private val scope: CoroutineScope) {
    var screen by mutableStateOf<Screen>(Screen.Start)
        private set
    var saving by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Notice?>(null)
    val saved = SavedCrops(savedCrops, scope) {
        store.warn("Could not access the saved crops", it)
        notice = Notice(Res.string.saved_crops_failed)
    }
    /** For the settings screen, the editor and the theme. */
    val settings = AppSettings(settingsFile, scope) { store.warn("Could not access the settings", it) }
    private var session: Session? = null
    private var loadJob: Job? = null

    /** Shows that [count] images are on their way, if getting them takes a while. [open] has to follow. */
    fun prepare(count: Int) {
        if (screen is Screen.Exporting) return
        loadJob?.cancel()
        showLoading(count)
    }

    private fun showLoading(count: Int) {
        val current = screen
        screen = Screen.Loading(count, current == Screen.Start || current is Screen.Loading && current.fromStart)
    }

    fun open(images: List<String>) {
        if (images.isEmpty()) return
        if (screen is Screen.Exporting) {
            notice = Notice(Res.string.busy)
            return
        }
        session = null
        load(images.size) {
            val items = inBackground {
                images.distinct().mapIndexed { index, image ->
                    ensureActive()
                    BatchItem(index, image, readSizeOrNull(image))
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
        editing.editor.remember()
        load { edit(editing.editor.session, item) }
    }

    /** Opens a result to correct its crop. Exporting then replaces it. */
    fun review(item: BatchItem) {
        val current = (screen as? Screen.Finished)?.session ?: return
        val saved = item.outcome as? Outcome.Saved ?: return
        load {
            try {
                val image = inBackground { store.load(item.source) }
                screen = Screen.Editing(Editor(current, item, image, saved))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = Notice(failed(e, if (e is ImageTooLargeException) Res.string.too_large else Res.string.open_failed).reason)
                screen = Screen.Finished(current)
            }
        }
    }

    /** Continues with images that were skipped or not reached before cancelling. */
    fun continueRest() {
        val current = (screen as? Screen.Finished)?.session ?: return
        load { edit(current, current.openItems.firstOrNull()) }
    }

    fun showSettings() {
        if (screen == Screen.Start) screen = Screen.Settings
    }

    /** Whether nothing would be lost if the app closed now. */
    val isIdle get() = (screen == Screen.Start || screen == Screen.Settings) && !saving

    /** Returns from the result of a single image to its crop. The result stays, so one image can be cropped several times. */
    fun cropAgain() {
        val current = (screen as? Screen.Finished)?.session?.takeUnless { it.isBatch } ?: return
        val item = current.items.single()
        if (item.outcome !is Outcome.Saved) return
        item.outcome = null
        load { edit(current, item) }
    }

    /** Leaves the current screen. Returns to the results if this batch already has some, and from the result of a single image to its crop. */
    fun back() {
        if ((screen as? Screen.Finished)?.session?.isBatch == false) cropAgain() else leave()
    }

    /** Leaves the current screen, and the results for good. */
    fun leave() {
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
        when {
            editor.reviewing != null -> replaceResult(editor, editor.reviewing)
            editor.isBatch -> exportBatch(editor)
            else -> exportSingle(editor)
        }
    }

    private fun exportSingle(editor: Editor) {
        saving = true
        scope.launch {
            when (val outcome = exportOne(editor.item, editor.state.shape)) {
                is Outcome.Saved -> {
                    if (store.downloads) store.download(listOf(outcome.result))
                    if ((screen as? Screen.Editing)?.editor == editor) {
                        editor.item.outcome = outcome
                        screen = Screen.Finished(editor.session)
                    } else {
                        // The user has left the editor in the meantime.
                        notice = if (store.downloads) Notice(Res.string.downloaded) else Notice(Res.string.saved, outcome.result, folder = settings.folderName)
                    }
                }
                is Outcome.Failed -> notice = Notice(if (outcome.reason == Res.string.write_failed) Res.string.save_failed else outcome.reason)
                Outcome.Skipped -> Unit
            }
            saving = false
        }
    }

    private fun replaceResult(editor: Editor, old: Outcome.Saved) {
        saving = true
        scope.launch {
            when (val outcome = exportOne(editor.item, editor.state.shape)) {
                is Outcome.Saved -> {
                    editor.item.outcome = outcome
                    val left = delete(listOf(old.result))
                    if (left.isNotEmpty()) notice = Notice(Res.string.delete_failed, count = left.size)
                    // The user may have left the editor in the meantime.
                    if ((screen as? Screen.Editing)?.editor == editor) screen = Screen.Finished(editor.session)
                }
                is Outcome.Failed -> notice = Notice(outcome.reason)
                Outcome.Skipped -> Unit
            }
            saving = false
        }
    }

    private fun exportBatch(editor: Editor) {
        val session = editor.session
        editor.remember()
        val (chosen, skipped) = session.plan(editor.image.size).partition { it.second != null }
        // Leaving the editor also releases the displayed image, which frees memory for the batch.
        screen = Screen.Exporting(0, chosen.size)
        skipped.forEach { (item, _) -> item.outcome = Outcome.Skipped }
        chosen.forEach { (item, _) -> item.outcome = null }
        scope.launch {
            for ((item, crop) in chosen) {
                val progress = screen as Screen.Exporting
                if (progress.cancelling) break
                item.outcome = exportOne(item, crop!!, if (session.snapEach) session.stateFor(item.size!!).memory else null)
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

    private suspend fun exportOne(item: BatchItem, crop: CropShape, memory: EdgeMemory? = null): Outcome {
        val folder = settings.folder?.address
        return inBackground {
            try {
                store.export(item.source, crop, memory, folder).let { Outcome.Saved(it.result, it.crop, it.unsure.isNotEmpty()) }
            } catch (e: UnreadableImageException) {
                failed(e, Res.string.open_failed)
            } catch (e: ImageTooLargeException) {
                failed(e, Res.string.too_large)
            } catch (e: FolderUnavailableException) {
                failed(e, Res.string.folder_unavailable)
            } catch (e: Exception) {
                failed(e, Res.string.write_failed)
            }
        }
    }

    fun deleteResult(image: String) {
        scope.launch {
            val left = delete(listOf(image))
            notice = if (left.isEmpty()) Notice(Res.string.deleted) else Notice(Res.string.delete_failed, count = left.size)
        }
    }

    /** Deletes the results of this batch and returns to the editor with the same crop. */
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
            if (left.isNotEmpty()) notice = Notice(Res.string.delete_failed, count = left.size)
            edit(current, current.openItems.firstOrNull())
        }
    }

    /** Whether the results of a batch still have to be downloaded. */
    val downloads get() = store.downloads

    fun downloadResults() {
        val current = (screen as? Screen.Finished)?.session ?: return
        store.download(current.savedResults)
    }

    /** Returns the files that could not be deleted. */
    private suspend fun delete(images: List<String>): List<String> =
        inBackground { images.filterNot(store::delete) }

    private fun load(count: Int = 1, block: suspend () -> Unit) {
        loadJob?.cancel()
        showLoading(count)
        loadJob = scope.launch { block() }
    }

    /** Opens [first]. An unreadable image is marked as failed and the next one is tried. */
    private suspend fun edit(session: Session, first: BatchItem?) {
        var item = first
        while (item != null) {
            val source = item.source
            val failure = try {
                val image = inBackground { store.load(source) }
                screen = Screen.Editing(Editor(session, item, image))
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImageTooLargeException) {
                failed(e, Res.string.too_large)
            } catch (e: Exception) {
                failed(e, Res.string.open_failed)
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

    private fun readSizeOrNull(image: String) =
        try {
            store.readSize(image)
        } catch (e: Exception) {
            store.warn("Could not read the size", e)
            null
        }

    private fun failed(cause: Throwable, reason: StringResource): Outcome.Failed {
        store.warn("Could not process the image", cause)
        return Outcome.Failed(reason)
    }
}
