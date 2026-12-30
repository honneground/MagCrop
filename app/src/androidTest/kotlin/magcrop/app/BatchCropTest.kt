package magcrop.app

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.MainScope
import magcrop.core.CropEdge
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.ImageSize
import magcrop.core.Point
import magcrop.ui.CropController
import magcrop.ui.Editor
import magcrop.ui.Folder
import magcrop.ui.FolderUnavailableException
import magcrop.ui.Outcome
import magcrop.ui.SavedCrop
import magcrop.ui.Screen
import magcrop.ui.Session
import magcrop.ui.resources.Res
import magcrop.ui.resources.open_failed
import org.junit.After

/** Runs the complete batch flow on a device and deletes all test images afterwards. */
class BatchCropTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val resolver = instrumentation.targetContext.contentResolver
    private val created = ArrayList<Uri>()
    private val settings = File(instrumentation.targetContext.cacheDir, "saved-crops-test.txt")
    private val preferences = File(instrumentation.targetContext.cacheDir, "settings-test.txt")
    private val model = onMain { CropController(GalleryStore(resolver), PrivateFile(settings), PrivateFile(preferences), MainScope()) }

    @After
    fun cleanUp() {
        settings.delete()
        preferences.delete()
        val session = when (val screen = model.screen) {
            is Screen.Finished -> screen.session
            is Screen.Editing -> screen.editor.session
            else -> null
        }
        (session?.results.orEmpty() + created).forEach { resolver.delete(it, null, null) }
    }

    @Test
    fun sameSizeImagesReuseTheExactRectangle() {
        val images = List(4) { image(300, 600, seed = it) }
        open(images)
        crop(30, 100, 270, 500)
        val session = export()

        assertEquals(4, session.savedResults.size)
        images.zip(session.results).forEach { (source, result) ->
            val expected = Bitmap.createBitmap(decode(source), 30, 100, 240, 400)
            assertTrue(expected.sameAs(decode(result)), "The crop of $source does not match the original")
        }
    }

    @Test
    fun otherSizesAreSkippedThenCroppedOnRequest() {
        open(listOf(image(300, 600), image(300, 900), image(300, 600), image(300, 900), image(400, 600)))
        crop(0, 100, 300, 500)
        val session = export()
        assertEquals(listOf(true, false, true, false, false), session.items.map { it.outcome is Outcome.Saved })
        assertEquals(3, session.items.count { it.outcome == Outcome.Skipped })

        onMain { model.continueRest() }
        assertEquals(1, awaitEditor().item.index)
        crop(0, 50, 300, 850)
        export()
        assertEquals(listOf(4), session.openItems.map { it.index })
        assertEquals(listOf(400, 800, 400, 800), session.results.map { decode(it).height })
    }

    @Test
    fun anotherImageCanBecomeTheReference() {
        open(listOf(image(300, 600), image(300, 900), image(300, 600)))
        crop(0, 100, 300, 500)
        select(2)
        assertEquals(CropRect(0, 100, 300, 500), awaitEditor().state.crop, "The same size should keep the rectangle")
        select(1)
        assertEquals(CropRect(0, 0, 300, 900), awaitEditor().state.crop, "Another size should start from the full image")
        crop(0, 200, 300, 800)
        val session = export()
        assertEquals(listOf(400, 600, 400), session.results.map { decode(it).height }, "Both sizes were decided, so both should be cropped")
    }

    @Test
    fun brokenImagesAreListedAndTheRestContinue() {
        val good = List(3) { image(300, 600, seed = it) }
        val vanished = good[1]
        open(listOf(file("not an image".toByteArray()), good[0], vanished, good[2]))
        assertEquals(1, awaitEditor().item.index, "An unreadable first image should fall through to the next one")
        crop(0, 100, 300, 500)
        resolver.delete(vanished, null, null)
        created -= vanished
        val session = export()
        assertEquals(listOf(false, true, false, true), session.items.map { it.outcome is Outcome.Saved })
        listOf(0, 2).forEach { assertEquals(Res.string.open_failed, assertIs<Outcome.Failed>(session.items[it].outcome).reason) }
    }

    @Test
    fun cancellingKeepsFinishedResultsAndCanContinue() {
        open(List(12) { image(1080, 2400, seed = it) })
        crop(0, 100, 1080, 2300)
        onMain { model.export() }
        await("export to start") { (model.screen as? Screen.Exporting)?.let { it.done >= 2 } == true }
        onMain { model.cancelExport() }
        val session = awaitFinished()
        val saved = session.savedResults.size
        assertTrue(saved in 2..11, "$saved images were kept after cancelling")
        assertEquals(12 - saved, session.items.count { it.outcome == null })
        session.results.forEach { assertEquals(2200, decode(it).height) }

        onMain { model.continueRest() }
        assertEquals(CropRect(0, 100, 1080, 2300), awaitEditor().state.crop)
        assertEquals(12, export().savedResults.size)
    }

    @Test
    fun deletingResultsReturnsToTheSameRectangle() {
        open(List(3) { image(300, 600, seed = it) })
        crop(0, 100, 300, 500)
        val results = export().results
        resolver.delete(results[1], null, null) // The user already deleted one in the gallery.
        onMain { model.deleteAndRedo() }
        val editor = awaitEditor()
        assertEquals(CropRect(0, 100, 300, 500), editor.state.crop)
        assertEquals(3, editor.session.openItems.size)
        results.forEach { assertFalse(resolver.exists(it), "$it should have been deleted") }
    }

    @Test
    fun edgesSnapAgainInEveryImageAndUnclearOnesCanBeReviewed() {
        val images = listOf(card(400), card(430), card(null), card(385))
        open(images)
        crop(0, 400, 1080, 1400)
        onMain { awaitEditorNow().session.snapEach = true }
        val session = export()
        val saved = session.items.map { assertIs<Outcome.Saved>(it.outcome) }
        assertEquals(listOf(400, 430, 400, 385), saved.map { assertIs<CropRect>(it.crop).top })
        assertEquals(listOf(1400, 1430, 1400, 1385), saved.map { assertIs<CropRect>(it.crop).bottom })
        assertEquals(listOf(false, false, true, false), saved.map { it.needsReview })
        assertTrue(Bitmap.createBitmap(decode(images[1]), 0, 430, 1080, 1000).sameAs(decode(session.results[1])))

        onMain { model.review(session.items[2]) }
        assertEquals(CropRect(0, 400, 1080, 1400), awaitEditor().state.crop)
        crop(0, 500, 1080, 1200)
        val replaced = export().items[2].outcome
        assertFalse(assertIs<Outcome.Saved>(replaced).needsReview)
        assertEquals(700, decode(replaced.result.toUri()).height)
        assertFalse(resolver.exists(saved[2].result.toUri()), "The replaced result should be deleted")
        assertEquals(4, session.savedResults.size)
    }

    @Test
    fun freeCornersAreStraightenedInEveryImage() {
        // Four coloured quarters on a sheet that leans by about 6 degrees.
        val sheet = CropQuad(listOf(Point(200f, 150f), Point(900f, 220f), Point(840f, 820f), Point(140f, 750f)))
        val images = List(2) { image ->
            val bitmap = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
            val flat = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply {
                setPixels(intArrayOf(Color.RED, Color.GREEN, Color.BLUE, if (image == 0) Color.YELLOW else Color.CYAN), 0, 2, 0, 0, 2, 2)
            }
            val matrix = Matrix().apply {
                setPolyToPoly(floatArrayOf(0f, 0f, 2f, 0f, 2f, 2f, 0f, 2f), 0, sheet.corners.flatMap { listOf(it.x, it.y) }.toFloatArray(), 0, 4)
            }
            Canvas(bitmap).drawBitmap(flat, matrix, null)
            file(ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
        }
        open(images)
        val state = awaitEditor().state
        onMain {
            state.setFree(true)
            state.reshape(sheet)
        }
        val session = export()
        session.results.map(::decode).forEachIndexed { i, result ->
            assertEquals(sheet.outputSize, ImageSize(result.width, result.height))
            val near = 5
            val right = result.width - near
            val bottom = result.height - near
            assertEquals(
                listOf(Color.RED, Color.GREEN, Color.BLUE, if (i == 0) Color.YELLOW else Color.CYAN),
                listOf(near to near, right to near, near to bottom, right to bottom).map { (x, y) -> result.getPixel(x, y) },
            )
        }
    }

    @Test
    fun beyondTheImageTheBorderPixelsAreRepeated() {
        val bitmap = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        for ((i, color) in listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW).withIndex()) {
            for (y in 0 until 200) for (x in 0 until 200) bitmap.setPixel(x + i % 2 * 200, y + i / 2 * 200, color)
        }
        val content = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        open(List(2) { file(content) })
        val state = awaitEditor().state
        onMain {
            state.setFree(true)
            state.reshape(CropQuad(listOf(Point(-60f, -40f), Point(460f, -20f), Point(440f, 430f), Point(-50f, 450f))))
        }
        val results = export().results.map(::decode)
        assertEquals(2, results.size)
        for (result in results) assertEquals(
            listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW),
            listOf(0 to 0, result.width - 1 to 0, 0 to result.height - 1, result.width - 1 to result.height - 1).map { (x, y) -> result.getPixel(x, y) },
        )
    }

    @Test
    fun anUprightFreeCropMatchesTheOriginalPixels() {
        val source = image(300, 600, seed = 4)
        open(listOf(source, image(300, 600)))
        crop(30, 100, 270, 500)
        val state = awaitEditor().state
        onMain { state.setFree(true) }
        assertTrue(Bitmap.createBitmap(decode(source), 30, 100, 240, 400).sameAs(decode(export().results.first())))
    }

    @Test
    fun savedCropsSurviveARestart() {
        val crop = SavedCrop(ImageSize(300, 600), CropRect(0, 40, 300, 560))
        onMain { model.saved.add(crop) }
        await("the file") { PrivateFile(settings).read() == "300 600 0 40 300 560" }
        val restarted = onMain { CropController(GalleryStore(resolver), PrivateFile(settings), PrivateFile(preferences), MainScope()) }
        await("the saved crop") { restarted.saved.forSize(crop.size) == listOf(crop) }
    }

    @Test
    fun resultsAreDatedToTheCropAndCanBePreviewed() {
        // The original is dated to 2020.
        val source = image(300, 600)
        resolver.openFileDescriptor(source, "rw")!!.use {
            ExifInterface(it.fileDescriptor).apply {
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2020:02:03 04:05:06")
                saveAttributes()
            }
        }
        open(listOf(source))
        crop(0, 100, 300, 500)
        val start = System.currentTimeMillis()
        val session = export()
        val result = session.results.single()
        val exif = resolver.openInputStream(result)!!.use { ExifInterface(it) }
        val end = System.currentTimeMillis()
        for (tag in listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED)) {
            val time = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(exif.getAttribute(tag)!!)!!.time
            assertTrue(time in start - 1000..end, "$tag is ${exif.getAttribute(tag)}")
        }
        val taken = resolver.query(result, arrayOf(MediaStore.MediaColumns.DATE_TAKEN), null, null, null)!!.use { it.moveToFirst(); it.getLong(0) }
        assertTrue(taken in start - 1000..end, "The gallery shows $taken")
        val preview = assertNotNull(GalleryStore(resolver).preview(result.toString()))
        assertEquals(300 to 400, preview.width to preview.height)

        onMain { model.back() }
        assertEquals(CropRect(0, 100, 300, 500), awaitEditor().state.crop)
        assertTrue(resolver.exists(result), "The first result should stay")
        created += result
    }

    @Test
    fun manyImagesWithTheSameNameAllGetSaved() {
        open(List(45) { image(100, 200, seed = it, folder = "same$it") })
        crop(0, 50, 100, 150)
        val names = export().results.map { uri ->
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)!!.use { it.moveToFirst(); it.getString(0) }
        }
        assertEquals(listOf("image_crop.png") + (1..44).map { "image_crop ($it).png" }, names)
    }

    /** Chooses the folder "Pictures" in the dialog of the system, as a user would. */
    @Test
    fun resultsGoToTheChosenFolder() {
        val context = instrumentation.targetContext
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        for (label in listOf("Settings", "Choose…")) tap(label)
        // The dialog may still be in the folder from the last time. The top folder itself cannot be used.
        tap("Pictures") { it.find("Use this folder")?.isEnabled == true }
        for (label in listOf("Use this folder", "Allow")) tap(label)
        await("access to the folder") { resolver.persistedUriPermissions.isNotEmpty() }
        val folder = resolver.persistedUriPermissions.single().uri
        assertEquals("Pictures", resolver.folderName(folder))
        await("the settings", onMainThread = false) { instrumentation.uiAutomation.rootInActiveWindow?.find("Pictures") != null }

        val store = GalleryStore(resolver)
        onMain { model.settings.folder = Folder(folder.toString(), "Pictures") }
        val start = System.currentTimeMillis()
        open(List(35) { image(100, 200, seed = it, folder = "same$it") })
        crop(0, 50, 100, 150)
        val results = export().savedResults
        onMain { model.leave() }
        try {
            assertEquals(35, results.size)
            assertEquals("primary:Pictures/image_crop (34).png", DocumentsContract.getDocumentId(results.last().toUri()))
            assertEquals(100 to 100, decode(results.first().toUri()).let { it.width to it.height })
            val exif = resolver.openInputStream(results.first().toUri())!!.use { ExifInterface(it) }
            assertTrue(SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)!!)!!.time >= start - 1000)
            assertNotNull(store.preview(results.first()))
            assertNotNull(store.thumbnail(results.first()))
        } finally {
            for (result in results) assertTrue(store.delete(result))
        }
        assertFalse(resolver.exists(results.first().toUri()))
        assertTrue(store.delete(results.first()), "It is already gone")

        resolver.releasePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val source = image(100, 200).toString()
        assertFailsWith<FolderUnavailableException> { store.export(source, CropRect(0, 0, 50, 50), folder = "content://com.android.externalstorage.documents/tree/primary%3AMusic") }
    }

    /** The built-in search by text does not support Compose, so this looks itself. Taps what has this [label], and scrolls down until it is there, but does nothing if the screen [isDone]. */
    private fun tap(label: String, isDone: (AccessibilityNodeInfo) -> Boolean = { false }) = await("\"$label\" to appear", onMainThread = false) {
        val window = instrumentation.uiAutomation.rootInActiveWindow
        if (window != null && isDone(window)) return@await true
        val found = generateSequence(window?.find(label)) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
        if (found == null) window?.first { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        SystemClock.sleep(300)
        found?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun AccessibilityNodeInfo.find(label: String) = first { it.text?.toString().equals(label, true) || it.contentDescription?.toString().equals(label, true) }

    private fun AccessibilityNodeInfo.first(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        if (matches(this)) this else (0 until childCount).firstNotNullOfOrNull { getChild(it)?.first(matches) }

    @Test
    fun hundredScreenshotsDoNotCrash() {
        open(List(100) { image(1080, 2400, seed = it) })
        crop(0, 100, 1080, 2300)
        val start = SystemClock.elapsedRealtime()
        val session = export()
        Log.i("MagCropTest", "100 images took ${SystemClock.elapsedRealtime() - start} ms")
        assertEquals(100, session.savedResults.size)
    }

    @Test
    fun severalImagesCanBeSharedToTheApp() {
        val images = ArrayList(List(3) { image(300, 600, seed = it) })
        val context = instrumentation.targetContext
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_SEND_MULTIPLE)
                .setType("image/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, images)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val button = "Crop all 3 images"
        await("\"$button\" to appear", onMainThread = false) {
            instrumentation.uiAutomation.rootInActiveWindow?.find(button) != null
        }
    }

    private val Session.results get() = savedResults.map(String::toUri)

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun await(what: String, onMainThread: Boolean = true, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 90_000
        while (!(if (onMainThread) onMain(condition) else condition())) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $what" }
            SystemClock.sleep(10)
        }
    }

    private fun open(images: List<Uri>) {
        onMain { model.open(images.map(Uri::toString)) }
        awaitEditor()
    }

    private fun awaitEditor(): Editor {
        await("image to open") { model.screen is Screen.Editing }
        return onMain { (model.screen as Screen.Editing).editor }
    }

    private fun awaitFinished(): Session {
        await("export to finish") { model.screen is Screen.Finished }
        return onMain { (model.screen as Screen.Finished).session }
    }

    private fun awaitEditorNow() = (model.screen as Screen.Editing).editor

    private fun select(index: Int) {
        val editor = awaitEditor()
        onMain { model.select(editor.session.items[index]) }
    }

    private fun crop(left: Int, top: Int, right: Int, bottom: Int) {
        val state = awaitEditor().state
        onMain {
            state.move(CropEdge.LEFT, left)
            state.move(CropEdge.TOP, top)
            state.move(CropEdge.RIGHT, right)
            state.move(CropEdge.BOTTOM, bottom)
        }
    }

    private fun export(): Session {
        onMain { model.export() }
        return awaitFinished()
    }

    private fun decode(uri: Uri): Bitmap =
        assertNotNull(resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }, "Cannot decode $uri")

    private fun image(width: Int, height: Int, seed: Int = 0, folder: String = "images"): Uri {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint()
        for (y in 0 until height step 40) {
            paint.color = Color.rgb((seed * 37 + y) % 256, (y * 7) % 256, (seed * 11) % 256)
            canvas.drawRect(seed % 20f, y.toFloat(), width * 0.8f, y + 25f, paint)
        }
        return file(ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(), folder)
    }

    /** A white screen with a grey card starting at [top], or none. */
    private fun card(top: Int?): Uri {
        val bitmap = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        if (top != null) canvas.drawRect(0f, top.toFloat(), 1080f, top + 1000f, Paint().apply { color = Color.LTGRAY })
        return file(ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
    }

    private fun file(bytes: ByteArray, folder: String = "images"): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, if (folder == "images") "image${created.size}.png" else "image.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MagCropTest/$folder")
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values)!!.also { created += it }
        resolver.openOutputStream(uri)!!.use { it.write(bytes) }
        return uri
    }
}
