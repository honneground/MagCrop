package magcrop.core

import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Random
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/** A boundary at a known position. [span] is how far it actually extends. */
data class TrueEdge(val name: String, val axis: Axis, val position: Int, val span: IntRange)

class Synthetic(val name: String, val image: BufferedImage, val edges: List<TrueEdge>)

/** Draws a 1080x2400 imitation screenshot with a title bar, card, list dividers and a textured photo. */
fun syntheticScreenshot(dark: Boolean, seed: Long): Synthetic {
    val random = Random(seed)
    val w = 1080
    val h = 2400
    val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    val g = image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

    val background = if (dark) Color(0x000000) else Color(0xF2F2F7)
    val surface = if (dark) Color(0x1C1C1E) else Color(0xFFFFFF)
    val divider = if (dark) Color(0x38383A) else Color(0xE5E5EA)
    val text = if (dark) Color(0xEBEBF5) else Color(0x1C1C1E)
    val edges = ArrayList<TrueEdge>()

    g.color = background
    g.fillRect(0, 0, w, h)

    // Title bar
    val bar = 200 + random.nextInt(60)
    g.color = surface
    g.fillRect(0, 0, w, bar)
    edges += TrueEdge("title bar", Axis.HORIZONTAL, bar, 0 until w)
    g.color = text
    g.drawLines(random, 60, bar - 50, 1, 500)

    // Rounded card with text and dividers
    val left = 32 + random.nextInt(30)
    val right = w - 32 - random.nextInt(30)
    val top = bar + 50 + random.nextInt(40)
    val rowHeight = 180 + random.nextInt(40)
    val bottom = top + rowHeight * 4
    g.color = surface
    g.fillRoundRect(left, top, right - left, bottom - top, 48, 48)
    edges += TrueEdge("card left", Axis.VERTICAL, left, top until bottom)
    edges += TrueEdge("card right", Axis.VERTICAL, right, top until bottom)
    edges += TrueEdge("card top", Axis.HORIZONTAL, top, left until right)
    edges += TrueEdge("card bottom", Axis.HORIZONTAL, bottom, left until right)
    for (row in 0 until 4) {
        val y = top + row * rowHeight
        g.color = text
        g.drawLines(random, left + 48, y + 75, 2, right - left - 200)
        if (row > 0) {
            g.color = divider
            g.fillRect(left + 48, y, right - left - 48, 2)
            edges += TrueEdge("divider top", Axis.HORIZONTAL, y, left until right)
            edges += TrueEdge("divider bottom", Axis.HORIZONTAL, y + 2, left until right)
        }
    }

    // Textured photo
    val photoLeft = 90 + random.nextInt(80)
    val photoTop = bottom + 60 + random.nextInt(60)
    val photoWidth = 620 + random.nextInt(200)
    val photoHeight = 640 + random.nextInt(120)
    g.drawPhoto(random, photoLeft, photoTop, photoWidth, photoHeight, image)
    val photoRows = photoTop until photoTop + photoHeight
    val photoColumns = photoLeft until photoLeft + photoWidth
    edges += TrueEdge("photo left", Axis.VERTICAL, photoLeft, photoRows)
    edges += TrueEdge("photo right", Axis.VERTICAL, photoLeft + photoWidth, photoRows)
    edges += TrueEdge("photo top", Axis.HORIZONTAL, photoTop, photoColumns)
    edges += TrueEdge("photo bottom", Axis.HORIZONTAL, photoTop + photoHeight, photoColumns)

    g.dispose()
    return Synthetic("${if (dark) "dark" else "light"}#$seed", image, edges)
}

private fun Graphics2D.drawLines(random: Random, x: Int, y: Int, lines: Int, maxWidth: Int) {
    font = Font(Font.SANS_SERIF, Font.PLAIN, 44)
    repeat(lines) { line ->
        val builder = StringBuilder()
        while (fontMetrics.stringWidth(builder.toString()) < maxWidth - 120) {
            repeat(2 + random.nextInt(7)) { builder.append('a' + random.nextInt(26)) }
            builder.append(' ')
        }
        drawString(builder.toString(), x, y + line * 60)
    }
}

/** Large light and dark areas plus fine noise, close to a real photo. */
private fun Graphics2D.drawPhoto(random: Random, x: Int, y: Int, w: Int, h: Int, image: BufferedImage) {
    val cell = 90
    val grid = Array(h / cell + 3) { Array(w / cell + 3) { FloatArray(3) { 30f + random.nextInt(170) } } }
    for (j in 0 until h) for (i in 0 until w) {
        val gx = i / cell
        val gy = j / cell
        val fx = (i % cell) / cell.toFloat()
        val fy = (j % cell) / cell.toFloat()
        val noise = random.nextGaussian().toFloat() * 8f
        var rgb = 0
        for (c in 0 until 3) {
            val upper = grid[gy][gx][c] * (1 - fx) + grid[gy][gx + 1][c] * fx
            val lower = grid[gy + 1][gx][c] * (1 - fx) + grid[gy + 1][gx + 1][c] * fx
            val value = (upper * (1 - fy) + lower * fy + noise).toInt().coerceIn(0, 255)
            rgb = rgb shl 8 or value
        }
        image.setRGB(x + i, y + j, rgb)
    }
}

fun BufferedImage.toPixelImage(): PixelImage =
    PixelImage(width, height, getRGB(0, 0, width, height, null, 0, width))

fun BufferedImage.jpeg(quality: Float): BufferedImage {
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    val bytes = ByteArrayOutputStream()
    ImageIO.createImageOutputStream(bytes).use { output ->
        writer.output = output
        val param = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = quality
        }
        writer.write(null, IIOImage(this, null, null), param)
    }
    writer.dispose()
    return ImageIO.read(ByteArrayInputStream(bytes.toByteArray()))
}

/** Imitates chat apps, which downscale before compressing. */
fun BufferedImage.scaled(factor: Double): BufferedImage {
    val target = BufferedImage((width * factor).toInt(), (height * factor).toInt(), BufferedImage.TYPE_INT_RGB)
    val g = target.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    g.drawImage(this, 0, 0, target.width, target.height, null)
    g.dispose()
    return target
}
