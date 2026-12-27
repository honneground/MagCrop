package magcrop.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VersionTest {
    @Test
    fun `versions are compared by their numbers`() {
        assertTrue(isNewer("0.15.0", "0.14.1"))
        assertTrue(isNewer("0.14.10", "0.14.9"))
        assertTrue(isNewer("1.0", "0.99.9"))
        assertFalse(isNewer("0.14.1", "0.14.1"))
        assertFalse(isNewer("0.14.0", "0.14.1"))
        assertFalse(isNewer("1.0", "1.0.0"))
    }
}
