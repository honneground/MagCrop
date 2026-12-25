package magcrop.core

import kotlin.test.Test
import kotlin.test.assertEquals

class EdgeSnapperTest {
    private val span = 0 until 200

    /** Boundaries at x=300 and x=330. */
    private val detector = EdgeDetector(
        PixelImage(600, 200, IntArray(600 * 200) { if (it % 600 in 300 until 330) 0x202020 else 0xFFFFFF }),
    )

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
        assertEquals(330, snapper.drag(314f, 1f, span).position)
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
