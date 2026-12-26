package magcrop.core

import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AreaFinderTest {
    private fun draw(quality: Float? = null, block: Graphics2D.() -> Unit): AreaFinder {
        val image = BufferedImage(1080, 2000, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            color = Color(0xF2F2F7)
            fillRect(0, 0, 1080, 2000)
            block()
            dispose()
        }
        return AreaFinder(EdgeDetector((if (quality == null) image else image.jpeg(quality)).toPixelImage()))
    }

    private fun Graphics2D.fill(rgb: Int, rect: CropRect, round: Int = 0) {
        color = Color(rgb)
        fillRoundRect(rect.left, rect.top, rect.right - rect.left, rect.bottom - rect.top, round, round)
    }

    private fun Graphics2D.text(left: Int, top: Int, lines: Int) {
        color = Color(0x303038)
        font = font.deriveFont(40f)
        repeat(lines) { drawString("Some words in line $it of a card", left, top + it * 60) }
    }

    private val card = CropRect(40, 300, 1040, 1100)
    private val picture = CropRect(80, 340, 1000, 800)

    private fun nested(quality: Float? = null) = draw(quality) {
        fill(0xFFFFFF, card, round = 60)
        fill(0x4070B0, picture)
        text(100, 900, 3)
    }

    @Test
    fun `selects the smallest area around the point`() {
        assertEquals(picture, nested().find(Point(500f, 600f)))
        val caption = CropRect(card.left, picture.bottom, card.right, card.bottom)
        assertEquals(caption, nested().find(Point(500f, 1060f)))
        assertEquals(caption, nested().find(Point(400f, 905f)), "on the text")
        assertEquals(caption, nested(quality = 0.8f).find(Point(900f, 1060f)))
    }

    @Test
    fun `steps outwards from the current area`() {
        assertEquals(card, nested().find(Point(500f, 600f), beyond = picture))
        assertEquals(card, nested().find(Point(500f, 1000f), beyond = CropRect(card.left, picture.bottom, card.right, card.bottom)))
        assertNull(nested().find(Point(500f, 600f), beyond = card))
    }

    @Test
    fun `list rows end at dividers and image borders`() {
        val list = draw {
            for (y in 200..1800 step 200) fill(0xC8C8CC, CropRect(120, y, 1080, y + 2))
            text(150, 510, 1)
        }
        assertEquals(CropRect(0, 402, 1080, 600), list.find(Point(600f, 500f)))
    }

    @Test
    fun `finds nothing on plain or noisy images`() {
        assertNull(draw {}.find(Point(500f, 500f)))
        assertNull(draw { text(100, 400, 12) }.find(Point(500f, 700f)))
        val random = Random(3)
        val noise = PixelImage(400, 400, IntArray(160_000) { random.nextInt(0x1000000) })
        assertNull(AreaFinder(EdgeDetector(noise)).find(Point(200f, 200f)))
        assertNull(nested().find(Point(-5f, 600f)))
    }
}
