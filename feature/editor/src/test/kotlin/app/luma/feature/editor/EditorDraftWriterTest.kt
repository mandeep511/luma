package app.luma.feature.editor

import app.luma.core.model.MediaId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditorDraftWriterTest {
    @Test
    fun savingClearsQueuedRecoveryButLaterChangesRemainRecoverable() = runTest {
        val saved = mutableMapOf<MediaId, String>()
        val writer =
            EditorDraftWriter<String>(
                backgroundScope,
                { id, draft -> saved[id] = draft },
                { saved.remove(it) },
                {},
            )
        val session = writer.begin(MediaId(1))
        writer.submit(session, "exported edit")
        writer.clearSaved(session)
        runCurrent()
        assertTrue(saved.isEmpty())
        writer.submit(session, "new edit")
        testScheduler.advanceTimeBy(300)
        runCurrent()
        assertEquals("new edit", saved[MediaId(1)])
    }

    @Test
    fun clearingWaitsForInFlightWriteAndDropsQueuedEdits() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val saved = mutableMapOf<MediaId, String>()
        val writer =
            EditorDraftWriter<String>(
                backgroundScope,
                { id, draft ->
                    entered.complete(Unit)
                    release.await()
                    saved[id] = draft
                },
                { saved.remove(it) },
                {},
            )
        val session = writer.begin(MediaId(1))
        writer.submit(session, "first")
        runCurrent()
        assertTrue(entered.isCompleted)
        writer.submit(session, "queued")
        val cleared = backgroundScope.launch { writer.clear(session) }
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertTrue(cleared.isCompleted)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun oldSessionCannotWriteToTheNextPhoto() = runTest {
        val saved = mutableMapOf<MediaId, String>()
        val writer =
            EditorDraftWriter<String>(backgroundScope, { id, draft -> saved[id] = draft }, {}, {})
        val first = writer.begin(MediaId(1))
        writer.submit(first, "old")
        val second = writer.begin(MediaId(2))
        writer.submit(first, "stale callback")
        writer.submit(second, "new")
        runCurrent()
        assertEquals(mapOf(MediaId(2) to "new"), saved)
    }

    @Test
    fun failedWriteKeepsWriterAvailableForTheNextEdit() = runTest {
        var fail = true
        var failures = 0
        var saved: String? = null
        val writer =
            EditorDraftWriter<String>(
                backgroundScope,
                { _, draft ->
                    if (fail) error("storage unavailable")
                    saved = draft
                },
                {},
                { failures++ },
            )
        val session = writer.begin(MediaId(1))
        writer.submit(session, "first")
        runCurrent()
        fail = false
        writer.submit(session, "second")
        testScheduler.advanceTimeBy(300)
        runCurrent()
        assertEquals(1, failures)
        assertEquals("second", saved)
    }
}
