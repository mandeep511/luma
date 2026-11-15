package app.luma.core.ml.scheduler

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [prefetchEach] is the CPU win that hides a decode under the previous item's invoke. These tests
 * pin the three properties that make it safe: ordering, exactly one decode per item, and per-item
 * failure isolation. None of them needs Android.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PrefetchEachTest {
    @Test
    fun decodeOfTheNextItemStartsBeforeTheCurrentItemFinishes() = runTest {
        val events = ArrayList<String>()
        prefetchEach(
            items = listOf("a", "b"),
            decode = { item ->
                events += "decode:$item"
                item
            },
            onItem = { _, item, decoded ->
                events += "item:$item:${decoded.getOrThrow()}"
                if (item == "a") {
                    // Stand in for the invoke's duration: the prefetched decode must run inside it,
                    // not after it.
                    delay(10)
                    assertTrue("decode:b ran during item:a: $events", "decode:b" in events)
                }
            },
        )
        // `item:a` is appended when the invoke starts; `decode:b` lands inside it, before `item:b`
        // begins. One decode per item, and the invokes stay in queue order.
        assertEquals(listOf("decode:a", "item:a:a", "decode:b", "item:b:b"), events)
    }

    @Test
    fun everyItemIsDecodedExactlyOnceAndInOrder() = runTest {
        val decoded = ArrayList<Int>()
        val seen = ArrayList<Int>()
        prefetchEach(
            items = (0 until 50).toList(),
            decode = { i ->
                decoded += i
                i * 2
            },
            onItem = { index, item, result ->
                seen += item
                assertEquals(index, item)
                assertEquals(item * 2, result.getOrThrow())
            },
        )
        assertEquals((0 until 50).toList(), decoded)
        assertEquals((0 until 50).toList(), seen)
    }

    @Test
    fun aDecodeFailureFailsOnlyThatItemAndKeepsTheBatch() = runTest {
        val outcomes = LinkedHashMap<Int, String>()
        prefetchEach(
            items = listOf(1, 2, 3, 4),
            decode = { i -> if (i == 2) error("unreadable") else i },
            onItem = { _, item, result ->
                outcomes[item] =
                    result.fold(onSuccess = { "ok:$it" }, onFailure = { "fail:${it.message}" })
            },
        )
        assertEquals("ok:1", outcomes[1])
        assertEquals("fail:unreadable", outcomes[2])
        assertEquals("ok:3", outcomes[3])
        assertEquals("ok:4", outcomes[4])
    }

    @Test
    fun anEmptyBatchDoesNothing() = runTest {
        prefetchEach<Int, Int>(
            items = emptyList(),
            decode = { throw AssertionError("decode must not run") },
            onItem = { _, _, _ -> throw AssertionError("onItem must not run") },
        )
    }

    @Test
    fun theLastItemDoesNotStartAnExtraDecode() = runTest {
        var decodes = 0
        prefetchEach(
            items = listOf("only"),
            decode = {
                decodes++
                it
            },
            onItem = { _, _, _ -> },
        )
        advanceUntilIdle()
        assertEquals(1, decodes)
        // A dangling async would surface as an uncompleted child and fail runTest; this asserts the
        // scope closes cleanly as well.
        val stillRunning = async { 1 }.await()
        assertEquals(1, stillRunning)
    }
}
