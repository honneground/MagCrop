package magcrop.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import magcrop.core.Axis
import magcrop.core.CropEdge
import magcrop.core.ImageSize
import magcrop.core.get
import magcrop.ui.BatchItem
import magcrop.ui.CropCanvas
import magcrop.ui.Editor
import magcrop.ui.MagCropTheme
import magcrop.ui.Session
import org.junit.After

/** Drags crop edges on the real canvas with injected touches, moving in small steps like a finger. */
class MagneticDragTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val density = context.resources.displayMetrics.density
    private val activity = instrumentation.startActivitySync(
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
    ) as MainActivity

    @After
    fun close() = instrumentation.runOnMainSync { activity.finish() }

    @Test
    fun edgesSnapToTheNearestBoundary() {
        // A title bar, a card with an outline, a divider and an icon, as in a typical app.
        val bitmap = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        fun box(color: Long, left: Float, top: Float, right: Float, bottom: Float) {
            paint.color = color.toInt()
            canvas.drawRect(left, top, right, bottom, paint)
        }
        canvas.drawColor(Color.WHITE)
        box(0xFF1F6FEB, 0f, 0f, 1080f, 210f)
        box(0xFFD0D7DE, 42f, 300f, 1038f, 1200f)
        box(0xFFF6F8FA, 45f, 303f, 1035f, 1197f)
        box(0xFFD0D7DE, 42f, 700f, 1038f, 703f)
        box(0xFF24292F, 90f, 400f, 180f, 490f)

        val editor = show(bitmap)
        val results = listOf(
            CropEdge.TOP to 216, CropEdge.TOP to 297, CropEdge.TOP to 308, CropEdge.TOP to 696, CropEdge.TOP to 707,
            CropEdge.BOTTOM to 1207, CropEdge.LEFT to 38, CropEdge.LEFT to 50, CropEdge.RIGHT to 1043,
        ).map { (edge, release) -> drag(editor, edge, release) }
        assertEquals(listOf(210, 300, 303, 700, 703, 1200, 42, 45, 1038), results)

        // The icon covers little of the frame, so it does not pull from as far away as the card does.
        assertEquals(560, drag(editor, CropEdge.TOP, 560), "The edge should stop freely below the icon")
    }

    private fun show(bitmap: Bitmap): Editor {
        val file = File(context.cacheDir, "drag.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val image = GalleryStore(context.contentResolver).load(Uri.fromFile(file).toString()).also { file.delete() }
        val item = BatchItem(0, file.path, ImageSize(bitmap.width, bitmap.height))
        val editor = Editor(Session(listOf(item)), item, image)
        instrumentation.runOnMainSync {
            activity.setContent {
                MagCropTheme {
                    val size = with(LocalDensity.current) { WIDTH.toDp() to HEIGHT.toDp() }
                    Box(Modifier.fillMaxSize()) { CropCanvas(editor, Modifier.offset { IntOffset(LEFT, TOP) }.requiredSize(size.first, size.second)) }
                }
            }
        }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(500)
        return editor
    }

    /** Drags [edge] from the image border to the image coordinate [release], then restores the full frame. */
    private fun drag(editor: Editor, edge: CropEdge, release: Int): Int {
        val size = editor.image.size
        val margin = 32 * density
        val scale = min((WIDTH - 2 * margin) / size.width, (HEIGHT - 2 * margin) / size.height)
        val vertical = edge.axis == Axis.VERTICAL
        val from = editor.state.crop[edge]
        val direction = if (release >= from) 1 else -1
        val origin = if (vertical) LEFT + (WIDTH - size.width * scale) / 2 else TOP + (HEIGHT - size.height * scale) / 2
        val across = if (vertical) TOP + HEIGHT / 2f else LEFT + WIDTH / 2f
        val downTime = SystemClock.uptimeMillis()
        fun touch(action: Int, travelled: Float) {
            val along = origin + from * scale + direction * travelled
            val event = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), action, if (vertical) along else across, if (vertical) across else along, 0,
            )
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            check(instrumentation.uiAutomation.injectInputEvent(event, true))
            event.recycle()
        }
        // Android predicts where a moving finger is heading, but not after a pause. People pause before letting go too.
        fun pause() = SystemClock.sleep(40)
        // The first movement only starts the drag and must clearly pass the system threshold. It does not count towards the distance.
        val slop = 16 * density
        val distance = abs(release - from) * scale
        val steps = (distance / STEP).toInt().coerceAtLeast(3)
        touch(MotionEvent.ACTION_DOWN, 0f)
        pause()
        touch(MotionEvent.ACTION_MOVE, slop)
        pause()
        for (step in 1..steps) {
            if (step == steps) pause()
            touch(MotionEvent.ACTION_MOVE, slop + distance * step / steps)
        }
        pause()
        touch(MotionEvent.ACTION_UP, slop + distance)
        instrumentation.waitForIdleSync()
        var result = 0
        instrumentation.runOnMainSync {
            result = editor.state.crop[edge]
            editor.state.undo()
        }
        return result
    }

    private companion object {
        /** Bounds of the crop canvas on a phone, in pixels. */
        const val LEFT = 21
        const val TOP = 296
        const val WIDTH = 1038
        const val HEIGHT = 1263

        /** Distance between two touch events in pixels. */
        const val STEP = 6
    }
}
