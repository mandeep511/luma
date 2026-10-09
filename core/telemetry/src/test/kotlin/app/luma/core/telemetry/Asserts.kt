package app.luma.core.telemetry

import org.junit.Assert

fun assertTrue(cond: Boolean, message: String = "assertion failed") =
    Assert.assertTrue(message, cond)

fun assertFalse(cond: Boolean, message: String = "expected false") =
    Assert.assertFalse(message, cond)

fun <T> assertEquals(expected: T, actual: T, message: String = "") =
    Assert.assertEquals(message, expected, actual)

fun assertEquals(expected: Double, actual: Double, message: String = "") =
    Assert.assertEquals(message, expected, actual, 1e-9)

fun assertEquals(expected: Long, actual: Long, message: String = "") =
    Assert.assertEquals(message, expected, actual)

fun assertEquals(expected: Int, actual: Int, message: String = "") =
    Assert.assertEquals(message, expected.toLong(), actual.toLong())

inline fun <reified T : Throwable> assertFailsWith(block: () -> Unit): T {
    try {
        block()
    } catch (t: Throwable) {
        if (t is T) return t
        throw t
    }
    throw AssertionError("expected ${T::class.java.simpleName}")
}
