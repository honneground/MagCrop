package magcrop.app

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import magcrop.core.CropEdge
import magcrop.core.CropRect
import magcrop.core.get
import magcrop.core.moved

/** The image being edited and its crop rectangle. */
class Editor(val image: LoadedImage) {
    var crop by mutableStateOf(CropRect(0, 0, image.size.width, image.size.height))
        private set
    var selected by mutableStateOf<CropEdge?>(null)
    var snapEnabled by mutableStateOf(true)
    private val history = mutableStateListOf<CropRect>()
    val canUndo get() = history.isNotEmpty()

    fun move(edge: CropEdge, position: Int) {
        crop = crop.moved(edge, position, image.size)
    }

    /** Call when a drag ends. [before] is the rectangle from before the drag. */
    fun commit(before: CropRect) {
        if (before != crop) history += before
    }

    fun nudge(delta: Int) {
        val edge = selected ?: return
        val before = crop
        move(edge, crop[edge] + delta)
        commit(before)
    }

    fun undo() {
        crop = history.removeLastOrNull() ?: return
    }
}

/** Something to tell the user. [result] is a file that was just exported and can be deleted again. */
class Notice(@param:StringRes val text: Int, val result: Uri? = null)

class CropViewModel(application: Application) : AndroidViewModel(application) {
    private val resolver get() = getApplication<Application>().contentResolver

    var editor by mutableStateOf<Editor?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Notice?>(null)
    private var loadJob: Job? = null

    fun open(uri: Uri) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            loading = true
            editor = null
            try {
                editor = Editor(withContext(Dispatchers.IO) { resolver.loadImage(uri) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                report("Out of memory while opening the image", e, R.string.too_large)
            } catch (e: Exception) {
                report("Could not open the image", e, R.string.open_failed)
            }
            loading = false
        }
    }

    fun close() {
        loadJob?.cancel()
        loading = false
        editor = null
    }

    fun export() {
        val current = editor ?: return
        if (saving) return
        saving = true
        viewModelScope.launch {
            try {
                val crop = current.crop
                notice = Notice(R.string.saved, withContext(Dispatchers.IO) { resolver.exportCrop(current.image.uri, crop) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                report("Out of memory while saving", e, R.string.too_large)
            } catch (e: Exception) {
                report("Could not save", e, R.string.save_failed)
            } finally {
                saving = false
            }
        }
    }

    fun deleteResult(uri: Uri) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { resolver.delete(uri, null, null) }
            notice = Notice(R.string.deleted)
        }
    }

    private fun report(message: String, cause: Throwable, @StringRes text: Int) {
        Log.w("MagCrop", message, cause)
        notice = Notice(text)
    }
}
