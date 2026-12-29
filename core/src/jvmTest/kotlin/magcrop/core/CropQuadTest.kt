package magcrop.core

import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
                    val snapper = QuadSnapper(EdgeDetector(image), QuadHandle.Corner(corner), quad)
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
        val top = QuadSnapper(EdgeDetector(image), QuadHandle.Side(0), start)
        val result = (1..30).map { top.drag(Point(0f, -145f * it / 30), 4f) }.last()
        assertTrue(result.snapped)
        // Both ends must lie on the upper border of the sheet.
        for (corner in result.quad.corners.take(2)) {
            val expected = 210 - (corner.x - 300) * 50 / 950
            assertTrue(abs(corner.y - expected) < 1.5f, "$corner should be at $expected")
        }
        assertEquals(start.corners.drop(2), result.quad.corners.drop(2))
    }

    /** A board that leans by 6 degrees at the top, with writing on it and something in front of its lower right corner. */
    private val board = quad(300, 150, 1240, 249, 1262, 1010, 300, 1030)
    private fun boardPhoto(): PixelImage {
        val picture = photoOf(board, 7, 120)
        val pixels = picture.argb.copyOf()
        for (y in 880 until 1200) for (x in 1130 until 1420) pixels[y * picture.width + x] = 0x302020 + (x * 7 + y * 13) % 9
        return PixelImage(picture.width, picture.height, pixels)
    }

    private fun Point.distanceToLine(a: Point, b: Point) = abs((b - a) cross (this - a)) / a.distanceTo(b)

    @Test
    fun `strong sides reach every border of a leaning board from an upright crop`() {
        val detector = EdgeDetector(boardPhoto())
        val start = quad(300, 330, 1330, 330, 1330, 980, 300, 980)
        // Where the middle of each side is let go, roughly on the border.
        val goals = listOf(Point(815f, 215f), Point(1240f, 655f), Point(815f, 1040f), Point(290f, 655f))
        for (side in 0..3) {
            val middle = (start.corners[side] + start.corners[(side + 1) % 4]) * 0.5f
            val snapper = QuadSnapper(detector, QuadHandle.Side(side), start)
            val result = (1..30).map { snapper.drag((goals[side] - middle) * (it / 30f), 2f, SnapLevel.STRONG) }.last()
            assertTrue(result.snapped)
            for (corner in listOf(side, (side + 1) % 4)) {
                val distance = result.quad.corners[corner].distanceToLine(board.corners[side], board.corners[(side + 1) % 4])
                assertTrue(distance < 3f, "Side $side ends $distance pixels away from the border")
            }
        }
    }

    @Test
    fun `strong corners and sides never rest where nothing is visible`() {
        val photo = boardPhoto()
        val detector = EdgeDetector(photo)
        val borders = CropRect(0, 0, photo.width, photo.height).toQuad().corners.let { c -> c.indices.map { c[it] to c[(it + 1) % 4] } }
        val start = quad(300, 330, 1330, 330, 1330, 980, 300, 980)
        val visible = borders + detector.lines.map { it.exact.from to it.exact.to } + (0..3).flatMap { detector.boundariesAlong(start, it) }.map { it.from to it.to }
        fun Point.isVisible() = visible.count { (a, b) -> distanceToLine(a, b) < 1.5f } > 0
        for (index in 0..3) {
            val side = QuadSnapper(detector, QuadHandle.Side(index), start)
            val corner = QuadSnapper(detector, QuadHandle.Corner(index), start)
            for (step in -40..40) {
                val shift = Point(step * 7f, step * 5f)
                val moved = side.drag(shift, 2f, SnapLevel.STRONG)
                assertTrue(moved.snapped && listOf(index, (index + 1) % 4).all { moved.quad.corners[it].isVisible() }, "Side $index rests at ${moved.quad}")
                val placed = corner.drag(shift, 2f, SnapLevel.STRONG)
                assertTrue(placed.snapped && placed.quad.corners[index].isVisible(), "Corner $index rests at ${placed.quad.corners[index]}")
            }
        }
    }

    @Test
    fun `strong sides reach a faint border once the crop is about as wide as it`() {
        // A small poster on a white board above a tiled floor. Its lower part is a little lighter than the board, but dark at the right.
        val poster = quad(776, 1064, 1040, 1060, 1034, 1394, 778, 1400)
        val image = BufferedImage(1500, 2000, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            fun fill(color: Int, vararg at: Int) {
                this.color = Color(color, color, color)
                fillPolygon(IntArray(at.size / 2) { at[2 * it] }, IntArray(at.size / 2) { at[2 * it + 1] }, at.size / 2)
            }
            fill(190, 0, 0, 1500, 0, 1500, 2000, 0, 2000)
            for (y in 0 until 900 step 18) fill(60, 0, y, 1500, y, 1500, y + 6, 0, y + 6)
            for (y in 1460 until 2000 step 18) fill(60, 0, y, 1500, y, 1500, y + 6, 0, y + 6)
            fill(120, 776, 1064, 1040, 1060, 1034, 1380, 778, 1380)
            fill(212, 778, 1380, 940, 1376, 940, 1396, 778, 1400)
            fill(90, 940, 1376, 1034, 1374, 1034, 1394, 940, 1396)
            dispose()
        }
        val random = Random(3)
        val photo = image.toPixelImage().let { PixelImage(it.width, it.height, IntArray(it.argb.size) { i -> it.argb[i] + (random.nextInt(9) - 4).let { n -> n * 0x10101 } }) }
        val detector = EdgeDetector(photo)
        val from = Point(907f, 1700f)
        fun release(start: CropQuad) = QuadSnapper(detector, QuadHandle.Side(2), start, grabbed = from).drag(Point(0f, 1397f - from.y), 4f, SnapLevel.STRONG).quad
        val near = release(quad(776, 1064, 1040, 1060, 1040, 1700, 776, 1700))
        for (corner in near.corners.drop(2)) {
            val distance = corner.distanceToLine(poster.corners[2], poster.corners[3])
            assertTrue(distance < 3f, "$corner lies $distance pixels away from the border")
        }
    }

    @Test
    fun `without lines strong sides and corners only reach the image borders`() {
        val detector = EdgeDetector(PixelImage(400, 300, IntArray(400 * 300) { 0x336699 }))
        val start = quad(100, 80, 300, 80, 300, 200, 100, 200)
        val side = QuadSnapper(detector, QuadHandle.Side(0), start).drag(Point(0f, -10f), 2f, SnapLevel.STRONG).quad
        assertEquals(listOf(Point(100f, 0f), Point(300f, 0f)), side.corners.take(2))
        assertEquals(Point(400f, 300f), QuadSnapper(detector, QuadHandle.Corner(2), start).drag(Point(9f, 9f), 2f, SnapLevel.STRONG).quad.corners[2])
    }

    /** The picture of a green board in a dark frame on the wall. The upper part of the board can lie in shadow. */
    private val frame = quad(200, 60, 1340, 170, 1370, 1100, 200, 1130)
    private fun greenBoardPhoto(shadow: Boolean = false): PixelImage {
        val picture = boardPhoto()
        val dark = quad(200, 60, 1340, 170, 1340, 320, 200, 260)
        val pixels = IntArray(picture.argb.size) { index ->
            val point = Point(index % picture.width + 0.5f, index / picture.width + 0.5f)
            val pixel = picture.argb[index]
            val light = if (shadow && dark.contains(point)) 0.5f else 1f
            fun tinted(shift: Int, share: Float) = ((pixel shr shift and 0xFF) * share * light).toInt() shl shift
            when {
                board.contains(point) -> tinted(16, 0.3f) or tinted(8, 0.5f) or tinted(0, 0.28f)
                frame.contains(point) -> tinted(16, 0.5f) or tinted(8, 0.3f) or tinted(0, 0.2f)
                else -> pixel
            }
        }
        return PixelImage(picture.width, picture.height, pixels)
    }

    private fun assertClose(expected: CropQuad, found: CropQuad?, message: String) {
        val distance = found?.corners?.zip(expected.corners)?.maxOf { (a, b) -> a.distanceTo(b) } ?: Float.MAX_VALUE
        assertTrue(distance < 4, "$message: $found should be $expected")
    }

    private val taps = listOf(Point(340f, 190f), Point(1180f, 280f), Point(780f, 600f), Point(345f, 990f), Point(1000f, 960f))

    @Test
    fun `a tap selects a leaning board despite writing on it and something in front of a corner`() {
        for ((name, picture) in listOf("sheet" to boardPhoto(), "board" to greenBoardPhoto())) {
            val finder = QuadFinder(EdgeDetector(picture))
            for (tap in taps) assertClose(board, finder.find(tap), "Tap at $tap on the $name")
        }
    }

    @Test
    fun `a tap ignores the edge of a shadow on the board`() {
        val finder = QuadFinder(EdgeDetector(greenBoardPhoto(shadow = true)))
        for (tap in taps) assertClose(board, finder.find(tap), "Tap at $tap")
    }

    @Test
    fun `tapping again steps outwards to the frame`() {
        val finder = QuadFinder(EdgeDetector(greenBoardPhoto()))
        val inner = finder.find(taps[2])
        assertClose(board, inner, "First tap")
        assertClose(frame, finder.find(taps[2], beyond = inner), "Second tap")
    }

    @Test
    fun `a side beyond the image keeps the board straight`() {
        // A camera with the usual focal length looks at the board from the left and below. Its right side is outside the image.
        fun seen(x: Float, y: Float): Point {
            val (turn, lift) = 0.35 to 0.12
            val depth = -x * sin(turn)
            val up = y * cos(lift) - depth * sin(lift)
            val far = 1400 + y * sin(lift) + depth * cos(lift)
            return Point((800 + 1200 * (x * cos(turn) + 350) / far).toFloat(), (600 + 1200 * up / far).toFloat())
        }
        val whole = CropQuad(listOf(seen(-700f, -350f), seen(900f, -350f), seen(900f, 350f), seen(-700f, 350f)))
        assertTrue(whole.corners[1].x > 1600 && whole.corners[2].x > 1600, "$whole")
        val found = QuadFinder(EdgeDetector(photoOf(whole, 5, 120))).find(Point(700f, 600f))
        assertNotNull(found)
        assertTrue(found.fits(ImageSize(1600, 1200)) && found.corners.any { it.x > 1605 }, "$found")
        // Nothing visible is left out, and the left corners and slanted sides fit.
        listOf(0, 3).forEach { assertTrue(found.corners[it].distanceTo(whole.corners[it]) < 4, "$found should be on $whole") }
        assertTrue(found.corners[1].x >= 1599 && found.corners[2].x >= 1599, "$found")
        // The missing side leads the same way as the real one at that place.
        val at = (0..1000).map { seen(-700f + 1.6f * it, 0f) to seen(-700f + 1.6f * it, 100f) }
            .minBy { (a, b) -> abs((b - a) cross (found.corners[1] - a)) / a.distanceTo(b) }
        val real = at.second - at.first
        val side = found.corners[2] - found.corners[1]
        val angle = Math.toDegrees(kotlin.math.asin((abs(real cross side) / (hypot(real.x, real.y) * hypot(side.x, side.y))).toDouble()))
        assertTrue(angle < 1, "The side is off by $angle degrees")
    }

    @Test
    fun `corners beyond the image can be dragged and turned but not everywhere`() {
        val size = ImageSize(400, 300)
        val detector = EdgeDetector(PixelImage(400, 300, IntArray(400 * 300) { 0x336699 }))
        val start = quad(100, 80, 430, 70, 440, 220, 100, 200)
        assertTrue(start.fits(size))
        assertFalse(quad(100, 80, 530, 70, 440, 220, 100, 200).fits(size))
        fun drag(corner: Int, x: Float, y: Float) = QuadSnapper(detector, QuadHandle.Corner(corner), start).drag(Point(x, y), 2f, SnapLevel.OFF).quad
        assertEquals(Point(450f, 75f), drag(1, 20f, 5f).corners[1])
        assertEquals(Point(500f, 0f), drag(1, 300f, -300f).corners[1])
        // The crop does not cross the left border yet.
        assertEquals(Point(0f, 90f), drag(0, -300f, 10f).corners[0])
        assertTrue(start.rotated(2f, size).corners.zip(start.corners).all { (a, b) -> a.distanceTo(b) < 10 })
    }

    @Test
    fun `a tap finds nothing without borders or outside the image`() {
        val finder = QuadFinder(EdgeDetector(PixelImage(400, 300, IntArray(400 * 300) { 0x336699 })))
        assertNull(finder.find(Point(200f, 150f)))
        assertNull(finder.find(Point(-1f, 150f)))
    }

    @Test
    fun `without lines nothing snaps and the crop stays inside the image`() {
        val blank = PixelImage(400, 300, IntArray(400 * 300) { 0x336699 })
        val start = CropRect(0, 0, 400, 300).toQuad()
        val corner = QuadSnapper(EdgeDetector(blank), QuadHandle.Corner(2), start)
        assertEquals(QuadDrag(start.withCorner(2, Point(350f, 260f)), snapped = false, justSnapped = false), corner.drag(Point(-50f, -40f), 2f))
        assertEquals(start, corner.drag(Point(80f, 80f), 2f).quad)
        val side = QuadSnapper(EdgeDetector(blank), QuadHandle.Side(1), start.withCorner(1, Point(350f, 0f)))
        assertTrue(side.drag(Point(500f, 0f), 2f).quad.fits(ImageSize(400, 300)))
    }
}
