package magcrop.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BatchTest {
    private val phone = ImageSize(1080, 2400)
    private val long = ImageSize(1080, 9000)
    private val landscape = ImageSize(2400, 1080)
    private val sizes = listOf(phone, long, phone, landscape, long)
    private val crop = CropRect(0, 100, 1080, 2200)

    @Test
    fun `images of the same size share exact coordinates and the rest are skipped`() {
        assertEquals(listOf(crop, null, crop, null, null), planBatch(sizes, mapOf(phone to crop)))
        assertEquals(mapOf(long to listOf(1, 4), landscape to listOf(3)), undecidedSizes(sizes, mapOf(phone to crop)))
    }

    @Test
    fun `each size needs only one decision`() {
        val longCrop = CropRect(0, 100, 1080, 8800)
        val crops = mapOf(phone to crop, long to longCrop)
        assertEquals(listOf(crop, longCrop, crop, null, longCrop), planBatch(sizes, crops))
        assertEquals(setOf(landscape), undecidedSizes(sizes, crops).keys)
    }

    @Test
    fun `rejects empty and out of bounds rectangles`() {
        assertFailsWith<IllegalArgumentException> { CropRect(10, 0, 10, 5) }
        assertFailsWith<IllegalArgumentException> { planBatch(listOf(phone), mapOf(phone to CropRect(0, 0, 1081, 10))) }
    }
}
