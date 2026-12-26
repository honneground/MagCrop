package magcrop.core

import kotlin.test.Test
import kotlin.test.assertEquals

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
        assertEquals(200, snapper.drag(205f, 1f, 0..99).position)
    }

    private fun snapper() = EdgeSnapper(detector, Axis.VERTICAL, 600)

    @Test
    fun `snaps when close and signals only once`() {
        val snapper = snapper()
        assertEquals(DragResult(287, snapped = false, justSnapped = false), snapper.drag(287f, 1f, span))
        assertEquals(DragResult(300, snapped = true, justSnapped = true), snapper.drag(289f, 1f, span))
        assertEquals(DragResult(300, snapped = true, justSnapped = false), snapper.drag(291f, 1f, span))
    }

    @Test
    fun `lets go only beyond the exit distance`() {
        val snapper = snapper()
        snapper.drag(295f, 1f, span)
        assertEquals(300, snapper.drag(283f, 1f, span).position)
        assertEquals(DragResult(281, snapped = false, justSnapped = false), snapper.drag(281f, 1f, span))
        // After letting go, it must come within the enter distance again to snap.
        assertEquals(284, snapper.drag(284f, 1f, span).position)
    }

    @Test
    fun `moves from one boundary to another without flickering`() {
        val snapper = snapper()
        snapper.drag(300f, 1f, span)
        assertEquals(300, snapper.drag(317f, 1f, span).position)
        assertEquals(DragResult(330, snapped = true, justSnapped = true), snapper.drag(319f, 1f, span))
        assertEquals(DragResult(330, snapped = true, justSnapped = false), snapper.drag(315f, 1f, span))
        assertEquals(300, snapper.drag(311f, 1f, span).position)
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
        assertEquals(13, (1..6).map { snapper.drag(it.toFloat(), 3f, span) }.last().position)
    }

    @Test
    fun `short lines pull only from close by`() {
        val icon = EdgeDetector(PixelImage(600, 1000, IntArray(600 * 1000) { if (it % 600 >= 300 && it / 600 in 100 until 170) 0x202020 else 0xFFFFFF }))
        val whole = 0 until 1000
        assertEquals(289, EdgeSnapper(icon, Axis.VERTICAL, 600).drag(289f, 1f, whole).position)
        assertEquals(300, EdgeSnapper(icon, Axis.VERTICAL, 600).drag(298f, 1f, whole).position)
        // With the frame around it, the same line covers the full height and gets more pull.
        assertEquals(300, EdgeSnapper(icon, Axis.VERTICAL, 600).drag(297f, 1f, 100 until 170).position)
    }

    @Test
    fun `zooming in shrinks the snap range`() {
        assertEquals(290, snapper().drag(290f, 0.5f, span).position)
        assertEquals(300, snapper().drag(295f, 0.5f, span).position)
    }

    @Test
    fun `stops anywhere inside the image when snapping is off`() {
        val snapper = snapper()
        snapper.drag(300f, 1f, span)
        assertEquals(DragResult(301, snapped = false, justSnapped = false), snapper.drag(301f, 1f, span, enabled = false))
        assertEquals(0, snapper.drag(-50f, 1f, span, enabled = false).position)
        assertEquals(600, snapper.drag(900f, 1f, span).position)
    }

    @Test
    fun `is not held by its original position before leaving it`() {
        val snapper = EdgeSnapper(detector, Axis.VERTICAL, 600, start = 300)
        assertEquals(DragResult(296, snapped = false, justSnapped = false), snapper.drag(296f, 1f, span))
        assertEquals(287, snapper.drag(287f, 1f, span).position)
        // Once it has left, the original position snaps like any other boundary.
        assertEquals(DragResult(300, snapped = true, justSnapped = true), snapper.drag(292f, 1f, span))
    }
}
