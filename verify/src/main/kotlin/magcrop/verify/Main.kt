package magcrop.verify

import magcrop.core.Axis
import magcrop.core.EdgeDetector
import magcrop.core.EdgeSnapper
import magcrop.core.PixelImage
import magcrop.core.SnapLevel
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.system.exitProcess

private const val SNAP_RADIUS = 36f

/** Crop canvas of a 1080x2400 phone at 2.625 pixels per dp, without the margins. The whole image fits inside. */
private const val CANVAS_WIDTH = 870f
private const val CANVAS_HEIGHT = 1095f
private const val DENSITY = 2.625f
private val OFFSETS = listOf(-10, -5, 0, 5, 10)

/** A line of labels.csv: file name,v or h,position[,start,end] */
private data class Label(val file: String, val axis: Axis, val position: Int, val span: IntRange?)

/** Statistics for a set of screenshots with one kind of compression. */
private class Tally(val name: String) {
    var total = 0
    var exact = 0
    var near = 0

    /** Also counts the other side of a pixel that mixes both areas, because the real edge lies inside it. */
    var shared = 0
    val misses = sortedMapOf<String, Int>()

    override fun toString() = "%s: exact %.1f%%, with either side of mixed pixels %.1f%%, within 1 px %.1f%% (%d tries)"
        .format(name, 100.0 * exact / total, 100.0 * shared / total, 100.0 * near / total, total)
}

/** Turns an original into a test image. [scale] applies to its coordinates. */
private class Variant(val name: String, val scale: Double, val transform: (BufferedImage) -> BufferedImage)

private val VARIANTS = listOf(
    Variant("Original PNG", 1.0) { it },
    Variant("Original JPEG", 1.0) { it },
    Variant("JPEG 80", 1.0) { it.jpeg(0.8f) },
    Variant("JPEG 50", 1.0) { it.jpeg(0.5f) },
    Variant("Scaled to 2/3, JPEG 75", 2.0 / 3) { it.scaled(2.0 / 3).jpeg(0.75f) },
)

/**
 * Checks edge detection on real screenshots.
 *
 * Writes a copy of each image with all boundaries marked. Also measures snap errors if there is a labels.csv.
 * Add -v to list every missed boundary.
 */
fun main(args: Array<String>) {
    val verbose = "-v" in args
    val paths = args.filter { it != "-v" }
    val input = File(paths.getOrElse(0) { "samples" })
    val output = File(paths.getOrElse(1) { "build/verify/${input.name}" })
    val files = input.listFiles { f -> f.extension.lowercase() in setOf("png", "jpg", "jpeg") }?.sorted().orEmpty()
    if (files.isEmpty()) {
        println("No images found. Put PNG or JPEG screenshots in ${input.absolutePath}")
        exitProcess(1)
    }
    output.mkdirs()

    val labelFile = File(input, "labels.csv")
    val labels = if (labelFile.exists()) readLabels(labelFile) else emptyList()
    (labels.map { it.file } - files.map { it.name }.toSet()).distinct().forEach { println("Labels refer to a missing image: $it") }

    val tallies = VARIANTS.flatMap { 
        listOf(Tally("${it.name}, frame"), Tally("${it.name}, full"), Tally("${it.name}, frame, dragged"), Tally("${it.name}, full, dragged"), Tally("${it.name}, frame, strong"), Tally("${it.name}, full, strong"))
    }
    val lines = files.parallelStream().map { file -> check(file, labels.filter { it.file == file.name }, output, tallies) }
    lines.toList().forEach(::println)
    for (tally in tallies.filter { it.total > 0 }) {
        println(tally)
        if (verbose) tally.misses.forEach { (miss, count) -> println("    $miss ×$count") }
    }
    println("Annotated images saved in ${output.absolutePath}")
}

private fun check(file: File, labels: List<Label>, output: File, tallies: List<Tally>): String {
    val image = runCatching { ImageIO.read(file) }.getOrNull() ?: return "${file.name}: cannot be read, skipped"
    val count = drawOverlay(image, EdgeDetector(image.toPixels()), File(output, "${file.name}.png"))
    if (labels.isNotEmpty()) VARIANTS.forEachIndexed { i, variant ->
        val isPng = file.extension.equals("png", ignoreCase = true)
        if (variant.name == "Original PNG" && !isPng || variant.name == "Original JPEG" && isPng) return@forEachIndexed
        val pixels = variant.transform(image).toPixels()
        val detector = EdgeDetector(pixels)
        val edges = labels.map { it.scaled(variant.scale) }
        val pixelsPerDp = DENSITY / minOf(CANVAS_WIDTH / pixels.width, CANVAS_HEIGHT / pixels.height)
        for (edge in edges) {
            val length = if (edge.axis == Axis.VERTICAL) pixels.width else pixels.height
            val full = 0 until if (edge.axis == Axis.VERTICAL) pixels.height else pixels.width
            for ((j, span) in listOf(edge.span ?: full, full).withIndex()) {
                measure(detector, edge, edges, length, span, tallies[6 * i + j]) { detector.snap(edge.axis, it, SNAP_RADIUS, span)?.position }
                measure(detector, edge, edges, length, span, tallies[6 * i + j + 2]) { drag(detector, edge, length, it, span, pixelsPerDp, SnapLevel.SOFT) }
                measure(detector, edge, edges, length, span, tallies[6 * i + j + 4]) { drag(detector, edge, length, it, span, pixelsPerDp, SnapLevel.STRONG) }
            }
        }
    }
    return "${file.name}: ${image.width}x${image.height}, $count boundaries found"
}

/** Lets go at several positions near [edge]. If another labelled boundary is closer, that one is correct. */
private fun measure(detector: EdgeDetector, edge: Label, all: List<Label>, length: Int, span: IntRange, tally: Tally, snap: (Float) -> Int?) {
    // Image borders can always be snapped to, so they are correct targets too.
    val neighbours = all.filter { it.axis == edge.axis && it.overlaps(span) }.map { it.position } + 0 + length
    for (offset in OFFSETS) {
        val raw = edge.position + offset
        val distance = neighbours.minOf { abs(it - raw) }
        val snapped = snap(raw.toFloat())
        val error = snapped?.let { s -> neighbours.filter { abs(it - raw) == distance }.minOf { abs(it - s) } }
        val sides = listOf(true, false).map { detector.withoutBlend(edge.axis, edge.position, span, it) }
        val isShared = sides[0] != sides[1] && snapped in sides && abs(edge.position - raw) == distance
        synchronized(tally) {
            tally.total++
            if (error == 0 || isShared) tally.shared++
            if (error == 0) tally.exact++
            if (error != null && error <= 1) tally.near++
            if (error == 0) return@synchronized
            tally.misses.merge("${edge.file} ${edge.axis} ${edge.position}→${snapped ?: "none"}", 1, Int::plus)
        }
    }
}

/** Drags an edge from the nearer image border to [raw], as a finger would with the whole image on screen. */
private fun drag(detector: EdgeDetector, edge: Label, length: Int, raw: Float, span: IntRange, pixelsPerDp: Float, level: SnapLevel): Int {
    val start = if (edge.position > length / 2) length else 0
    val snapper = EdgeSnapper(detector, edge.axis, length, start, keepsAfter = start == 0)
    val steps = maxOf(1, (abs(raw - start) / 12).toInt())
    return (1..steps).map { snapper.drag(start + (raw - start) * it / steps, pixelsPerDp, span, level) }.last().position
}

private fun Label.scaled(factor: Double) = copy(
    position = (position * factor).roundToInt(),
    span = span?.let { (it.first * factor).toInt()..(it.last * factor).toInt() },
)

private fun Label.overlaps(other: IntRange) = span == null || (span.first <= other.last && other.first <= span.last)

private fun BufferedImage.toPixels() = PixelImage(width, height, getRGB(0, 0, width, height, null, 0, width))

private fun BufferedImage.scaled(factor: Double): BufferedImage {
    val target = BufferedImage((width * factor).roundToInt(), (height * factor).roundToInt(), BufferedImage.TYPE_INT_RGB)
    val g = target.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    g.drawImage(this, 0, 0, target.width, target.height, null)
    g.dispose()
    return target
}

private fun BufferedImage.jpeg(quality: Float): BufferedImage {
    val opaque = if (type == BufferedImage.TYPE_INT_RGB) this else scaled(1.0)
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    val bytes = ByteArrayOutputStream()
    ImageIO.createImageOutputStream(bytes).use { stream ->
        writer.output = stream
        val param = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = quality
        }
        writer.write(null, IIOImage(opaque, null, null), param)
    }
    writer.dispose()
    return ImageIO.read(ByteArrayInputStream(bytes.toByteArray()))
}

private fun readLabels(file: File): List<Label> = file.readLines().mapIndexedNotNull { index, line ->
    val cells = line.removePrefix("\uFEFF").split(',').map { it.trim() }
    if (line.isBlank() || line.startsWith("#")) return@mapIndexedNotNull null
    val axis = when (cells.getOrNull(1)?.lowercase()) {
        "v" -> Axis.VERTICAL
        "h" -> Axis.HORIZONTAL
        else -> null
    }
    val numbers = cells.drop(2).map { it.toIntOrNull() }
    require(axis != null && null !in numbers && numbers.size in setOf(1, 3)) { "Malformed line ${index + 1} in labels.csv: $line" }
    Label(cells[0], axis, numbers[0]!!, if (numbers.size == 3) numbers[1]!! until numbers[2]!! else null)
}

/** Red lines are vertical boundaries, blue ones horizontal. More opaque means clearer. */
private fun drawOverlay(image: BufferedImage, detector: EdgeDetector, target: File): Int {
    val canvas = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
    val g = canvas.createGraphics()
    g.drawImage(image, 0, 0, null)
    g.font = Font(Font.SANS_SERIF, Font.BOLD, 22)
    val vertical = detector.candidates(Axis.VERTICAL, 1 until image.width, 0 until image.height)
    val horizontal = detector.candidates(Axis.HORIZONTAL, 1 until image.height, 0 until image.width)
    vertical.forEachIndexed { i, it ->
        g.color = Color(1f, 0f, 0f, 0.35f + 0.65f * it.score.coerceIn(0f, 1f))
        g.fillRect(it.position, 0, 1, image.height)
        g.drawString("${it.position}", it.position + 3, 24 + i % 4 * 24)
    }
    for (it in horizontal) {
        g.color = Color(0f, 0.3f, 1f, 0.35f + 0.65f * it.score.coerceIn(0f, 1f))
        g.fillRect(0, it.position, image.width, 1)
        g.drawString("${it.position}", 4, it.position - 3)
    }
    g.dispose()
    ImageIO.write(canvas, "png", target)
    return vertical.size + horizontal.size
}
