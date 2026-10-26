package app.luma.app.navigation

import app.luma.core.data.CatalogPhotoSelectionValidator
import app.luma.core.model.MediaId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class CatalogPhotoPickerBrokerTest {
    private fun broker() = CatalogPhotoPickerBroker(CatalogPhotoSelectionValidator { it })

    @Test
    fun revokedPhotoCancelsTaskWithoutReturningPartialSelection() = runTest {
        val broker =
            CatalogPhotoPickerBroker(
                CatalogPhotoSelectionValidator { ids -> ids.filter { it != MediaId(2) } }
            )
        val caller =
            async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos(multiple = true) }
        assertTrue(
            broker.complete(
                requireNotNull(broker.request.value).token,
                listOf(MediaId(1), MediaId(2)),
            )
        )
        assertNull(caller.await())
        assertNull(broker.request.value)
    }

    @Test
    fun singlePhotoTaskReturnsChosenCatalogIdAndClearsRequest() = runTest {
        val broker = broker()
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val request = requireNotNull(broker.request.value)
        assertFalse(request.multiple)
        assertTrue(broker.complete(request.token, listOf(MediaId(41))))
        assertEquals(listOf(MediaId(41)), caller.await())
        assertNull(broker.request.value)
    }

    @Test
    fun backCancellationReturnsNull() = runTest {
        val broker = broker()
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        assertTrue(broker.cancel(requireNotNull(broker.request.value).token))
        assertNull(caller.await())
        assertNull(broker.request.value)
    }

    @Test
    fun callerCancellationClearsHostAndRejectsStaleCompletion() = runTest {
        val broker = broker()
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val token = requireNotNull(broker.request.value).token
        caller.cancel()
        caller.join()
        assertNull(broker.request.value)
        assertFalse(broker.complete(token, listOf(MediaId(41))))
    }

    @Test
    fun oldHostCannotResolveANewerRequest() = runTest {
        val broker = broker()
        val first = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val firstToken = requireNotNull(broker.request.value).token
        broker.cancel(firstToken)
        first.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val secondToken = requireNotNull(broker.request.value).token
        assertFalse(broker.complete(firstToken, listOf(MediaId(1))))
        assertTrue(broker.complete(secondToken, listOf(MediaId(2))))
        assertEquals(listOf(MediaId(2)), second.await())
    }

    @Test
    fun emptyAndMultipleResultsDoNotResolveSinglePhotoTask() = runTest {
        val broker = broker()
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val token = requireNotNull(broker.request.value).token
        assertFalse(broker.complete(token, emptyList()))
        assertFalse(broker.complete(token, listOf(MediaId(1), MediaId(2))))
        assertFalse(caller.isCompleted)
        broker.cancel(token)
        caller.await()
    }

    @Test
    fun multiplePhotoTaskDeduplicatesExplicitIdsAndRejectsConcurrentTask() = runTest {
        val broker = broker()
        val caller =
            async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos(multiple = true) }
        val token = requireNotNull(broker.request.value).token
        assertNull(broker.pickPhotos())
        assertTrue(broker.complete(token, listOf(MediaId(1), MediaId(2), MediaId(1))))
        assertEquals(listOf(MediaId(1), MediaId(2)), caller.await())
    }

    @Test
    fun staleEmptyAndWrongSingleSelectionsNeverReachValidator() = runTest {
        var validations = 0
        val broker =
            CatalogPhotoPickerBroker(
                CatalogPhotoSelectionValidator {
                    validations++
                    it
                }
            )
        assertFalse(broker.complete(0, listOf(MediaId(1))))
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val token = requireNotNull(broker.request.value).token
        assertFalse(broker.complete(token + 1, listOf(MediaId(1))))
        assertFalse(broker.complete(token, emptyList()))
        assertFalse(broker.complete(token, listOf(MediaId(1), MediaId(2))))
        assertEquals(0, validations)
        assertFalse(caller.isCompleted)
        broker.cancel(token)
        assertNull(caller.await())
    }

    @Test
    fun suspendedOldValidationCannotResolveNewRequestAfterCallerCancellation() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val broker =
            CatalogPhotoPickerBroker(
                CatalogPhotoSelectionValidator {
                    entered.complete(Unit)
                    release.await()
                    it
                }
            )
        val first = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val firstToken = requireNotNull(broker.request.value).token
        val completion = async { broker.complete(firstToken, listOf(MediaId(1))) }
        entered.await()
        first.cancel()
        first.join()
        val second = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val secondToken = requireNotNull(broker.request.value).token
        release.complete(Unit)
        assertFalse(completion.await())
        assertEquals(secondToken, broker.request.value?.token)
        assertFalse(second.isCompleted)
        assertTrue(broker.complete(secondToken, listOf(MediaId(2))))
        assertEquals(listOf(MediaId(2)), second.await())
    }

    @Test
    fun backDuringValidationWinsOverLateValidResult() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val broker =
            CatalogPhotoPickerBroker(
                CatalogPhotoSelectionValidator {
                    entered.complete(Unit)
                    release.await()
                    it
                }
            )
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val token = requireNotNull(broker.request.value).token
        val completion = async { broker.complete(token, listOf(MediaId(1))) }
        entered.await()
        assertTrue(broker.cancel(token))
        release.complete(Unit)
        assertFalse(completion.await())
        assertNull(caller.await())
        assertNull(broker.request.value)
    }

    @Test
    fun malformedValidatorResultsCancelWholeSelection() = runTest {
        val chosen = listOf(MediaId(3), MediaId(1))
        val invalidResults =
            listOf(
                emptyList(),
                listOf(MediaId(3)),
                listOf(MediaId(3), MediaId(99)),
                chosen.reversed(),
                chosen + MediaId(3),
            )
        for (result in invalidResults) {
            val broker = CatalogPhotoPickerBroker(CatalogPhotoSelectionValidator { result })
            val caller =
                async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos(multiple = true) }
            assertTrue(broker.complete(requireNotNull(broker.request.value).token, chosen))
            assertNull(caller.await())
            assertNull(broker.request.value)
        }
    }

    @Test
    fun validationFailureCancelsSelectionAndAllowsNextRequest() = runTest {
        val broker =
            CatalogPhotoPickerBroker(
                CatalogPhotoSelectionValidator {
                    throw IllegalStateException("catalog unavailable")
                }
            )
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        assertTrue(broker.complete(requireNotNull(broker.request.value).token, listOf(MediaId(1))))
        assertNull(caller.await())
        assertNull(broker.request.value)
        val next = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        assertTrue(broker.cancel(requireNotNull(broker.request.value).token))
        assertNull(next.await())
    }

    @Test
    fun cancellingValidationPropagatesAndReleasesPendingCaller() = runTest {
        val entered = CompletableDeferred<Unit>()
        val broker =
            CatalogPhotoPickerBroker(
                CatalogPhotoSelectionValidator {
                    entered.complete(Unit)
                    awaitCancellation()
                }
            )
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val completion = async {
            broker.complete(requireNotNull(broker.request.value).token, listOf(MediaId(1)))
        }
        entered.await()
        completion.cancel()
        try {
            completion.await()
            fail("validation cancellation must propagate")
        } catch (_: CancellationException) {
            // Expected: cancellation is not converted into a successful completion.
        }
        assertNull(caller.await())
        assertNull(broker.request.value)
    }
}
