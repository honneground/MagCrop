package magcrop.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A position in the image. Whole numbers lie between pixels, like crop coordinates. */
public data class Point(val x: Float, val y: Float) {
    public operator fun plus(other: Point): Point = Point(x + other.x, y + other.y)
    public operator fun minus(other: Point): Point = Point(x - other.x, y - other.y)
    public operator fun times(factor: Float): Point = Point(x * factor, y * factor)
    public fun distanceTo(other: Point): Float = hypot(x - other.x, y - other.y)
    internal infix fun dot(other: Point) = x * other.x + y * other.y
    internal infix fun cross(other: Point) = x * other.y - y * other.x
}

/**
 * A crop with four free corners, for tilted or skewed content. The result is straightened into a rectangle.
 *
 * [corners] go clockwise from the top left. Side n runs from corner n to the next one, so side 0 is the top.
 */
public data class CropQuad(val corners: List<Point>) : CropShape {
    init {
        require(corners.size == 4) { "A quad has four corners" }
    }

    /** Corners may lie somewhat outside the image, where the content is cut off. The result repeats the border pixels there. */
    override fun fits(size: ImageSize): Boolean {
        val x = size.width * MAX_OUTSIDE + EPSILON
        val y = size.height * MAX_OUTSIDE + EPSILON
        return corners.all { it.x in -x..size.width + x && it.y in -y..size.height + y }
    }

    /** Where corners may move: inside the image, and beyond those of its borders that the crop already crosses. */
    internal fun room(size: ImageSize): Room {
        val x = size.width * MAX_OUTSIDE
        val y = size.height * MAX_OUTSIDE
        return Room(
            if (corners.any { it.x < -EPSILON }) -x else 0f, if (corners.any { it.y < -EPSILON }) -y else 0f,
            size.width + if (corners.any { it.x > size.width + EPSILON }) x else 0f,
            size.height + if (corners.any { it.y > size.height + EPSILON }) y else 0f,
        )
    }

    internal class Room(private val left: Float, private val top: Float, private val right: Float, private val bottom: Float) {
        fun nearest(point: Point) = Point(point.x.coerceIn(left, right), point.y.coerceIn(top, bottom))
        operator fun contains(quad: CropQuad) = quad.corners.all { it.distanceTo(nearest(it)) <= EPSILON }

        /** The largest factor up to 1 by which [arm] can be multiplied to stay inside from [center]. */
        fun scale(center: Point, arm: Point): Float {
            fun along(position: Float, arm: Float, low: Float, high: Float) =
                if (arm > 0) (high - position) / arm else if (arm < 0) (low - position) / arm else 1f
            return min(along(center.x, arm.x, left, right), along(center.y, arm.y, top, bottom)).coerceIn(0f, 1f)
        }
    }

    /** The longer of each pair of opposite sides, so no detail is lost. */
    override val outputSize: ImageSize
        get() = ImageSize(
            max(1, max(sideLength(0), sideLength(2)).roundToInt()),
            max(1, max(sideLength(1), sideLength(3)).roundToInt()),
        )

    public fun sideLength(side: Int): Float = corners[side].distanceTo(corners[(side + 1) % 4])

    /** Whether the corners still go clockwise around a shape at least [minimum] pixels wide. */
    public fun isUsable(minimum: Float = 8f): Boolean = (0..3).all {
        val before = corners[it] - corners[(it + 3) % 4]
        val after = corners[(it + 1) % 4] - corners[it]
        sideLength(it) >= minimum && before cross after > MIN_CORNER * hypot(before.x, before.y) * hypot(after.x, after.y)
    }

    /** Whether [point] lies inside or at most [margin] pixels outside. */
    public fun contains(point: Point, margin: Float = 0f): Boolean =
        (0..3).all { (corners[(it + 1) % 4] - corners[it]) cross (point - corners[it]) >= -margin * sideLength(it) }

    /** In square pixels. */
    internal val area: Float get() = abs((corners[2] - corners[0]) cross (corners[3] - corners[1])) / 2

    public fun withCorner(index: Int, position: Point): CropQuad = CropQuad(corners.mapIndexed { i, it -> if (i == index) position else it })

    /** How far the content leans, in degrees clockwise. Averages the top and bottom. */
    public val tilt: Float
        get() {
            val direction = (corners[1] - corners[0]) + (corners[2] - corners[3])
            return (atan2(direction.y, direction.x) * 180 / PI).toFloat()
        }

    /** Turns around the centre and shrinks just enough to stay inside the image, or inside the [room] beyond it. */
    public fun rotated(degrees: Float, size: ImageSize): CropQuad {
        val angle = degrees * PI / 180
        val c = cos(angle).toFloat()
        val s = sin(angle).toFloat()
        val center = corners.reduce(Point::plus) * 0.25f
        val arms = corners.map { (it - center).let { d -> Point(d.x * c - d.y * s, d.x * s + d.y * c) } }
        val room = room(size)
        val scale = arms.minOf { room.scale(center, it) }
        return CropQuad(arms.map { room.nearest(center + it * scale) })
    }

    /**
     * The 3x3 matrix, row by row, that maps image positions to positions in a result of [outputSize].
     *
     * Android and Skia both accept this layout.
     */
    public fun toOutput(): FloatArray {
        val (p0, p1, p2, p3) = corners.map { doubleArrayOf(it.x.toDouble(), it.y.toDouble()) }
        // Unit square to quad, after Heckbert.
        val sx = p0[0] - p1[0] + p2[0] - p3[0]
        val sy = p0[1] - p1[1] + p2[1] - p3[1]
        val dx1 = p1[0] - p2[0]
        val dx2 = p3[0] - p2[0]
        val dy1 = p1[1] - p2[1]
        val dy2 = p3[1] - p2[1]
        val base = dx1 * dy2 - dx2 * dy1
        val g = (sx * dy2 - dx2 * sy) / base
        val h = (dx1 * sy - sx * dy1) / base
        val a = p1[0] - p0[0] + g * p1[0]
        val b = p3[0] - p0[0] + h * p3[0]
        val d = p1[1] - p0[1] + g * p1[1]
        val e = p3[1] - p0[1] + h * p3[1]
        val c = p0[0]
        val f = p0[1]
        // Its inverse up to a factor, then scaled to the output size.
        val (width, height) = outputSize
        val m = doubleArrayOf(
            (e - f * h) * width, (c * h - b) * width, (b * f - c * e) * width,
            (f * g - d) * height, (a - c * g) * height, (c * d - a * f) * height,
            d * h - e * g, b * g - a * h, a * e - b * d,
        )
        return FloatArray(9) { (m[it] / m[8]).toFloat() }
    }

    private companion object {
        const val EPSILON = 0.01f

        /** How far corners may lie outside the image, as a share of its width or height. */
        const val MAX_OUTSIDE = 0.25f

        /** Smallest sine of a corner's angle, about 6 degrees away from flat. */
        const val MIN_CORNER = 0.1f
    }
}

public fun CropRect.toQuad(): CropQuad = CropQuad(
    listOf(
        Point(left.toFloat(), top.toFloat()), Point(right.toFloat(), top.toFloat()),
        Point(right.toFloat(), bottom.toFloat()), Point(left.toFloat(), bottom.toFloat()),
    ),
)

/** Where two lines meet, each given by a point and a direction. Null if they are almost parallel. */
internal fun intersection(a: Point, directionA: Point, b: Point, directionB: Point): Point? {
    val cross = directionA cross directionB
    if (abs(cross) < 0.05f * hypot(directionA.x, directionA.y) * hypot(directionB.x, directionB.y)) return null
    return a + directionA * (((b - a) cross directionB) / cross)
}
