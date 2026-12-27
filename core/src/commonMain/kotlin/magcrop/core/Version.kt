package magcrop.core

/** Whether [version] comes after [other]. Both are numbers separated by dots, and missing ones count as zero. */
public fun isNewer(version: String, other: String): Boolean {
    val a = version.numbers()
    val b = other.numbers()
    for (i in 0 until maxOf(a.size, b.size)) {
        val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (difference != 0) return difference > 0
    }
    return false
}

private fun String.numbers() = split('.').map { it.toIntOrNull() ?: 0 }
