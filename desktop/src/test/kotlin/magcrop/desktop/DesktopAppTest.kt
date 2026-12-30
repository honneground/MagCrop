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
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import magcrop.core.CropEdge
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.ImageSize
import magcrop.core.Point
import magcrop.core.SnapLevel
import magcrop.ui.Accent
import magcrop.ui.CropController
import magcrop.ui.Editor
import magcrop.ui.Folder
import magcrop.ui.LineShare
import magcrop.ui.LoupeMode
import magcrop.ui.LoupeSize
import magcrop.ui.InstallStep
import magcrop.ui.Release
import magcrop.ui.Screen
import magcrop.ui.ThemeMode
import magcrop.ui.UpdateCheck
import magcrop.ui.UpdateStatus
import magcrop.ui.Updater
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

    private fun test(width: Int = 1100, height: Int = 760, updates: UpdateCheck? = null, block: DesktopComposeUiTest.(CropController) -> Unit) =
        runDesktopComposeUiTest(width, height) {
            val controller = CropController(store, settings, preferences, CoroutineScope(Dispatchers.Swing))
            setContent { MagCrop(controller, store, updates) {} }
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

    /** Drags with the left mouse button between two image positions. With another [scale], the hand moves as far as it would at that zoom. */
    private fun DesktopComposeUiTest.drag(editor: Editor, from: Offset, to: Offset, release: Boolean = true, scale: Float = editor.viewport.scale) {
        canvas().performMouseInput {
            // The first movement only starts the drag and does not count.
            val slop = (to - from).let { it / it.getDistance() } * (viewConfiguration.touchSlop + 1)
            val start = editor.viewport.toScreen(Point(from.x, from.y))
            moveTo(start)
            press()
            moveTo(start + slop)
            for (step in 1..20) moveTo(start + slop + (to - from) * scale * (step / 20f))
            if (release) release()
        }
        waitForIdle()
    }

    /** Clicks an image position. */
    private fun DesktopComposeUiTest.tap(editor: Editor, at: Offset) {
        canvas().performMouseInput {
            click(editor.viewport.toScreen(Point(at.x, at.y)))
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

    /** Pretends to find, download and install version 0.15.0. */
    private class FakeUpdater(var answer: () -> Release) : Updater {
        val calls = mutableListOf<String>()
        var downloaded = false
        var result: InstallStep = InstallStep.Confirming
        override val version = "0.14.1"
        override val canInstall = true
        /** Holds up the search or the download while it is not complete. */
        var gate = CompletableDeferred(Unit)
        override suspend fun findNewest() = gate.await().let { answer() }.also { calls += "find" }
        override suspend fun download(version: String, onStep: (InstallStep) -> Unit) {
            calls += "download $version"
            onStep(InstallStep.Downloading(1_100_000, 9_900_000))
            gate.await()
            downloaded = true
        }
        override fun hasDownload(version: String) = downloaded
        override suspend fun install(version: String) = result.also { calls += "install $version" }
        override fun askForPermission() { calls += "ask" }
        override fun cleanUp() { downloaded = false }
        override fun warn(message: String, cause: Throwable) = Unit
    }

    private fun updateCheck(updater: Updater) =
        UpdateCheck(updater, SettingsFile(File(folder, "settings/update.txt")), CoroutineScope(Dispatchers.Swing)) { true }

    @Test
    fun `updates are found in the settings, and only when asked`() {
        val updater = FakeUpdater { Release("0.14.1") }
        val updates = updateCheck(updater)
        test(updates = updates) { controller ->
            onNodeWithContentDescription("Settings").performClick()
            waitForIdle()
            onNodeWithText("Version 0.14.1").performScrollTo().assertIsDisplayed()
            assertEquals(emptyList(), updater.calls)
            onNodeWithText("Check for updates").performClick()
            waitUntil(timeoutMillis = 10_000) { updates.status == UpdateStatus.UpToDate }
            onNodeWithText("Up to date").assertIsDisplayed()
            onNodeWithContentDescription("Back").performClick()
            assertEquals(Screen.Start, controller.screen)
        }
    }

    @Test
    fun `an update can be retried, installed and continued after a restart`() {
        val updater = FakeUpdater { throw IOException("offline") }
        val first = updateCheck(updater)
        test(updates = first) { controller ->
            runOnUiThread { controller.showSettings() }
            onNodeWithText("Check for updates").performClick()
            waitUntil(timeoutMillis = 10_000) { first.status == UpdateStatus.Failed }
            onNodeWithText("Couldn't check for updates").assertIsDisplayed()
            updater.answer = { Release("0.15.0", "• Better", "2026-12-27") }
            onNodeWithText("Try again").performClick()
            waitUntil(timeoutMillis = 10_000) { first.isShown }
            onNodeWithText("MagCrop 0.15.0 is available").assertIsDisplayed()
            picture("update")
            onNodeWithText("0.14.1 → 0.15.0 · 2026-12-27").assertIsDisplayed()
            onNodeWithText("• Better").assertIsDisplayed()
            updater.result = InstallStep.NeedsPermission
            onNodeWithText("Download and install").performClick()
            waitUntil(timeoutMillis = 10_000) { first.step == InstallStep.NeedsPermission }
            onNodeWithText("Allow").performClick()
        }
        assertEquals(listOf("find", "download 0.15.0", "install 0.15.0", "ask"), updater.calls)
        // Android ends the app when the permission is given.
        updater.calls.clear()
        updater.result = InstallStep.Confirming
        val second = updateCheck(updater)
        test(updates = second) { controller ->
            waitUntil(timeoutMillis = 10_000) { second.step == InstallStep.Confirming }
            assertEquals(listOf("download 0.15.0", "install 0.15.0"), updater.calls)
            onNodeWithText("Later").performClick()
            runOnUiThread { controller.showSettings() }
            onNodeWithText("MagCrop 0.15.0 is downloaded").assertIsDisplayed()
            onNodeWithText("Discard").performScrollTo().performClick()
            waitUntil(timeoutMillis = 10_000) { !updater.downloaded }
            onNodeWithText("Check for updates").assertIsDisplayed()
        }
    }

    @Test
    fun `nothing moves while an update is found and downloaded`() {
        val updater = FakeUpdater { Release("0.15.0", "• Better", "2026-12-27") }
        val updates = updateCheck(updater)
        test(440, 1000, updates) { controller ->
            fun heightOf(text: String) = onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top
            runOnUiThread { controller.showSettings() }
            onNodeWithText("GitHub").performScrollTo()
            waitForIdle()
            val row = heightOf("GitHub")
            updater.gate = CompletableDeferred()
            // The indicators move all the time, so there is no idle moment to wait for.
            mainClock.autoAdvance = false
            onNodeWithText("Check for updates").performClick()
            mainClock.advanceTimeBy(1_000)
            assertEquals(UpdateStatus.Checking, updates.status)
            assertEquals(row, heightOf("GitHub"))
            updater.gate.complete(Unit)
            waitUntil(timeoutMillis = 10_000) { updates.isShown }
            mainClock.advanceTimeBy(2_000)

            val title = heightOf("MagCrop 0.15.0 is available")
            updater.gate = CompletableDeferred()
            onNodeWithText("Download and install").performClick()
            val places = List(40) {
                mainClock.advanceTimeBy(16)
                heightOf("MagCrop 0.15.0 is available")
            }
            waitUntil(timeoutMillis = 10_000) { (updates.step as? InstallStep.Downloading)?.total == 9_900_000L }
            mainClock.advanceTimeBy(1_000)
            onNodeWithText("Downloading… 1.1 of 9.9 MB").assertIsDisplayed()
            assertEquals(setOf(title), (places + heightOf("MagCrop 0.15.0 is available")).toSet())
            updater.gate.complete(Unit)
            mainClock.autoAdvance = true
        }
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
        onNodeWithContentDescription("Drag corners").performClick()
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
    fun `perspective mode leaves the choice about corners alone`() = test { controller ->
        val editor = edit(controller, page("a.png"))
        runOnUiThread { controller.settings.snap = SnapLevel.OFF }
        onNodeWithContentDescription("Perspective").performClick()
        onNodeWithContentDescription("Drag corners").assertIsEnabled().assertIsOff()
        // A drag near a corner takes one side, which stays parallel.
        drag(editor, Offset(4f, 0f), Offset(104f, 200f))
        val (topLeft, topRight) = editor.state.quad!!.corners
        assertTrue(abs(topLeft.x) < 1 && abs(topLeft.y - 200) < 3 && abs(topRight.y - topLeft.y) < 1, "${editor.state.quad}")
        runOnUiThread { editor.state.undo() }
        onNodeWithContentDescription("Drag corners").performClick().assertIsOn()
        drag(editor, Offset(0f, 0f), Offset(100f, 200f))
        assertTrue(editor.state.quad!!.corners[0].x > 90 && editor.state.quad!!.corners[1].y < 1, "${editor.state.quad}")
        // It can be turned off again, and stays as it is when perspective ends.
        onNodeWithContentDescription("Drag corners").performClick().assertIsOff()
        onNodeWithContentDescription("Perspective").performClick()
        onNodeWithContentDescription("Drag corners").assertIsOff()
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
    fun `a single crop shows its result, and the image can be cropped again`() {
        for ((width, height) in listOf(440 to 900, 1100 to 760)) test(width, height) { controller ->
            val editor = edit(controller, page("single$width.png"))
            drag(editor, Offset(300f, 0f), Offset(300f, 117f))
            onNode(hasText("Crop") and hasClickAction()).performClick()
            waitUntil(timeoutMillis = 20_000) { controller.screen is Screen.Finished }
            waitUntil(timeoutMillis = 20_000) { onAllNodes(hasContentDescription("Cropped image 1")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("1 image cropped").assertIsDisplayed()
            // The preview has the shape of the result.
            val shown = onNodeWithContentDescription("Cropped image 1").fetchSemanticsNode().size
            assertTrue(abs(shown.width / shown.height.toFloat() - 600f / 880) < 0.01f, "$shown")
            assertTrue(shown.height > 200, "$shown")
            picture("result-$width")

            onNodeWithText("Crop this image again").performClick()
            waitUntil(timeoutMillis = 20_000) { controller.screen is Screen.Editing }
            assertEquals(CropRect(0, 120, 600, 1000), assertIs<Screen.Editing>(controller.screen).editor.state.crop)
            onNode(hasText("Crop") and hasClickAction()).performClick()
            waitUntil(timeoutMillis = 20_000) { controller.screen is Screen.Finished }
            waitForIdle()
            assertEquals(2, results.list()!!.count { it.startsWith("single$width") })
            onNodeWithText("Delete result and start over").performClick()
            waitUntil(timeoutMillis = 20_000) { controller.screen is Screen.Editing }
            assertEquals(1, results.list()!!.count { it.startsWith("single$width") })
            runOnUiThread { controller.export() }
            waitUntil(timeoutMillis = 20_000) { controller.screen is Screen.Finished }
            onNodeWithText("Done").performClick()
            waitForIdle()
            assertEquals(Screen.Start, controller.screen)
        }
    }

    @Test
    fun `the tilt slider slides in and out`() = test(440, 900) { controller ->
        val editor = edit(controller, page("a.png"))
        val upright = canvas().fetchSemanticsNode().size.height
        val scale = editor.viewport.scale
        fun toggle() = onNodeWithContentDescription("Perspective").performClick()
        mainClock.autoAdvance = false
        toggle()
        val heights = (1..40).map {
            mainClock.advanceTimeBy(16)
            if (it == 8) System.getProperty("magcrop.pictures")?.let { target -> ImageIO.write(captureToImage().toAwtImage(), "png", File(target, "slider.png")) }
            canvas().fetchSemanticsNode().size.height
        }
        assertTrue(heights.distinct().size > 5, "The canvas jumps: $heights")
        // Changing the mind at any moment is fine.
        for (wait in listOf(10, 30, 50, 90, 130, 170, 210, 20, 70, 110)) {
            toggle()
            mainClock.advanceTimeBy(wait.toLong())
        }
        mainClock.autoAdvance = true
        waitForIdle()
        assertTrue(editor.state.quad != null)
        val free = canvas().fetchSemanticsNode().size.height
        assertTrue(free < upright - 20, "$free is not less than $upright")
        assertTrue(editor.viewport.scale < scale, "The image should fit into the smaller canvas")
        toggle()
        waitForIdle()
        assertEquals(upright, canvas().fetchSemanticsNode().size.height)
        assertEquals(scale, editor.viewport.scale, 0.001f)
    }

    @Test
    fun `nothing changes abruptly`() = test(440, 1200) { controller ->
        /** Does something and looks at the first moments afterwards. */
        fun moves(name: String, action: () -> Unit) {
            waitForIdle()
            mainClock.autoAdvance = false
            action()
            val frames = List(5) {
                mainClock.advanceTimeBy(32)
                captureToImage().toAwtImage()
            }
            mainClock.autoAdvance = true
            waitForIdle()
            val last = captureToImage().toAwtImage()
            System.getProperty("magcrop.pictures")?.let { target ->
                (frames + last).forEachIndexed { i, frame -> ImageIO.write(frame, "png", File(target, "moves-$name-$i.png")) }
            }
            val looks = (frames + last).map { it.getRGB(0, 0, it.width, it.height, null, 0, it.width).contentHashCode() }
            assertTrue(looks.distinct().size > 2, "No animation: $name")
        }
        moves("settings") { controller.showSettings() }
        moves("dark") { controller.settings.theme = ThemeMode.DARK }
        moves("hint") { controller.settings.snap = SnapLevel.OFF }
        moves("folder") { controller.settings.folder = Folder("a", "A folder") }
        moves("start") { controller.back() }
        controller.settings.folder = null
        controller.settings.snap = SnapLevel.SOFT
        val editor = edit(controller, page("a.png"), page("b.png"))
        moves("tap") { tap(editor, Offset(300f, 500f)) }
        assertEquals(CropRect(0, 120, 600, 910), editor.state.crop)
        moves("undo") { editor.state.undo() }
        moves("corners") { controller.settings.corners = true }
        moves("perspective") { editor.state.setFree(true) }
        moves("upright") { editor.state.setFree(false) }
        moves("loupe") {
            canvas().performMouseInput {
                moveTo(editor.viewport.toScreen(Point(300f, 0f)))
                press()
                repeat(8) { moveBy(Offset(0f, 8f)) }
            }
        }
        moves("release") { canvas().performMouseInput { release() } }
    }

    @Test
    fun `the mouse wheel zooms for finer dragging`() = test { controller ->
        val editor = edit(controller, page("a.png"))
        runOnUiThread { controller.settings.snap = SnapLevel.OFF }
        val scale = editor.viewport.scale
        drag(editor, Offset(300f, 0f), Offset(300f, 300f))
        val whole = editor.state.crop.top
        runOnUiThread { editor.state.undo() }
        canvas().performMouseInput {
            moveTo(center.copy(y = 32 * density))
            repeat(4) { scroll(-1f) }
        }
        // The same hand movement now covers less of the image.
        drag(editor, Offset(300f, 0f), Offset(300f, 300f), scale = scale)
        assertEquals(300, whole, "without zoom")
        assertTrue(editor.state.crop.top in 100..200, "zoomed: ${editor.state.crop.top}")
        picture("zoomed")
    }

    @Test
    fun `the view follows the crop until the user chooses another one`() = test { controller ->
        val editor = edit(controller, page("a.png"))
        val view = editor.viewport
        runOnUiThread { controller.settings.snap = SnapLevel.OFF }
        fun DesktopComposeUiTest.isCentered(): Boolean {
            val canvas = canvas().fetchSemanticsNode().size
            val crop = editor.state.crop
            val center = view.toScreen(Point((crop.left + crop.right) / 2f, (crop.top + crop.bottom) / 2f))
            return abs(center.x - canvas.width / 2f) < canvas.width * 0.1f && abs(center.y - canvas.height / 2f) < canvas.height * 0.1f
        }
        val whole = view.scale to view.offset
        // A small change moves nothing.
        drag(editor, Offset(300f, 0f), Offset(300f, 20f))
        assertEquals(whole, view.scale to view.offset)
        drag(editor, Offset(300f, 20f), Offset(300f, 500f), release = false)
        assertEquals(whole, view.scale to view.offset, "The image must not move under the finger")
        canvas().performMouseInput { release() }
        waitForIdle()
        assertTrue(view.scale > whole.first * 1.3f && isCentered(), "${view.scale} after ${whole.first}")
        picture("followed")
        runOnUiThread { repeat(2) { editor.state.undo() } }
        waitForIdle()
        assertEquals(whole, view.scale to view.offset, "back to the whole image")
        // From now on the user decides.
        canvas().performMouseInput {
            moveTo(center)
            scroll(-1f)
        }
        waitForIdle()
        val chosen = view.scale to view.offset
        drag(editor, Offset(0f, 500f), Offset(200f, 500f))
        assertEquals(chosen, view.scale to view.offset)
        // Zooming out to the whole image hands it back, with the next change.
        canvas().performMouseInput {
            moveTo(center)
            scroll(3f)
        }
        waitForIdle()
        assertTrue(view.scale <= whole.first)
        runOnUiThread { editor.state.apply(CropRect(100, 200, 300, 500)) }
        waitForIdle()
        assertTrue(view.scale > whole.first * 1.5f && isCentered())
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
        waitUntil(timeoutMillis = 10_000) { preferences.holds("OFF FINGER true SYSTEM SYSTEM MEDIUM HALF") }
    }

    @Test
    fun `settings are read at the start and damaged ones are ignored`() {
        preferences.write("SOFT nonsense true")
        test { controller ->
            waitUntil(timeoutMillis = 10_000) { controller.settings.snap == SnapLevel.SOFT }
            assertEquals(LoupeMode.MIDDLE, controller.settings.loupe)
            assertTrue(controller.settings.corners)
            assertEquals(LineShare.HALF, controller.settings.lineShare, "missing in files of older versions")
        }
    }

    @Test
    fun `everything on the settings screen is remembered`() {
        test { controller ->
            onNodeWithContentDescription("Settings").performClick()
            for (name in listOf("Dark", "Strong", "Less", "Finger", "Large", "Drag corners")) onNode(hasText(name) and hasClickAction()).performScrollTo().performClick()
            onNodeWithContentDescription("Green").performScrollTo().performClick()
            waitUntil(timeoutMillis = 10_000) { preferences.holds("STRONG FINGER true DARK GREEN LARGE MOST") }
            onNodeWithText("Stops only at detected edges").assertExists()
            onNodeWithText("Web version, updates itself").assertExists()
        }
        test { controller ->
            assertEquals(ThemeMode.DARK, controller.settings.theme)
            assertEquals(Accent.GREEN, controller.settings.accent)
            assertEquals(LoupeSize.LARGE, controller.settings.loupeSize)
        }
    }

    @Test
    fun `the folder for results can be changed`() {
        val chosen = File(folder, "100% my crops").apply { mkdir() }
        test { controller ->
            runOnUiThread {
                controller.showSettings()
                controller.settings.folder = Folder(chosen.path, chosen.path)
            }
            onNodeWithText(chosen.path).performScrollTo().assertIsDisplayed()
            picture("folder")
            waitUntil(timeoutMillis = 10_000) { try { preferences.read().orEmpty().split(' ').size == 9 } catch (_: IOException) { false } }
        }
        test { controller ->
            assertEquals(Folder(chosen.path, chosen.path), controller.settings.folder)
            edit(controller, page("a.png"))
            runOnUiThread { controller.export() }
            waitUntil(timeoutMillis = 20_000) { controller.screen is Screen.Finished }
            onNodeWithText("Saved in ${chosen.path}").assertIsDisplayed()
            assertEquals(listOf("a_crop.png"), chosen.list()?.toList())

            runOnUiThread { controller.cropAgain() }
            waitUntil(timeoutMillis = 20_000) { controller.screen is Screen.Editing }
            chosen.deleteRecursively()
            runOnUiThread { controller.export() }
            waitUntil(timeoutMillis = 20_000) { controller.notice != null }
            onNodeWithText("Can't save to the chosen folder. Choose it again in the settings.").assertIsDisplayed()

            runOnUiThread {
                controller.leave()
                controller.showSettings()
            }
            onNodeWithText("Default").performScrollTo().performClick()
            onNodeWithText("Pictures/MagCrop").assertIsDisplayed()
            assertNull(controller.settings.folder)
        }
    }

    @Test
    fun `the settings fit on every window`() {
        val updates = updateCheck(FakeUpdater { Release("0.14.1") })
        for ((name, size) in mapOf("phone" to (393 to 1500), "small" to (393 to 760), "narrow" to (320 to 1500), "wide" to (1100 to 760))) test(size.first, size.second, updates) { controller ->
            runOnUiThread { controller.showSettings() }
            picture("settings-$name")
            runOnUiThread {
                controller.settings.theme = ThemeMode.DARK
                controller.settings.accent = Accent.ORANGE
            }
            picture("settings-$name-dark")
            runOnUiThread {
                controller.settings.theme = ThemeMode.LIGHT
                controller.settings.accent = Accent.SYSTEM
            }
            onNodeWithText("GitHub").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun `the loupe can show where the boundary is`() {
        // The dark bar ends in a line that is only there on the left side.
        val image = BufferedImage(600, 1000, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = Color(0xF4F4F8)
            fillRect(0, 0, 600, 1000)
            color = Color(0x203040)
            fillRect(0, 0, 200, 120)
            dispose()
        }
        val path = File(folder, "left.png").also { ImageIO.write(image, "png", it) }.path
        test { controller ->
            val editor = edit(controller, path)
            controller.settings.snap = SnapLevel.STRONG
            val snapper = editor.snapper(CropEdge.TOP, controller.settings)
            assertEquals(100, snapper.visibleAt(120, 0 until 600))
            assertEquals(150, snapper.visibleAt(120, 100 until 600))
            assertNull(snapper.visibleAt(500, 0 until 600))
            assertNull(snapper.visibleAt(0, 0 until 600))
            for (mode in LoupeMode.entries) {
                runOnUiThread {
                    controller.settings.loupe = mode
                    controller.settings.loupeSize = LoupeSize.entries[mode.ordinal]
                }
                drag(editor, Offset(450f, 0f), Offset(450f, 117f), release = false)
                assertEquals(120, editor.state.crop.top)
                picture("loupe-$mode")
                canvas().performMouseInput { release() }
                runOnUiThread { editor.state.undo() }
                waitForIdle()
            }
        }
    }

    @Test
    fun `the loupe shows what is cut off even without a boundary`() {
        val image = BufferedImage(600, 1000, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = Color(0xF4F4F8)
            fillRect(0, 0, 600, 1000)
            dispose()
        }
        val path = File(folder, "plain.png").also { ImageIO.write(image, "png", it) }.path
        test { controller ->
            val editor = edit(controller, path)
            controller.settings.snap = SnapLevel.OFF
            drag(editor, Offset(450f, 0f), Offset(450f, 300f), release = false)
            picture("loupe-plain")
            val canvas = canvas().captureToImage().toAwtImage()
            // The loupe is at the top left, as the finger is on the right.
            val center = 12 + ((minOf(canvas.width, canvas.height) * 0.29f).coerceIn(112f, 320f) / 2).toInt()
            fun brightness(y: Int) = Color(canvas.getRGB(center, y)).green
            assertTrue(brightness(center + 20) > 230, "what is kept looks as it is")
            assertTrue(brightness(center - 20) < 150, "what is cut off is darker")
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
