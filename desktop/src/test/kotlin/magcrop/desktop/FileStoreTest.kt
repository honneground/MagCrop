package magcrop.desktop

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Random
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.ImageSize
import magcrop.core.Point
import magcrop.core.toQuad
import magcrop.ui.FolderUnavailableException
import magcrop.ui.UnreadableImageException
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

class FileStoreTest {
    private val folder: File = Files.createTempDirectory("magcrop-test").toFile()
    private val results = File(folder, "results")
    private val store = FileStore(results)

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private fun noise(width: Int, height: Int) = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).apply {
        val random = Random(1)
        for (y in 0 until height) for (x in 0 until width) setRGB(x, y, random.nextInt(0x1000000))
    }

    /** Four coloured quarters: red, green, blue and yellow, row by row. */
    private fun quarters(width: Int, height: Int) = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).apply {
        val colors = listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00)
        for (y in 0 until height) for (x in 0 until width) setRGB(x, y, colors[(if (x * 2 < width) 0 else 1) + (if (y * 2 < height) 0 else 2)])
    }

    private fun write(image: BufferedImage, name: String, format: String = "png"): String =
        File(folder, name).also { ImageIO.write(image, format, it) }.path

    private fun BufferedImage.pixels(): IntArray = getRGB(0, 0, width, height, null, 0, width)

    /** Inserts an EXIF block that only holds the orientation. */
    private fun withOrientation(jpeg: ByteArray, orientation: Int): ByteArray {
        val exif = "Exif".toByteArray() + byteArrayOf(0, 0) + "MM".toByteArray() +
            byteArrayOf(0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0, 0, 0, 0, 0)
        val length = exif.size + 2
        return jpeg.copyOf(2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + exif + jpeg.copyOfRange(2, jpeg.size)
    }

    private fun assertColor(expected: Int, actual: Int, message: String) {
        for (shift in listOf(16, 8, 0)) assertTrue(abs((expected shr shift and 0xFF) - (actual shr shift and 0xFF)) < 40, message)
    }

    @Test
    fun `crops keep every pixel, also with free corners`() {
        val source = noise(120, 90)
        val path = write(source, "a.png")
        val crop = CropRect(10, 20, 110, 80)
        val expected = source.getSubimage(10, 20, 100, 60).pixels()
        assertContentEquals(expected, ImageIO.read(File(store.export(path, crop, null).result)).pixels())
        assertContentEquals(expected, ImageIO.read(File(store.export(path, crop.toQuad(), null).result)).pixels())
    }

    @Test
    fun `WebP becomes PNG to stay lossless`() {
        val source = noise(60, 60)
        val png = File(write(source, "a.png")).readBytes()
        val webp = Image.makeFromEncoded(png).encodeToData(EncodedImageFormat.WEBP, 100)!!.bytes
        val path = File(folder, "photo.webp").also { it.writeBytes(webp) }.path
        val result = File(store.export(path, CropRect(5, 5, 45, 45), null).result)
        assertEquals("photo_crop.png", result.name)
        val decoded = ImageIO.read(ByteArrayInputStream(Image.makeFromEncoded(webp).encodeToData(EncodedImageFormat.PNG)!!.bytes))
        assertContentEquals(decoded.getSubimage(5, 5, 40, 40).pixels(), ImageIO.read(result).pixels())
    }

    @Test
    fun `results keep the format, are dated to the crop and never replace a file`() {
        val png = write(noise(40, 40), "photo.png")
        val jpeg = write(noise(40, 40), "photo.jpg", "jpg")
        File(png).setLastModified(1_600_000_000_000)
        val start = System.currentTimeMillis()
        val crop = CropRect(0, 0, 20, 20)
        val files = listOf(png, png, jpeg, jpeg).map { File(store.export(it, crop, null).result) }
        assertEquals(listOf("photo_crop.png", "photo_crop (1).png", "photo_crop.jpg", "photo_crop (1).jpg"), files.map { it.name })
        // Some file systems only keep whole seconds or two.
        for (file in files) assertTrue(file.lastModified() in start - 2_000..System.currentTimeMillis() + 2_000)
        assertEquals(0xFFD8, files[2].readBytes().let { (it[0].toInt() and 0xFF shl 8) or (it[1].toInt() and 0xFF) })
        // No temporary files stay behind.
        assertEquals(files.map { it.name }.toSet(), results.list().orEmpty().toSet())
        assertTrue(File(png).exists())
    }

    @Test
    fun `a chosen folder is used, and never replaced by another one`() {
        val path = write(noise(40, 40), "photo.png")
        val crop = CropRect(0, 0, 20, 20)
        val chosen = File(folder, "my crops").apply { mkdir() }
        val files = List(2) { File(store.export(path, crop, folder = chosen.path).result) }
        assertEquals(listOf("photo_crop.png", "photo_crop (1).png").map { File(chosen, it) }, files)
        assertEquals(2, chosen.list().orEmpty().size)
        chosen.deleteRecursively()
        assertFailsWith<FolderUnavailableException> { store.export(path, crop, folder = chosen.path) }
        assertFalse(chosen.exists() || results.exists())
    }

    @Test
    fun `rotated photos are shown and cropped upright`() {
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(quarters(160, 80), "jpg", it) }.toByteArray()
        // Colours of the upright image, row by row.
        val red = 0xFF0000
        val green = 0x00FF00
        val blue = 0x0000FF
        val yellow = 0xFFFF00
        val expected = mapOf(
            1 to listOf(red, green, blue, yellow), 2 to listOf(green, red, yellow, blue),
            3 to listOf(yellow, blue, green, red), 4 to listOf(blue, yellow, red, green),
            5 to listOf(red, blue, green, yellow), 6 to listOf(blue, red, yellow, green),
            7 to listOf(yellow, green, blue, red), 8 to listOf(green, yellow, red, blue),
        )
        for ((orientation, colors) in expected) {
            val path = File(folder, "o$orientation.jpg").apply { writeBytes(withOrientation(jpeg, orientation)) }.path
            val size = if (orientation < 5) ImageSize(160, 80) else ImageSize(80, 160)
            assertEquals(size, store.readSize(path), "Orientation $orientation")
            assertEquals(size, store.load(path).size)
            val result = ImageIO.read(File(store.export(path, CropRect(0, 0, size.width, size.height), null).result))
            assertEquals(size, ImageSize(result.width, result.height))
            colors.forEachIndexed { i, color ->
                val x = result.width * (if (i % 2 == 0) 1 else 3) / 4
                val y = result.height * (if (i < 2) 1 else 3) / 4
                assertColor(color, result.getRGB(x, y), "Orientation $orientation, quarter $i")
            }
        }
    }

    @Test
    fun `free corners are straightened`() {
        val path = write(quarters(400, 400), "q.png")
        val quad = CropQuad(listOf(Point(100f, 60f), Point(340f, 100f), Point(300f, 340f), Point(60f, 300f)))
        val result = ImageIO.read(File(store.export(path, quad, null).result))
        assertEquals(quad.outputSize, ImageSize(result.width, result.height))
        listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00).forEachIndexed { i, color ->
            val x = if (i % 2 == 0) 8 else result.width - 8
            val y = if (i < 2) 8 else result.height - 8
            assertColor(color, result.getRGB(x, y), "Corner $i")
        }
    }

    @Test
    fun `beyond the image the border pixels are repeated`() {
        val path = write(quarters(400, 400), "beyond.png")
        val quad = CropQuad(listOf(Point(-60f, -40f), Point(460f, -20f), Point(440f, 430f), Point(-50f, 450f)))
        val result = ImageIO.read(File(store.export(path, quad, null).result))
        listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00).forEachIndexed { i, color ->
            val x = if (i % 2 == 0) 0 else result.width - 1
            val y = if (i < 2) 0 else result.height - 1
            assertColor(color, result.getRGB(x, y), "Corner $i")
        }
    }

    @Test
    fun `very long images are shown in tiles`() {
        val image = store.load(write(quarters(60, 9000), "long.png"))
        assertEquals(listOf(0, 4096, 8192), image.tiles.map { it.top })
        assertEquals(9000, image.tiles.sumOf { it.bitmap.height })
    }

    @Test
    fun `unreadable files are reported`() {
        val broken = File(folder, "broken.png").apply { writeText("not an image") }.path
        val missing = File(folder, "missing.png").path
        for (path in listOf(broken, missing)) {
            assertFailsWith<UnreadableImageException> { store.readSize(path) }
            assertFailsWith<UnreadableImageException> { store.load(path) }
            assertFailsWith<UnreadableImageException> { store.export(path, CropRect(0, 0, 1, 1), null) }
            assertNull(store.thumbnail(path))
        }
        assertNotNull(store.thumbnail(write(noise(600, 300), "ok.png")))
        assertTrue(store.delete(missing))
    }
}
