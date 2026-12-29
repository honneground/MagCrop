package magcrop.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import magcrop.core.Axis
import magcrop.core.CropEdge
import magcrop.core.ImageSize
import magcrop.core.Point
import magcrop.core.SnapLevel
import magcrop.core.get
import magcrop.ui.BatchItem
import magcrop.ui.CropCanvas
import magcrop.ui.Editor
import magcrop.ui.AppSettings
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

    private val settings = AppSettings()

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
        // Strong snapping goes to the nearest boundary from anywhere.
        instrumentation.runOnMainSync { settings.snap = SnapLevel.STRONG }
        assertEquals(listOf(210, 300, 1200, 45), listOf(CropEdge.TOP to 130, CropEdge.TOP to 262, CropEdge.BOTTOM to 1500, CropEdge.LEFT to 200).map { (edge, release) -> drag(editor, edge, release) })
        instrumentation.runOnMainSync { settings.snap = SnapLevel.SOFT }
        val results = listOf(
            CropEdge.TOP to 216, CropEdge.TOP to 297, CropEdge.TOP to 308, CropEdge.TOP to 696, CropEdge.TOP to 707,
            CropEdge.BOTTOM to 1207, CropEdge.LEFT to 38, CropEdge.LEFT to 50, CropEdge.RIGHT to 1043,
        ).map { (edge, release) -> drag(editor, edge, release) }
        assertEquals(listOf(210, 300, 303, 700, 703, 1200, 42, 45, 1038), results)

        // The icon covers little of the frame, so it does not pull from as far away as the card does.
        assertEquals(560, drag(editor, CropEdge.TOP, 560), "The edge should stop freely below the icon")
    }

    private val sheet = listOf(Point(130f, 260f), Point(930f, 330f), Point(860f, 2050f), Point(90f, 1960f))

    /** Shows a light sheet on a brown table with free corners. */
    private fun showSheet(): Editor {
        val bitmap = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF6B4F3A.toInt())
        val path = Path().apply {
            sheet.forEachIndexed { i, it -> if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
            close()
        }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF4F1EA.toInt() })
        return show(bitmap).also { editor -> instrumentation.runOnMainSync { editor.state.setFree(true) } }
    }

    private fun assertOnSheet(editor: Editor) = editor.state.quad!!.corners.zip(sheet).forEach { (found, expected) ->
        assertTrue(found.distanceTo(expected) < 1.5f, "$found should be at $expected")
    }

    @Test
    fun freeCornersSnapToATiltedSheet() {
        val editor = showSheet()
        instrumentation.runOnMainSync { settings.corners = true }
        val away = listOf(Point(-20f, 15f), Point(18f, -20f), Point(20f, 20f), Point(-15f, -20f))
        sheet.forEachIndexed { i, corner -> touch(editor, editor.state.quad!!.corners[i], corner + away[i]) }
        assertOnSheet(editor)
    }

    @Test
    fun aTapSelectsATiltedSheet() {
        val editor = showSheet()
        val whole = editor.state.quad
        touch(editor, Point(500f, 1200f), Point(500f, 1200f))
        val end = SystemClock.uptimeMillis() + 10_000
        while (editor.state.quad == whole && SystemClock.uptimeMillis() < end) SystemClock.sleep(50)
        assertOnSheet(editor)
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
                    Box(Modifier.fillMaxSize()) { CropCanvas(editor, settings, Modifier.offset { IntOffset(LEFT, TOP) }.requiredSize(size.first, size.second)) }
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
        val from = editor.state.crop[edge].toFloat()
        val to = release.toFloat()
        if (edge.axis == Axis.VERTICAL) {
            touch(editor, Point(from, size.height / 2f), Point(to, size.height / 2f))
        } else {
            touch(editor, Point(size.width / 2f, from), Point(size.width / 2f, to))
        }
        var result = 0
        instrumentation.runOnMainSync {
            result = editor.state.crop[edge]
            editor.state.undo()
        }
        return result
    }

    /** Waits until the view no longer moves and returns its scale. */
    private fun awaitView(editor: Editor): Float {
        var scale: Float
        do {
            instrumentation.waitForIdleSync()
            scale = editor.viewport.scale
            val offset = editor.viewport.offset
            SystemClock.sleep(100)
        } while (editor.viewport.scale != scale || editor.viewport.offset != offset)
        return scale
    }

    /** Moves a finger from one image position to another. */
    private fun touch(editor: Editor, from: Point, to: Point) {
        val scale = awaitView(editor)
        val origin = editor.viewport.offset.let { Point(LEFT + it.x, TOP + it.y) }
        val distance = from.distanceTo(to) * scale
        val direction = if (distance > 0) (to - from) * (scale / distance) else to - from
        val start = origin + from * scale
        val downTime = SystemClock.uptimeMillis()
        fun touch(action: Int, travelled: Float) {
            val at = start + direction * travelled
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            check(instrumentation.uiAutomation.injectInputEvent(event, true))
            event.recycle()
        }
        // Android predicts where a moving finger is heading, but not after a pause. People pause before letting go too.
        fun pause() = SystemClock.sleep(40)
        // The first movement only starts the drag and must clearly pass the system threshold. It does not count towards the distance.
        val slop = 16 * density
        val steps = (distance / STEP).toInt().coerceAtLeast(3)
        touch(MotionEvent.ACTION_DOWN, 0f)
        if (from == to) return touch(MotionEvent.ACTION_UP, 0f)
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
