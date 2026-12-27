package magcrop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import magcrop.core.SnapLevel

/** What the loupe shows while an edge is dragged. [BOUNDARY] is where the line that holds the edge can be seen. */
enum class LoupeMode { MIDDLE, FINGER, BOUNDARY }

/** [factor] compares the loupe with the usual one. */
enum class LoupeSize(val factor: Float) { SMALL(0.7f), MEDIUM(1f), LARGE(1.4f) }

/** How much of the selection a line inside a picture has to fill before edges snap to it. */
enum class LineShare(val share: Float) { QUARTER(0.25f), HALF(0.5f), MOST(0.8f) }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** The colour that all others are derived from. [SYSTEM] takes them from the wallpaper, or is [VIOLET] where there is no such thing. */
enum class Accent(internal val seed: Long?) { SYSTEM(null), VIOLET(null), BLUE(0xFF1B6EF3), GREEN(0xFF2E7D32), ORANGE(0xFFE8710A), ROSE(0xFFD81B60) }

/** What the user has chosen, on the settings screen or in the editor. Kept between app starts. Call it from the main thread only. */
class AppSettings(private val file: TextFile? = null, private val scope: CoroutineScope? = null, private val onError: (Exception) -> Unit = {}) {
    private var values by mutableStateOf(Values())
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

    var theme: ThemeMode
        get() = values.theme
        set(value) = change(values.copy(theme = value))

    var accent: Accent
        get() = values.accent
        set(value) = change(values.copy(accent = value))

    var loupeSize: LoupeSize
        get() = values.loupeSize
        set(value) = change(values.copy(loupeSize = value))

    var lineShare: LineShare
        get() = values.lineShare
        set(value) = change(values.copy(lineShare = value))

    init {
        // The file is tiny. Reading it later would show the wrong theme for a moment.
        try {
            file?.read()?.let { values = parseSettings(it) }
        } catch (e: Exception) {
            onError(e)
        }
    }

    private fun change(next: Values) {
        values = next
        if (file != null) scope?.launch {
            try {
                // Takes the values when it is this job's turn, so the last write always has the latest state.
                lock.withLock {
                    val text = values.run { "${snap.name} ${loupe.name} $corners ${theme.name} ${accent.name} ${loupeSize.name} ${lineShare.name}" }
                    inBackground { file.write(text) }
                }
            } catch (e: Exception) {
                onError(e)
            }
        }
    }
}

private data class Values(
    val snap: SnapLevel = SnapLevel.SOFT,
    val loupe: LoupeMode = LoupeMode.MIDDLE,
    val corners: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val accent: Accent = Accent.SYSTEM,
    val loupeSize: LoupeSize = LoupeSize.MEDIUM,
    val lineShare: LineShare = LineShare.HALF,
)

/** Uses the default for anything that is missing or makes no sense. The web page also reads the fourth word. */
private fun parseSettings(text: String): Values {
    val words = text.trim().split(' ')
    val default = Values()
    fun <T : Enum<T>> pick(at: Int, entries: List<T>, default: T) = entries.find { it.name == words.getOrNull(at) } ?: default
    return Values(
        pick(0, SnapLevel.entries, default.snap),
        pick(1, LoupeMode.entries, default.loupe),
        words.getOrNull(2)?.toBooleanStrictOrNull() ?: default.corners,
        pick(3, ThemeMode.entries, default.theme),
        pick(4, Accent.entries, default.accent),
        pick(5, LoupeSize.entries, default.loupeSize),
        pick(6, LineShare.entries, default.lineShare),
    )
}
