package magcrop.desktop

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.math.min
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import magcrop.core.CropEdge
import magcrop.core.CropRect
import magcrop.ui.CropController
import magcrop.ui.Editor
import magcrop.ui.Screen

@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class DesktopAppTest {
    private val folder: File = Files.createTempDirectory("magcrop-test").toFile()
    private val results = File(folder, "results")
    private val store = FileStore(results)

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    /** A light page between a dark bar at the top (120 px) and one at the bottom (90 px). */
    private fun page(name: String): String {
        val image = BufferedImage(600, 1000, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = Color(0xF4F4F8)
            fillRect(0, 0, 600, 1000)
            color = Color(0x203040)
            fillRect(0, 0, 600, 120)
            fillRect(0, 910, 600, 90)
            dispose()
        }
        return File(folder, name).also { ImageIO.write(image, "png", it) }.path
    }

    private fun test(width: Int = 1100, height: Int = 760, block: DesktopComposeUiTest.(CropController) -> Unit) =
        runDesktopComposeUiTest(width, height) {
            val controller = CropController(store, CoroutineScope(Dispatchers.Swing))
            setContent { MagCrop(controller, store) {} }
            block(controller)
        }

    private fun DesktopComposeUiTest.edit(controller: CropController, vararg images: String): Editor {
        runOnUiThread { controller.open(images.toList()) }
        waitUntil(timeoutMillis = 20_000) { controller.screen is Screen.Editing }
        waitForIdle()
        return assertIs<Screen.Editing>(controller.screen).editor
    }

    /** Drags with the left mouse button between two image positions, while the whole image is visible. */
    private fun DesktopComposeUiTest.drag(editor: Editor, from: Offset, to: Offset) {
        canvas().performMouseInput {
            val margin = 32 * density
            val image = editor.image.size
            val scale = min((width - 2 * margin) / image.width, (height - 2 * margin) / image.height)
            val origin = Offset((width - image.width * scale) / 2, (height - image.height * scale) / 2)
            // The first movement only starts the drag and does not count.
            val slop = (to - from).let { it / it.getDistance() } * (viewConfiguration.touchSlop + 1)
            val start = origin + from * scale
            moveTo(start)
            press()
            moveTo(start + slop)
            for (step in 1..20) moveTo(start + slop + (to - from) * scale * (step / 20f))
            release()
        }
        waitForIdle()
    }

    private fun DesktopComposeUiTest.canvas() = onNode(hasContentDescription("Crop canvas", substring = true))

    /** Saves the window content for a look by eye when a folder is given. */
    private fun DesktopComposeUiTest.picture(name: String) {
        val target = System.getProperty("magcrop.pictures") ?: return
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(target, "$name.png"))
    }

    @Test
    fun `edges snap to the page and the batch is saved`() = test { controller ->
        picture("start")
        val editor = edit(controller, page("a.png"), page("b.png"), page("c.png"))
        drag(editor, Offset(300f, 0f), Offset(300f, 113f))
        drag(editor, Offset(300f, 1000f), Offset(300f, 918f))
        assertEquals(CropRect(0, 120, 600, 910), editor.state.crop)
        picture("editor")
        onNode(hasText("Crop all 3 images") and hasClickAction()).performClick()
        waitUntil(timeoutMillis = 20_000) { controller.screen is Screen.Finished }
        assertEquals(setOf("a_crop.png", "b_crop.png", "c_crop.png"), results.list()!!.toSet())
        assertTrue(results.listFiles()!!.all { ImageIO.read(it).height == 790 })
        picture("results")
    }

    @Test
    fun `free corners work in a narrow window`() = test(440, 760) { controller ->
        val editor = edit(controller, page("a.png"))
        onNodeWithContentDescription("Free corners").performClick()
        drag(editor, Offset(0f, 0f), Offset(60f, 200f))
        assertTrue(editor.state.quad!!.corners[0].x > 40, "${editor.state.quad}")
        onNodeWithContentDescription("Straighten").assertExists()
        picture("free")
    }

    @Test
    fun `the mouse wheel zooms for finer dragging`() = test { controller ->
        val editor = edit(controller, page("a.png"))
        runOnUiThread { editor.session.snapEnabled = false }
        drag(editor, Offset(300f, 0f), Offset(300f, 300f))
        val whole = editor.state.crop.top
        runOnUiThread { editor.state.undo() }
        canvas().performMouseInput {
            moveTo(center.copy(y = 32 * density))
            repeat(4) { scroll(-1f) }
        }
        // The same hand movement now covers less of the image.
        drag(editor, Offset(300f, 0f), Offset(300f, 300f))
        assertEquals(300, whole, "without zoom")
        assertTrue(editor.state.crop.top in 100..200, "zoomed: ${editor.state.crop.top}")
        picture("zoomed")
    }

    @Test
    fun `keys move the selected edge, undo and go back`() = test { controller ->
        val editor = edit(controller, page("a.png"))
        var picks = 0
        fun press(key: Key, shift: Boolean = false, ctrl: Boolean = false) = runOnUiThread {
            onKey(KeyEvent(key, KeyEventType.KeyDown, isShiftPressed = shift, isCtrlPressed = ctrl), controller) { picks++ }
        }
        assertEquals(false, press(Key.DirectionDown), "no edge is selected")
        runOnUiThread { editor.state.selected = CropEdge.TOP }
        press(Key.DirectionDown)
        press(Key.DirectionDown, shift = true)
        assertEquals(11, editor.state.crop.top)
        assertEquals(false, press(Key.DirectionLeft), "the top edge only moves up and down")
        press(Key.Z, ctrl = true)
        assertEquals(1, editor.state.crop.top)
        press(Key.O, ctrl = true)
        assertEquals(1, picks)
        press(Key.Escape)
        assertIs<Screen.Start>(controller.screen)
        waitForIdle()
        onNodeWithText("You can also drop images onto this window").assertExists()
        assertNull(results.list())
    }
}
