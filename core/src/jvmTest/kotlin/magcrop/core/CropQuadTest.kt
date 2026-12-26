package magcrop.core

import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.util.Random
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CropQuadTest {
    private val photo = ImageSize(1600, 1200)

    private fun quad(vararg xy: Int) = CropQuad(xy.toList().chunked(2) { (x, y) -> Point(x.toFloat(), y.toFloat()) })

    private fun FloatArray.map(p: Point): Point {
        val w = this[6] * p.x + this[7] * p.y + this[8]
        return Point((this[0] * p.x + this[1] * p.y + this[2]) / w, (this[3] * p.x + this[4] * p.y + this[5]) / w)
    }

    @Test
    fun `maps the corners to the corners of the result`() {
        val quad = quad(200, 150, 1300, 80, 1400, 1100, 120, 950)
        val (width, height) = quad.outputSize
        assertEquals(ImageSize(1289, 1025), quad.outputSize)
        val matrix = quad.toOutput()
        val expected = listOf(Point(0f, 0f), Point(width.toFloat(), 0f), Point(width.toFloat(), height.toFloat()), Point(0f, height.toFloat()))
        quad.corners.zip(expected).forEach { (from, to) -> assertTrue(matrix.map(from).distanceTo(to) < 0.05f, "$from became ${matrix.map(from)}") }
    }

    @Test
    fun `a rectangle is only shifted`() {
        val quad = CropRect(30, 40, 230, 140).toQuad()
        assertEquals(ImageSize(200, 100), quad.outputSize)
        listOf(1f, 0f, -30f, 0f, 1f, -40f, 0f, 0f, 1f).zip(quad.toOutput().toList()).forEach { (a, b) -> assertEquals(a, b, 1e-4f) }
        assertEquals(0f, quad.tilt)
    }

    @Test
    fun `rotating keeps the shape and stays inside the image`() {
        val small = CropRect(600, 400, 1000, 700).toQuad().rotated(10f, photo)
        assertEquals(10f, small.tilt, 0.01f)
        assertEquals(ImageSize(400, 300), small.outputSize)
        val full = CropRect(0, 0, 1600, 1200).toQuad().rotated(-15f, photo)
        assertEquals(-15f, full.tilt, 0.05f)
        assertTrue(full.fits(photo))
        assertEquals(1600f / 1200, full.outputSize.width.toFloat() / full.outputSize.height, 0.01f)
    }

    @Test
    fun `recognizes crossed and flat shapes`() {
        assertTrue(quad(0, 0, 100, 10, 90, 100, 5, 80).isUsable())
        assertFalse(quad(100, 0, 0, 0, 90, 100, 5, 80).isUsable())
        assertFalse(quad(0, 0, 100, 0, 200, 1, 0, 100).isUsable())
    }

    /** A sheet with some lines of text on a noisy table, slightly blurred like a photo. */
    private fun photoOf(sheet: CropQuad, seed: Long, contrast: Int): PixelImage {
        val random = Random(seed)
        val image = BufferedImage(photo.width, photo.height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val table = 230 - contrast
        g.color = Color(table, table - 8, table - 20)
        g.fillRect(0, 0, photo.width, photo.height)
        g.color = Color(232, 230, 226)
        g.fill(Path2D.Float().apply {
            sheet.corners.forEachIndexed { i, it -> if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
            closePath()
        })
        g.color = Color(60, 60, 70)
        val (a, b, c, d) = sheet.corners
        for (row in 2..12) {
            val start = a + (d - a) * (row / 14f)
            val end = b + (c - b) * (row / 14f)
            for (word in 1..12) if (random.nextInt(5) > 0) {
                val from = start + (end - start) * (word / 14f)
                val to = start + (end - start) * ((word + 0.7f) / 14f)
                g.stroke = java.awt.BasicStroke(9f)
                g.drawLine(from.x.toInt(), from.y.toInt(), to.x.toInt(), to.y.toInt())
            }
        }
        g.dispose()
        for (y in 0 until image.height) for (x in 0 until image.width) {
            val noise = (random.nextGaussian() * 5).toInt()
            val pixel = image.getRGB(x, y)
            fun channel(shift: Int) = ((pixel shr shift and 0xFF) + noise).coerceIn(0, 255) shl shift
            image.setRGB(x, y, channel(16) or channel(8) or channel(0))
        }
        val kernel = java.awt.image.Kernel(3, 3, FloatArray(9) { 1 / 9f })
        return java.awt.image.ConvolveOp(kernel, java.awt.image.ConvolveOp.EDGE_NO_OP, null).filter(image, null).jpeg(0.8f).toPixelImage()
    }

    @Test
    fun `corners snap to a sheet of paper lying at an angle`() {
        val sheets = listOf(
            quad(300, 210, 1250, 160, 1330, 1010, 230, 960),
            quad(420, 130, 1180, 260, 1050, 1080, 300, 930),
            quad(250, 300, 1400, 330, 1240, 900, 380, 880),
        )
        val pixelsPerDp = 4f
        var hits = 0
        var tries = 0
        val report = StringBuilder()
        sheets.forEachIndexed { n, sheet ->
            for (contrast in listOf(140, 50, 25)) {
                val image = photoOf(sheet, n * 10L + contrast, contrast)
                var quad = CropRect(0, 0, photo.width, photo.height).toQuad()
                for (corner in 0..3) {
                    val snapper = QuadSnapper(image, QuadHandle.Corner(corner), quad)
                    // Lets go near the real corner, as a finger would.
                    val target = sheet.corners[corner] + Point(if (corner % 2 == 0) 18f else -22f, if (corner < 2) -16f else 20f)
                    val shift = target - quad.corners[corner]
                    val result = (1..40).map { snapper.drag(shift * (it / 40f), pixelsPerDp) }.last()
                    val error = result.quad.corners[corner].distanceTo(sheet.corners[corner])
                    tries++
                    if (result.snapped && error <= 1.5f) hits++ else report.append("\n sheet $n contrast $contrast corner $corner: snapped=${result.snapped} error=$error")
                    quad = result.quad
                }
            }
        }
        println("Corners found: $hits of $tries$report")
        assertTrue(hits >= tries * 0.9, "Only $hits of $tries corners were found$report")
    }

    @Test
    fun `sides snap to a tilted line and corners slide along their neighbours`() {
        val sheet = quad(300, 210, 1250, 160, 1330, 1010, 230, 960)
        val image = photoOf(sheet, 5, 100)
        val start = quad(330, 330, 1255, 330, 1310, 850, 250, 850)
        val top = QuadSnapper(image, QuadHandle.Side(0), start)
        val result = (1..30).map { top.drag(Point(0f, -135f * it / 30), 4f) }.last()
        assertTrue(result.snapped)
        // Both ends must lie on the upper border of the sheet.
        for (corner in result.quad.corners.take(2)) {
            val expected = 210 - (corner.x - 300) * 50 / 950
            assertTrue(abs(corner.y - expected) < 1.5f, "$corner should be at $expected")
        }
        assertEquals(start.corners.drop(2), result.quad.corners.drop(2))
    }

    @Test
    fun `without lines nothing snaps and the crop stays inside the image`() {
        val blank = PixelImage(400, 300, IntArray(400 * 300) { 0x336699 })
        val start = CropRect(0, 0, 400, 300).toQuad()
        val corner = QuadSnapper(blank, QuadHandle.Corner(2), start)
        assertEquals(QuadDrag(start.withCorner(2, Point(350f, 260f)), snapped = false, justSnapped = false), corner.drag(Point(-50f, -40f), 2f))
        assertEquals(start, corner.drag(Point(80f, 80f), 2f).quad)
        val side = QuadSnapper(blank, QuadHandle.Side(1), start.withCorner(1, Point(350f, 0f)))
        assertTrue(side.drag(Point(500f, 0f), 2f).quad.fits(ImageSize(400, 300)))
    }
}
