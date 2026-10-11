package app.luma.app.navigation

import app.luma.core.model.MediaId
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class CatalogPhotoPickerBrokerTest {
    @Test
    fun singlePhotoTaskReturnsChosenCatalogIdAndClearsRequest() = runTest {
        val broker = CatalogPhotoPickerBroker()
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val request = requireNotNull(broker.request.value)
        assertFalse(request.multiple)
        assertTrue(broker.complete(request.token, listOf(MediaId(41))))
        assertEquals(listOf(MediaId(41)), caller.await())
        assertNull(broker.request.value)
    }

    @Test
    fun backCancellationReturnsNull() = runTest {
        val broker = CatalogPhotoPickerBroker()
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        assertTrue(broker.cancel(requireNotNull(broker.request.value).token))
        assertNull(caller.await())
        assertNull(broker.request.value)
    }

    @Test
    fun callerCancellationClearsHostAndRejectsStaleCompletion() = runTest {
        val broker = CatalogPhotoPickerBroker()
        val caller = async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos() }
        val token = requireNotNull(broker.request.value).token
        caller.cancel()
        caller.join()
        assertNull(broker.request.value)
        assertFalse(broker.complete(token, listOf(MediaId(41))))
    }

    @Test
    fun oldHostCannotResolveANewerRequest() = runTest {
        val broker = CatalogPhotoPickerBroker()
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
        val broker = CatalogPhotoPickerBroker()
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
        val broker = CatalogPhotoPickerBroker()
        val caller =
            async(start = CoroutineStart.UNDISPATCHED) { broker.pickPhotos(multiple = true) }
        val token = requireNotNull(broker.request.value).token
        assertNull(broker.pickPhotos())
        assertTrue(broker.complete(token, listOf(MediaId(1), MediaId(2), MediaId(1))))
        assertEquals(listOf(MediaId(1), MediaId(2)), caller.await())
    }
}
