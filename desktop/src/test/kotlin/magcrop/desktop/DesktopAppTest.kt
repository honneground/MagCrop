package magcrop.desktop

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.math.min
import kotlin.concurrent.thread
import kotlin.math.abs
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
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.ImageSize
import magcrop.core.SnapLevel
import magcrop.ui.CropController
import magcrop.ui.Editor
import magcrop.ui.LoupeMode
import magcrop.ui.Screen
import magcrop.ui.onKey

@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class DesktopAppTest {
    private val folder: File = Files.createTempDirectory("magcrop-test").toFile()
    private val results = File(folder, "results")
    private val store = FileStore(results)
    private val settings = SettingsFile(File(folder, "settings/saved.txt"))
    private val preferences = SettingsFile(File(folder, "settings/preferences.txt"))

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
            val controller = CropController(store, settings, preferences, CoroutineScope(Dispatchers.Swing))
            setContent { MagCrop(controller, store) {} }
            block(controller)
        }

    /** Windows refuses to open a file at the moment it is replaced. */
    private fun SettingsFile.holds(text: String) = try { read() == text } catch (_: IOException) { false }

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

    /** Clicks an image position while the whole image is visible. */
    private fun DesktopComposeUiTest.tap(editor: Editor, at: Offset) {
        canvas().performMouseInput {
            val margin = 32 * density
            val image = editor.image.size
            val scale = min((width - 2 * margin) / image.width, (height - 2 * margin) / image.height)
            click(Offset((width - image.width * scale) / 2, (height - image.height * scale) / 2) + at * scale)
        }
    }

    private fun DesktopComposeUiTest.canvas() = onNode(hasContentDescription("Crop canvas", substring = true))

    /** Saves the window content for a look by eye when a folder is given. */
    private fun DesktopComposeUiTest.picture(name: String) {
        val target = System.getProperty("magcrop.pictures") ?: return
        waitForIdle()
        ImageIO.write(captureToImage().toAwtImage(), "png", File(target, "$name.png"))
    }

    @Test
    fun `edges snap to the page and the batch is saved`() = test { controller ->
        picture("start")
        val editor = edit(controller, page("a.png"), page("b.png"), page("c.png"))
        drag(editor, Offset(300f, 0f), Offset(300f, 117f))
        drag(editor, Offset(300f, 1000f), Offset(300f, 913f))
        assertEquals(CropRect(0, 120, 600, 910), editor.state.crop)
        picture("editor")
        onNode(hasText("Crop all 3 images") and hasClickAction()).performClick()
        waitUntil(timeoutMillis = 20_000) { controller.screen is Screen.Finished }
        assertEquals(setOf("a_crop.png", "b_crop.png", "c_crop.png"), results.list()!!.toSet())
        assertTrue(results.listFiles()!!.all { ImageIO.read(it).height == 790 })
        picture("results")
    }

    @Test
    fun `a click selects the area and another one steps outwards`() {
        val path = page("a.png")
        val file = File(path)
        val image = ImageIO.read(file)
        image.createGraphics().apply {
            color = Color(0x3070C0)
            fillRect(80, 300, 440, 300)
            dispose()
        }
        ImageIO.write(image, "png", file)
        test { controller ->
            val editor = edit(controller, path)
            val picture = CropRect(80, 300, 520, 600)
            val page = CropRect(0, 120, 600, 910)
            val pageAndBar = CropRect(0, 0, 600, 910)
            for (expected in listOf(picture, page, pageAndBar, picture)) {
                tap(editor, Offset(300f, 450f))
                try {
                    waitUntil(timeoutMillis = 5_000) { editor.state.crop == expected }
                } catch (e: ComposeTimeoutException) {
                    throw AssertionError("Selected ${editor.state.crop} instead of $expected", e)
                }
            }
            runOnUiThread { editor.state.undo() }
            assertEquals(pageAndBar, editor.state.crop)
        }
    }

    @Test
    fun `crops can be saved, used again after a restart and removed`() {
        val path = page("a.png")
        val crop = CropRect(0, 120, 600, 910)
        test { controller ->
            val editor = edit(controller, path)
            onNodeWithContentDescription("Saved crops").performClick()
            onNodeWithText("Save this crop").assertIsNotEnabled()
            runOnUiThread { editor.state.apply(crop) }
            onNodeWithText("Save this crop").performClick()
            waitUntil(timeoutMillis = 10_000) { settings.holds("600 1000 0 120 600 910") }
        }
        test { controller ->
            val editor = edit(controller, path)
            onNodeWithContentDescription("Saved crops").performClick()
            picture("saved")
            onNodeWithText("600 × 790").performClick()
            waitForIdle()
            assertEquals(crop, editor.state.crop)
            onNodeWithContentDescription("Saved crops").performClick()
            onNodeWithContentDescription("Remove saved crop").performClick()
            waitUntil(timeoutMillis = 10_000) { settings.holds("") }
        }
    }

    @Test
    fun `settings are saved although something else reads the file`() {
        settings.write("old")
        // On Windows, an open file like this one cannot be replaced.
        val reader = File(folder, "settings/saved.txt").inputStream()
        val release = thread {
            Thread.sleep(300)
            reader.close()
        }
        settings.write("new")
        release.join()
        assertEquals("new", settings.read())
    }

    @Test
    fun `images on their way are announced and can be cancelled`() = test { controller ->
        waitForIdle()
        runOnUiThread { controller.prepare(1) }
        onNodeWithText("Opening image…").assertIsDisplayed()
        // The start screen stays in view.
        onNodeWithText("MagCrop").assertIsDisplayed()
        runOnUiThread { controller.prepare(2) }
        onNodeWithText("Opening images…").assertIsDisplayed()
        runOnUiThread { controller.back() }
        onNodeWithText("Choose images").assertIsDisplayed()
    }

    @Test
    fun `damaged saved crops are ignored`() {
        settings.write("nonsense\n600 1000 0 120 600 910\n600 1000 0 120 9999 910\n600 1000 50 5 20 9\n1 2 3\n600 1000 0 0 600 10 590 900 5.5 880")
        test { controller ->
            waitForIdle()
            val size = ImageSize(600, 1000)
            waitUntil(timeoutMillis = 10_000) { controller.saved.forSize(size).size == 2 }
            assertIs<CropQuad>(controller.saved.forSize(size)[1].shape)
            assertTrue(controller.saved.forSize(ImageSize(600, 999)).isEmpty())
        }
    }

    @Test
    fun `free corners work in a narrow window`() = test(440, 760) { controller ->
        val editor = edit(controller, page("a.png"))
        runOnUiThread { controller.settings.snap = SnapLevel.STRONG }
        onNodeWithContentDescription("Perspective").performClick()
        drag(editor, Offset(0f, 0f), Offset(60f, 200f))
        // Nothing is visible at that place, so the corner goes to where the title bar meets the image border.
        val strong = editor.state.quad!!.corners[0]
        assertTrue(strong.x < 1 && abs(strong.y - 120) < 1, "$strong")
        runOnUiThread {
            editor.state.undo()
            controller.settings.snap = SnapLevel.OFF
        }
        drag(editor, Offset(0f, 0f), Offset(60f, 200f))
        assertTrue(editor.state.quad!!.corners[0].x > 40, "${editor.state.quad}")
        onNodeWithContentDescription("Straighten").assertExists()
        picture("free")
    }

    @Test
    fun `a tap selects a leaning sheet in perspective mode`() {
        val sheet = listOf(Offset(90f, 160f), Offset(500f, 220f), Offset(470f, 860f), Offset(110f, 820f))
        val image = BufferedImage(600, 1000, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = Color(0x6B4F3A)
            fillRect(0, 0, 600, 1000)
            color = Color(0xF4F1EA)
            fillPolygon(IntArray(4) { sheet[it].x.toInt() }, IntArray(4) { sheet[it].y.toInt() }, 4)
            dispose()
        }
        val path = File(folder, "sheet.png").also { ImageIO.write(image, "png", it) }.path
        test { controller ->
            val editor = edit(controller, path)
            onNodeWithContentDescription("Perspective").performClick()
            val whole = editor.state.quad
            tap(editor, Offset(300f, 500f))
            waitUntil(timeoutMillis = 10_000) { editor.state.quad != whole }
            editor.state.quad!!.corners.zip(sheet).forEach { (found, expected) ->
                assertTrue(abs(found.x - expected.x) < 2 && abs(found.y - expected.y) < 2, "$found should be at $expected")
            }
            picture("tapped")
            runOnUiThread { editor.state.undo() }
            assertEquals(whole, editor.state.quad)
        }
    }

    @Test
    fun `the mouse wheel zooms for finer dragging`() = test { controller ->
        val editor = edit(controller, page("a.png"))
        runOnUiThread { controller.settings.snap = SnapLevel.OFF }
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
    fun `only edges move until corners are turned on`() = test { controller ->
        val editor = edit(controller, page("a.png"))
        runOnUiThread { controller.settings.snap = SnapLevel.STRONG }
        drag(editor, Offset(300f, 0f), Offset(300f, 40f))
        assertEquals(0, editor.state.crop.top, "nothing to stop at before the title bar ends")
        drag(editor, Offset(4f, 0f), Offset(104f, 200f))
        assertEquals(CropRect(0, 120, 600, 1000), editor.state.crop)
        onNodeWithContentDescription("Next edge down").performClick()
        assertEquals(910, editor.state.crop.top)
        onNodeWithContentDescription("Next edge up").performClick()
        assertEquals(120, editor.state.crop.top)

        onNodeWithContentDescription("Snapping").performClick()
        picture("levels")
        onNode(hasText("Off") and hasClickAction()).performClick()
        onNodeWithContentDescription("Loupe").performClick()
        picture("loupe")
        onNode(hasText("At your finger") and hasClickAction()).performClick()
        onNodeWithContentDescription("Drag corners").performClick()
        drag(editor, Offset(0f, 120f), Offset(100f, 200f))
        assertEquals(100 to 200, editor.state.crop.left to editor.state.crop.top)
        picture("corners")
        waitUntil(timeoutMillis = 10_000) { preferences.holds("OFF FINGER true") }
    }

    @Test
    fun `settings are read at the start and damaged ones are ignored`() {
        preferences.write("SOFT nonsense true")
        test { controller ->
            waitUntil(timeoutMillis = 10_000) { controller.settings.snap == SnapLevel.SOFT }
            assertEquals(LoupeMode.MIDDLE, controller.settings.loupe)
            assertTrue(controller.settings.corners)
        }
    }

    @Test
    fun `keys move the selected edge, undo and go back`() = test { controller ->
        val editor = edit(controller, page("a.png"))
        controller.settings.snap = SnapLevel.SOFT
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
