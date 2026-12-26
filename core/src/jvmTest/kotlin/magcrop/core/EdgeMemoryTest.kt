package magcrop.core

import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals

class EdgeMemoryTest {
    private val original = syntheticScreenshot(dark = false, seed = 3).image
    private val reference = EdgeDetector(original.toPixelImage())
    private val full = 0 until original.width

    /** The first and last clear full-width boundaries in the middle of the image. */
    private val rows = reference.candidates(Axis.HORIZONTAL, 300..original.height - 300, full).filter { it.score > 0.5f }.map { it.position }
    private val crop = CropRect(0, rows.first(), original.width, rows.last())
    private val memory = EdgeMemory(reference, crop)

    /** Moves everything below the status bar by [distance] rows. */
    private fun moved(distance: Int) = BufferedImage(original.width, original.height, BufferedImage.TYPE_INT_RGB).also {
        for (y in 0 until it.height) for (x in 0 until it.width) {
            val from = if (y < 100) y else (y - distance).coerceIn(100, it.height - 1)
            it.setRGB(x, y, original.getRGB(x, from))
        }
    }

    @Test
    fun `finds nothing to change in the reference itself`() {
        assertEquals(FoundCrop(crop, emptySet()), memory.find(reference))
    }

    @Test
    fun `follows content that moved up or down`() {
        for (distance in listOf(-60, -7, 12, 70)) {
            val expected = CropRect(0, crop.top + distance, crop.right, crop.bottom + distance)
            assertEquals(FoundCrop(expected, emptySet()), memory.find(EdgeDetector(moved(distance).toPixelImage())), "moved by $distance")
        }
    }

    @Test
    fun `keeps the position and reports edges without a match`() {
        val blank = PixelImage(original.width, original.height, IntArray(original.width * original.height) { 0x808080 })
        assertEquals(FoundCrop(crop, setOf(CropEdge.TOP, CropEdge.BOTTOM)), memory.find(EdgeDetector(blank)))
    }

    @Test
    fun `keeps edges that were placed freely without reporting them`() {
        val empty = (400..2000).first { reference.candidates(Axis.HORIZONTAL, it - 5..it + 5, full).isEmpty() }
        val free = CropRect(0, empty, original.width, original.height)
        assertEquals(FoundCrop(free, emptySet()), EdgeMemory(reference, free).find(EdgeDetector(moved(12).toPixelImage())))
    }
}
