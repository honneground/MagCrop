package magcrop.core

import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.util.Random
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LeaningBoundaryTest {
    /**
     * A poster that leans a little, on a wall that is green on the right. The lower half of the poster is as bright as
     * the green there, so that only the colour differs.
     */
    private val poster = CropQuad(listOf(Point(300f, 212f), Point(844f, 200f), Point(822f, 890f), Point(313f, 900f)))
    private val photo: PixelImage by lazy {
        val image = BufferedImage(1200, 1200, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            color = Color(196, 204, 216)
            fillRect(0, 0, 1200, 1200)
            color = Color(54, 138, 42)
            fillRect(700, 0, 500, 1200)
            val outline = Path2D.Float().apply {
                poster.corners.forEachIndexed { i, it -> if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
                closePath()
            }
            color = Color(84, 88, 112)
            fill(outline)
            clip = outline
            color = Color(128, 98, 110)
            fillRect(0, 540, 1200, 700)
            color = Color(230, 228, 235)
            for (row in 0..5) fillRect(380, 300 + row * 90, 330, 24)
            dispose()
        }
        val random = Random(4)
        for (y in 0 until 1200) for (x in 0 until 1200) {
            val noise = (random.nextGaussian() * 3).toInt()
            val pixel = image.getRGB(x, y)
            fun channel(shift: Int) = ((pixel shr shift and 0xFF) + noise).coerceIn(0, 255) shl shift
            image.setRGB(x, y, channel(16) or channel(8) or channel(0))
        }
        image.jpeg(0.85f).toPixelImage()
    }
    private val detector by lazy { EdgeDetector(photo) }
    private val around = CropRect(290, 190, 850, 910)

    /** The positions closest to the middle of the poster along each side. */
    private val inside = mapOf(CropEdge.LEFT to 313, CropEdge.TOP to 212, CropEdge.RIGHT to 822, CropEdge.BOTTOM to 890)
    private val middle = mapOf(CropEdge.LEFT to 306f, CropEdge.TOP to 206f, CropEdge.RIGHT to 833f, CropEdge.BOTTOM to 895f)

    @Test
    fun `upright edges rest where nothing beside a leaning poster is kept`() {
        for (edge in CropEdge.entries) for (level in listOf(SnapLevel.SOFT, SnapLevel.STRONG)) {
            val start = around[edge] + if (edge.keepsAfter) -60 else 60
            val snapper = EdgeSnapper(detector, edge.axis, 1200, start, edge.keepsAfter)
            val result = (1..30).map { snapper.drag(start + (middle.getValue(edge) - start) * it / 30, 1f, around.spanAlong(edge), level) }.last()
            assertTrue(result.snapped && result.matches, "$edge $level")
            assertTrue(abs(result.position - inside.getValue(edge)) <= 3, "$edge rests at ${result.position} at the $level level")
        }
    }

    @Test
    fun `a leaning border is one boundary and not many short ones`() {
        for (edge in CropEdge.entries) {
            val magnets = EdgeSnapper(detector, edge.axis, 1200, null, edge.keepsAfter)
                .magnets(middle.getValue(edge), 1f, around.spanAlong(edge), 16f, SnapLevel.STRONG)
            assertEquals(1, magnets.size, "$edge: $magnets")
            assertTrue(magnets.single().line != null, "$edge")
        }
    }

    @Test
    fun `an edge that fits only a short part of the crop does not match`() {
        val step = EdgeDetector(PixelImage(600, 400, IntArray(600 * 400) { if (it % 600 >= 300 && it / 600 < 120) 0x202020 else 0xFFFFFF }))
        fun drag(span: IntRange) = EdgeSnapper(step, Axis.VERTICAL, 600).drag(299f, 1f, span)
        assertEquals(DragResult(300, snapped = true, justSnapped = true, matches = false), drag(0 until 400))
        assertEquals(DragResult(300, snapped = true, justSnapped = true, matches = true), drag(0 until 160))
    }

    @Test
    fun `free sides turn to a border that differs only in color`() {
        for (level in listOf(SnapLevel.SOFT, SnapLevel.STRONG)) for (side in 0..3) {
            val start = around.toQuad()
            val from = (start.corners[side] + start.corners[(side + 1) % 4]) * 0.5f
            val to = (poster.corners[side] + poster.corners[(side + 1) % 4]) * 0.5f
            val snapper = QuadSnapper(detector, QuadHandle.Side(side), start, grabbed = from)
            val quad = (1..20).map { snapper.drag((to - from) * (it / 20f), 1f, level) }.last().quad
            for (corner in listOf(side, (side + 1) % 4)) {
                val (a, b) = poster.corners[side] to poster.corners[(side + 1) % 4]
                val distance = abs((b - a) cross (quad.corners[corner] - a)) / a.distanceTo(b)
                assertTrue(distance < 2.5f, "Side $side ends $distance pixels away at the $level level")
            }
        }
    }

    @Test
    fun `boundaries at the image border are safe`() {
        // A line that leaves the image, next to its border.
        val image = PixelImage(300, 300, IntArray(90_000) { if (it % 300 < 6 - it / 300 / 40) 0x204060 else 0xE0D0C0 })
        for (edge in CropEdge.entries) for (level in listOf(SnapLevel.SOFT, SnapLevel.STRONG)) {
            val snapper = EdgeSnapper(EdgeDetector(image), edge.axis, 300, null, edge.keepsAfter)
            for (raw in -5..305) assertTrue(snapper.drag(raw.toFloat(), 2f, 0 until 300, level).position in 0..300)
        }
    }
}
