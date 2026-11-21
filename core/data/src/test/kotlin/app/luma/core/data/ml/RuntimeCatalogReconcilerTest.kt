package app.luma.core.data.ml

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class RuntimeCatalogReconcilerTest {
    @Test
    fun removingPagesCannotSkipLaterIdsAndRepeatingIsIdempotent() = runTest {
        val runtime = (1L..9L).toMutableSet()
        val allowed = setOf(1L, 3L, 8L)
        val sizes = ArrayList<Int>()
        suspend fun reconcile() =
            RuntimeCatalogReconciler.run(
                page = { after, size -> runtime.filter { it > after }.sorted().take(size) },
                visible = { ids ->
                    sizes += ids.size
                    ids.filterTo(HashSet()) { it in allowed }
                },
                forget = { runtime.removeAll(it.toSet()) },
                pageSize = 2,
            )
        val first = reconcile()
        assertEquals(9, first.checked)
        assertEquals(6, first.forgotten)
        assertTrue(first.complete)
        assertEquals(allowed, runtime)
        assertTrue(sizes.all { it <= 2 })
        assertEquals(0, reconcile().forgotten)
    }

    @Test
    fun unavailableRuntimeCannotClaimACompleteReconciliation() = runTest {
        val result =
            RuntimeCatalogReconciler.run(
                page = { _, _ -> null },
                visible = {
                    fail("no page")
                    emptySet()
                },
                forget = { fail("no page") },
            )
        assertFalse(result.complete)
        assertEquals(0, result.forgotten)
    }

    @Test
    fun removalFailureIsNotAcknowledgedAndCanRetry() = runTest {
        val runtime = mutableSetOf(1L, 2L, 3L)
        var failed = false
        try {
            RuntimeCatalogReconciler.run(
                page = { after, size -> runtime.filter { it > after }.sorted().take(size) },
                visible = { emptySet() },
                forget = { throw IllegalStateException("binder unavailable") },
            )
        } catch (_: IllegalStateException) {
            failed = true
        }
        assertTrue(failed)
        assertEquals(setOf(1L, 2L, 3L), runtime)
        val retried =
            RuntimeCatalogReconciler.run(
                page = { after, size -> runtime.filter { it > after }.sorted().take(size) },
                visible = { emptySet() },
                forget = { runtime.removeAll(it.toSet()) },
            )
        assertEquals(3, retried.forgotten)
        assertTrue(runtime.isEmpty())
    }
}
