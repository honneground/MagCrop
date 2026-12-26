package magcrop.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EdgeSnapperTest {
    private val span = 0 until 200

    /** Boundaries at x=300 and x=330. */
    private val detector = EdgeDetector(
        PixelImage(600, 200, IntArray(600 * 200) { if (it % 600 in 300 until 330) 0x202020 else 0xFFFFFF }),
    )

    /** A white area from 200 to 400 whose sides end inside pixels 199 and 400, with a thin line at 500. */
    private val smooth = EdgeDetector(
        PixelImage(600, 100, IntArray(60_000) { i ->
            when (i % 600) {
                199, 400 -> 0x808080
                in 200..399 -> 0xFFFFFF
                500 -> 0x808080
                else -> 0x101010
            }
        }),
    )

    @Test
    fun `half-covered pixels stay outside the crop`() {
        fun release(edge: CropEdge, at: Float) = EdgeSnapper(smooth, edge.axis, 600, keepsAfter = edge.keepsAfter).drag(at, 1f, 0..99).position
        assertEquals(200, release(CropEdge.LEFT, 196f))
        assertEquals(400, release(CropEdge.RIGHT, 404f))
        // Keeping the dark side instead moves the edge to the other side of the mixed pixel.
        assertEquals(199, release(CropEdge.RIGHT, 203f))
        assertEquals(401, release(CropEdge.LEFT, 397f))
        // A thin line is not a mix, so both of its sides can be reached.
        assertEquals(500, release(CropEdge.LEFT, 498f))
        assertEquals(501, release(CropEdge.LEFT, 503f))
    }

    @Test
    fun `an edge beside a half-covered pixel can leave it`() {
        val snapper = EdgeSnapper(smooth, Axis.VERTICAL, 600, start = 200, keepsAfter = true)
        assertEquals(204, snapper.drag(204f, 1f, 0..99).position)
        assertEquals(230, snapper.drag(230f, 1f, 0..99).position)
        assertEquals(200, snapper.drag(203f, 1f, 0..99).position)
    }

    private fun snapper() = EdgeSnapper(detector, Axis.VERTICAL, 600)

    @Test
    fun `speeds up towards a boundary, rests there and signals once`() {
        val snapper = snapper()
        assertEquals(DragResult(290, snapped = false, justSnapped = false), snapper.drag(290f, 1f, span))
        assertEquals(DragResult(295, snapped = false, justSnapped = false), snapper.drag(293f, 1f, span))
        assertEquals(DragResult(300, snapped = true, justSnapped = true), snapper.drag(296.5f, 1f, span))
        assertEquals(DragResult(300, snapped = true, justSnapped = false), snapper.drag(303f, 1f, span))
    }

    @Test
    fun `follows the finger wherever no boundary is close`() {
        val snapper = snapper()
        for (raw in listOf(20..290, 310..320, 340..580).flatten()) {
            assertEquals(DragResult(raw, snapped = false, justSnapped = false), snapper.drag(raw.toFloat(), 1f, span))
        }
    }

    @Test
    fun `never jumps and reaches every position`() {
        val snapper = snapper()
        val positions = (1000..1400).map { snapper.drag(it / 4f, 1f, span).position }
        for ((a, b) in positions.zipWithNext()) assertTrue(b - a in 0..1, "from $a to $b")
        assertEquals((250..350).toSet(), positions.toSet())
    }

    @Test
    fun `a trembling finger does not signal again`() {
        val snapper = snapper()
        assertEquals(1, List(20) { snapper.drag(if (it % 2 == 0) 296.2f else 295.6f, 1f, span) }.count { it.justSnapped })
    }

    @Test
    fun `an edge placed next to a boundary starts without a jump`() {
        for (start in 292..308) {
            val snapper = EdgeSnapper(detector, Axis.VERTICAL, 600, start)
            assertEquals(start, snapper.drag(start.toFloat(), 1f, span).position)
        }
    }

    @Test
    fun `reaches every one of several close boundaries at a coarse zoom`() {
        val edges = listOf(300, 304, 316, 340)
        val steps = EdgeDetector(PixelImage(600, 200, IntArray(600 * 200) { i -> if (edges.count { i % 600 >= it } % 2 == 1) 0x202020 else 0xFFFFFF }))
        for (target in edges) for (start in listOf(0, 600)) {
            val snapper = EdgeSnapper(steps, Axis.VERTICAL, 600, start)
            val path = if (start == 0) 0..target else 600 downTo target
            assertEquals(target, path.map { snapper.drag(it.toFloat(), 6f, span) }.last().position)
        }
    }

    @Test
    fun `finds a boundary right next to the original position`() {
        val margin = EdgeDetector(PixelImage(600, 200, IntArray(600 * 200) { if (it % 600 < 13) 0x202020 else 0xFFFFFF }))
        val snapper = EdgeSnapper(margin, Axis.VERTICAL, 600, start = 0)
        assertEquals(13, (1..9).map { snapper.drag(it.toFloat(), 3f, span) }.last().position)
    }

    @Test
    fun `short lines attract only when the crop is about as short`() {
        val icon = EdgeDetector(PixelImage(600, 1000, IntArray(600 * 1000) { if (it % 600 >= 300 && it / 600 in 100 until 170) 0x202020 else 0xFFFFFF }))
        val whole = 0 until 1000
        assertEquals(298, EdgeSnapper(icon, Axis.VERTICAL, 600).drag(298f, 1f, whole).position)
        // With the frame around it, the same line covers the full height.
        assertEquals(300, EdgeSnapper(icon, Axis.VERTICAL, 600).drag(297f, 1f, 100 until 170).position)
    }

    @Test
    fun `zooming in shrinks the snap range`() {
        assertEquals(295, snapper().drag(295f, 0.5f, span).position)
        assertEquals(300, snapper().drag(298.5f, 0.5f, span).position)
    }

    @Test
    fun `stops anywhere inside the image when snapping is off`() {
        val snapper = snapper()
        snapper.drag(300f, 1f, span)
        assertEquals(DragResult(301, snapped = false, justSnapped = false), snapper.drag(301f, 1f, span, level = SnapLevel.OFF))
        assertEquals(0, snapper.drag(-50f, 1f, span, level = SnapLevel.OFF).position)
        assertEquals(600, snapper.drag(900f, 1f, span).position)
    }

    @Test
    fun `strong snapping rests only on boundaries`() {
        val snapper = EdgeSnapper(detector, Axis.VERTICAL, 600, start = 0)
        val positions = (0..2400).map { snapper.drag(it / 4f, 1f, span, SnapLevel.STRONG) }
        assertTrue(positions.all { it.snapped })
        // Every boundary in order, each signalled once, and changing over halfway between them.
        assertEquals(listOf(0, 300, 330, 600), positions.map { it.position }.distinct())
        assertEquals(listOf(300, 330, 600), positions.filter { it.justSnapped }.map { it.position })
        assertEquals(150, positions.indexOfFirst { it.position == 300 } / 4)
    }

    @Test
    fun `strong snapping does not flicker halfway and respects the opposite edge`() {
        val snapper = EdgeSnapper(detector, Axis.VERTICAL, 600)
        snapper.drag(310f, 1f, span, SnapLevel.STRONG)
        assertEquals(List(10) { 300 }, List(10) { snapper.drag(if (it % 2 == 0) 315.2f else 314.8f, 1f, span, SnapLevel.STRONG).position })
        assertEquals(330, snapper.drag(316f, 1f, span, SnapLevel.STRONG).position)
        assertEquals(300, snapper.drag(500f, 1f, span, SnapLevel.STRONG, limits = 0 until 320).position)
    }

    @Test
    fun `steps go to the next boundary`() {
        val snapper = EdgeSnapper(detector, Axis.VERTICAL, 600)
        assertEquals(listOf(300, 330, 600, null), listOf(0, 310, 330, 600).map { snapper.next(it, 1, span) })
        assertEquals(listOf(330, 300, 0, null), listOf(600, 330, 300, 0).map { snapper.next(it, -1, span) })
        assertEquals(null, snapper.next(300, 1, span, limits = 0 until 320))
    }

    @Test
    fun `is not held by its original position before leaving it`() {
        val snapper = EdgeSnapper(detector, Axis.VERTICAL, 600, start = 300)
        assertEquals(DragResult(296, snapped = false, justSnapped = false), snapper.drag(296f, 1f, span))
        assertEquals(287, snapper.drag(287f, 1f, span).position)
        // Once it has left, the original position snaps like any other boundary.
        assertEquals(DragResult(300, snapped = true, justSnapped = true), snapper.drag(297f, 1f, span))
    }
}
