package magcrop.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EdgeDetectorTest {

    private fun image(w: Int, h: Int, color: (Int, Int) -> Int) =
        PixelImage(w, h, IntArray(w * h) { color(it % w, it / w) })

    @Test
    fun `boundary positions work directly as crop coordinates`() {
        val detector = EdgeDetector(image(200, 200) { x, _ -> if (x < 73) 0x000000 else 0xFFFFFF })
        val found = detector.candidates(Axis.VERTICAL, 10..190, 0 until 200)
        assertEquals(listOf(73), found.map { it.position })
    }

    @Test
    fun `snaps to both sides of a one pixel divider`() {
        val detector = EdgeDetector(image(200, 200) { _, y -> if (y == 80) 0xE5E5EA else 0xFFFFFF })
        val found = detector.candidates(Axis.HORIZONTAL, 10..190, 0 until 200)
        assertEquals(listOf(80, 81), found.map { it.position })
    }

    @Test
    fun `snaps to both sides of a faint outline`() {
        val detector = EdgeDetector(
            image(200, 200) { x, _ -> if (x < 80) 0xF2F2F7 else if (x == 80) 0xE5E5EA else 0xFFFFFF },
        )
        val found = detector.candidates(Axis.VERTICAL, 10..190, 0 until 200)
        assertEquals(listOf(80, 81), found.map { it.position })
    }

    @Test
    fun `image borders can always be snapped to`() {
        val detector = EdgeDetector(image(200, 100) { _, _ -> 0x808080 })
        assertEquals(0, detector.snap(Axis.VERTICAL, 9f, 20f, 0 until 100)?.position)
        assertEquals(200, detector.snap(Axis.VERTICAL, 190f, 20f, 0 until 100)?.position)
        assertEquals(100, detector.snap(Axis.HORIZONTAL, 95f, 20f, 0 until 200)?.position)
        assertNull(detector.snap(Axis.VERTICAL, 100f, 20f, 0 until 100))
    }

    @Test
    fun `measures only the part covered by the rectangle`() {
        val detector = EdgeDetector(image(200, 400) { x, y -> if (y < 100 && x >= 60) 0 else 0xFFFFFF })
        assertEquals(60, detector.snap(Axis.VERTICAL, 65f, 20f, 0 until 100)?.position)
        assertNull(detector.snap(Axis.VERTICAL, 65f, 20f, 150 until 400))
    }

    @Test
    fun `tells apart both sides of a three pixel border`() {
        val detector = EdgeDetector(
            image(200, 200) { x, _ -> if (x < 80) 0xC2CBE2 else if (x < 83) 0xE0E0E0 else 0xFFFFFF },
        )
        assertEquals(listOf(80, 83), detector.candidates(Axis.VERTICAL, 10..190, 0 until 200).map { it.position })
    }

    @Test
    fun `gradient shadows do not steal the card edge`() {
        val shadow = intArrayOf(0xF0, 0xEB, 0xE4, 0xDA, 0xCE)
        val detector = EdgeDetector(
            image(200, 200) { x, _ ->
                val level = if (x < 75) 0xF4 else if (x < 80) shadow[x - 75] else 0xFF
                level * 0x010101
            },
        )
        assertEquals(80, detector.snap(Axis.VERTICAL, 70f, 20f, 0 until 200)?.position)
    }

    @Test
    fun `snaps instantly in very long screenshots`() {
        // Change the span every time, so this does not only measure the cache.
        val detector = EdgeDetector(image(1080, 20_000) { x, y -> if (x in 40 until 1040 && y % 900 > 60) 0xFFFFFF else 0xF2F2F7 })
        repeat(20) { detector.snap(Axis.VERTICAL, 50f, 36f, it until 20_000) }
        val times = (1..21).map {
            val start = System.nanoTime()
            assertEquals(40, detector.snap(Axis.VERTICAL, 50f, 36f, 100 + it until 20_000)?.position)
            (System.nanoTime() - start) / 1e6
        }.sorted()
        println("1080x20000 median snap time %.1f ms".format(times[10]))
    }

    @Test
    fun `ranges outside the image are safe`() {
        val detector = EdgeDetector(image(50, 50) { _, _ -> 0 })
        assertEquals(listOf(0, 50), detector.candidates(Axis.VERTICAL, -100..500, -10..900).map { it.position })
        assertTrue(detector.candidates(Axis.VERTICAL, 60..80, 0 until 50).isEmpty())
        assertTrue(EdgeDetector(image(1, 1) { _, _ -> 0 }).candidates(Axis.VERTICAL, 0..1, 0..0).size == 2)
    }

    @Test
    fun `lossless screenshots are at least 95 percent exact`() {
        val result = evaluate("Lossless", 1.0) { it }
        assertTrue(result.exact >= 0.95, "$result")
    }

    @Test
    fun `light compression stays within one pixel`() = assertNear(evaluate("JPEG 80", 1.0) { it.jpeg(0.8f) })

    @Test
    fun `heavy compression stays within one pixel`() = assertNear(evaluate("JPEG 50", 1.0) { it.jpeg(0.5f) })

    @Test
    fun `downscaling with compression stays within one pixel`() =
        assertNear(evaluate("Scaled to 2/3, JPEG 75", 2.0 / 3) { it.scaled(2.0 / 3).jpeg(0.75f) })

    private fun assertNear(result: Accuracy) = assertTrue(result.near >= 0.90, "$result")

    @Test
    fun `rarely snaps in blank areas text or photos`() {
        var total = 0
        var wrong = 0
        for (seed in 1L..12L) for (dark in listOf(false, true)) {
            val sample = syntheticScreenshot(dark, seed)
            val detector = EdgeDetector(sample.image.jpeg(0.8f).toPixelImage())
            for (axis in Axis.entries) {
                val length = if (axis == Axis.VERTICAL) sample.image.width else sample.image.height
                val cross = if (axis == Axis.VERTICAL) sample.image.height else sample.image.width
                val truths = sample.edges.filter { it.axis == axis }.map { it.position }
                // Only use positions without a real boundary nearby.
                for (raw in 60 until length - 60 step 20) {
                    if (truths.any { abs(it - raw) <= 40 }) continue
                    total++
                    if (detector.snap(axis, raw.toFloat(), 36f, 0 until cross) != null) wrong++
                }
            }
        }
        println("False snaps %.1f%% (%d tries)".format(100.0 * wrong / total, total))
        assertTrue(wrong <= total * 0.05, "$wrong / $total")
    }

    @Test
    fun `tells lossless and compressed screenshots apart`() {
        for (dark in listOf(false, true)) {
            val image = syntheticScreenshot(dark, 1).image
            assertEquals(false, looksCompressed(image.toPixelImage()))
            assertEquals(true, looksCompressed(image.jpeg(0.8f).toPixelImage()))
            assertEquals(true, looksCompressed(image.scaled(2.0 / 3).jpeg(0.75f).toPixelImage()))
        }
    }

    private data class Accuracy(val name: String, val exact: Double, val near: Double)

    /**
     * Lets go near every real boundary and checks where the edge snaps to.
     *
     * Uses two spans: exactly this boundary, and the full image as when the user drags the first edge.
     */
    private fun evaluate(name: String, scale: Double, transform: (java.awt.image.BufferedImage) -> java.awt.image.BufferedImage): Accuracy {
        var total = 0
        var exact = 0
        var near = 0
        val misses = sortedMapOf<String, Int>()
        for (seed in 1L..12L) for (dark in listOf(false, true)) {
            val sample = syntheticScreenshot(dark, seed)
            val pixels = transform(sample.image).toPixelImage()
            val detector = EdgeDetector(pixels)
            for (edge in sample.edges) {
                val truth = (edge.position * scale).roundToInt()
                val own = (edge.span.first * scale).toInt()..(edge.span.last * scale).toInt()
                val full = 0 until if (edge.axis == Axis.VERTICAL) pixels.height else pixels.width
                for ((label, span) in listOf("frame" to own, "full" to full)) {
                    // The two sides of a divider are two pixels apart, so approach from outside to tell which one is meant.
                    val offsets = when (edge.name) {
                        "divider top" -> listOf(-10, -5, -2)
                        "divider bottom" -> listOf(2, 5, 10)
                        else -> listOf(-10, -5, 0, 5, 10)
                    }
                    for (offset in offsets) {
                        val snapped = detector.snap(edge.axis, truth + offset.toFloat(), 36f, span)?.position
                        total++
                        if (snapped == truth) exact++
                        if (snapped != null && abs(snapped - truth) <= 1) near++
                        else misses.merge("${sample.name} ${edge.name}/$label $truth→$snapped", 1, Int::plus)
                    }
                }
            }
        }
        println("%s: exact %.1f%%, within 1 px %.1f%% (%d tries), misses %s"
            .format(name, 100.0 * exact / total, 100.0 * near / total, total, misses))
        return Accuracy(name, exact.toDouble() / total, near.toDouble() / total)
    }
}
