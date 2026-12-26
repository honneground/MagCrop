package magcrop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import magcrop.core.Axis

/** Escape goes back. Arrow keys move the selected edge like the step buttons, and Shift makes pixel steps ten times larger. */
fun onKey(event: KeyEvent, controller: CropController, onPick: () -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val editor = (controller.screen as? Screen.Editing)?.editor
    val state = editor?.state
    val command = event.isCtrlPressed || event.isMetaPressed
    val axis = state?.selected?.axis
    fun move(direction: Int) = editor?.step(direction, controller.settings.snap, if (event.isShiftPressed) 10 else 1)
    when {
        command && event.key == Key.O -> onPick()
        command && event.key == Key.Z && state != null -> state.undo()
        event.key == Key.Escape && controller.screen != Screen.Start -> controller.back()
        event.key == Key.DirectionLeft && axis == Axis.VERTICAL -> move(-1)
        event.key == Key.DirectionRight && axis == Axis.VERTICAL -> move(1)
        event.key == Key.DirectionUp && axis == Axis.HORIZONTAL -> move(-1)
        event.key == Key.DirectionDown && axis == Axis.HORIZONTAL -> move(1)
        else -> return false
    }
    return true
}
