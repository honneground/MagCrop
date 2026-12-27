package magcrop.core

import java.awt.Color
import java.awt.image.BufferedImage
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PictureFinderTest {
    private val sample = syntheticScreenshot(dark = true, seed = 4)
    private val photo = sample.edges.associate { it.name to it.position }.let {
        CropRect(it.getValue("photo left"), it.getValue("photo top"), it.getValue("photo right"), it.getValue("photo bottom"))
    }

    private fun CropRect.isAt(other: CropRect) = CropEdge.entries.all { abs(this[it] - other[it]) <= 1 }

    @Test
    fun `finds a photo but no cards or text`() {
        for (dark in listOf(true, false)) for (seed in 1L..4L) {
            val screen = syntheticScreenshot(dark, seed)
            val at = screen.edges.associate { it.name to it.position }
            val expected = CropRect(at.getValue("photo left"), at.getValue("photo top"), at.getValue("photo right"), at.getValue("photo bottom"))
            for (image in listOf(screen.image, screen.image.jpeg(0.8f))) {
                val found = EdgeDetector(image.toPixelImage()).pictures
                assertTrue(found.size == 1 && found.single().isAt(expected), "$found instead of $expected in ${screen.name}")
            }
        }
    }

    @Test
    fun `a side may fade into the background`() {
        val image = BufferedImage(sample.image.width, sample.image.height, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            drawImage(sample.image, 0, 0, null)
            color = Color.BLACK
            fillRect(photo.right - 60, photo.top + 100, 60, 250)
            dispose()
        }
        val detector = EdgeDetector(image.toPixelImage())
        assertTrue(detector.pictures.single().isAt(photo), "${detector.pictures}")
    }

    @Test
    fun `cards in a grid are not a picture`() {
        val image = BufferedImage(1080, 1600, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = Color.WHITE
            fillRect(0, 0, 1080, 1600)
            for (i in 0 until 8) {
                color = Color.getHSBColor(i / 8f, 0.7f, 0.8f)
                fillRect(40 + i % 2 * 510, 200 + i / 2 * 260, 490, 240)
            }
            dispose()
        }
        assertEquals(emptyList(), EdgeDetector(image.jpeg(0.8f).toPixelImage()).pictures)
    }

    @Test
    fun `edges stop at the borders of a photo but not inside it`() {
        val detector = EdgeDetector(sample.image.toPixelImage())
        for (edge in CropEdge.entries) for (level in listOf(SnapLevel.STRONG, SnapLevel.SOFT)) {
            val length = if (edge.axis == Axis.VERTICAL) sample.image.width else sample.image.height
            val whole = CropRect(0, 0, sample.image.width, sample.image.height)
            val snapper = EdgeSnapper(detector, edge.axis, length)
            assertTrue(snapper.magnets(photo[edge].toFloat(), 3f, whole.spanAlong(edge), level = level).any { it.position == photo[edge] }, "$edge $level")
            val sides = if (edge.axis == Axis.VERTICAL) photo.left to photo.right else photo.top to photo.bottom
            val inside = snapper.magnets((sides.first + sides.second) / 2f, 1f, photo.spanAlong(edge), (sides.second - sides.first) / 2f, level)
            assertEquals(emptyList(), inside.filter { it.position > sides.first && it.position < sides.second })
        }
    }

    @Test
    fun `a line inside a photo attracts once it fills half of the crop`() {
        val image = BufferedImage(sample.image.width, sample.image.height, BufferedImage.TYPE_INT_RGB)
        val x = (photo.left + photo.right) / 2
        val post = photo.top + 200 until photo.top + 440
        image.createGraphics().apply {
            drawImage(sample.image, 0, 0, null)
            color = Color.WHITE
            fillRect(x, post.first, 30, post.last - post.first + 1)
            dispose()
        }
        val snapper = EdgeSnapper(EdgeDetector(image.toPixelImage()), Axis.VERTICAL, image.width)
        for (level in listOf(SnapLevel.STRONG, SnapLevel.SOFT)) {
            fun attracts(span: IntRange) = snapper.magnets(x.toFloat(), 1f, span, level = level).any { it.position == x }
            assertEquals(false, attracts(0 until image.height), "whole image, $level")
            assertEquals(false, attracts(photo.top until photo.bottom), "whole photo, $level")
            assertEquals(true, attracts(post.first - 60..post.last + 60), "around the line, $level")
        }
        val wider = post.first - 200..post.last + 200
        for ((presence, expected) in mapOf(0.25f to true, 0.5f to false, 0.8f to false)) {
            val adjusted = EdgeSnapper(EdgeDetector(image.toPixelImage()), Axis.VERTICAL, image.width, presence = presence)
            assertEquals(expected, adjusted.magnets(x.toFloat(), 1f, wider).any { it.position == x }, "share $presence")
        }
    }

    @Test
    fun `a tap anywhere on a photo selects all of it`() {
        val finder = AreaFinder(EdgeDetector(sample.image.toPixelImage()))
        for (x in 1..9) for (y in 1..9) {
            val point = Point(photo.left + (photo.right - photo.left) * x / 10f, photo.top + (photo.bottom - photo.top) * y / 10f)
            assertEquals(photo, finder.find(point))
        }
    }
}
