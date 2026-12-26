package magcrop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import magcrop.core.SnapLevel

/** What the loupe shows while an edge is dragged. */
enum class LoupeMode { MIDDLE, FINGER }

/** How the editor behaves. Kept between app starts. Call it from the main thread only. */
class EditorSettings(private val file: TextFile? = null, private val scope: CoroutineScope? = null, private val onError: (Exception) -> Unit = {}) {
    private var values by mutableStateOf(Values())
    private var changed = false
    private val lock = Mutex()

    var snap: SnapLevel
        get() = values.snap
        set(value) = change(values.copy(snap = value))

    var loupe: LoupeMode
        get() = values.loupe
        set(value) = change(values.copy(loupe = value))

    /** Whether corners can be dragged too, and not only edges. */
    var corners: Boolean
        get() = values.corners
        set(value) = change(values.copy(corners = value))

    init {
        if (file != null) scope?.launch {
            try {
                val read = lock.withLock { withContext(Dispatchers.IO) { file.read() } }
                if (read != null && !changed) values = parseSettings(read)
            } catch (e: Exception) {
                onError(e)
            }
        }
    }

    private fun change(next: Values) {
        changed = true
        values = next
        if (file != null) scope?.launch {
            try {
                // Takes the values when it is this job's turn, so the last write always has the latest state.
                lock.withLock {
                    val text = values.run { "${snap.name} ${loupe.name} $corners" }
                    withContext(Dispatchers.IO) { file.write(text) }
                }
            } catch (e: Exception) {
                onError(e)
            }
        }
    }
}

private data class Values(val snap: SnapLevel = SnapLevel.STRONG, val loupe: LoupeMode = LoupeMode.MIDDLE, val corners: Boolean = false)

/** Uses the default for anything that makes no sense. */
private fun parseSettings(text: String): Values {
    val words = text.trim().split(' ')
    val default = Values()
    return Values(
        SnapLevel.entries.find { it.name == words.getOrNull(0) } ?: default.snap,
        LoupeMode.entries.find { it.name == words.getOrNull(1) } ?: default.loupe,
        words.getOrNull(2)?.toBooleanStrictOrNull() ?: default.corners,
    )
}
