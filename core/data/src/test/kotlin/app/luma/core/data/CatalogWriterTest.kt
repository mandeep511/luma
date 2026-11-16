package app.luma.core.data

import androidx.room3.withWriteTransaction
import app.luma.core.database.CatalogWrites
import app.luma.core.database.criticalWrite
import app.luma.core.database.model.KvEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The catalog's writer floor: a write that must land always lands, and a writer that is contended
 * fails visibly instead of hanging (the 16 November silent-stall class).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogWriterTest {
    private val context = RuntimeEnvironment.getApplication()
    private var catalog: TestCatalog? = null
    private var name: String? = null

    private fun open(tag: String): TestCatalog {
        val dbName = "writer-$tag.db"
        context.deleteDatabase(dbName)
        name = dbName
        return TestCatalog(databaseName = dbName).also { catalog = it }
    }

    @After
    fun close() {
        catalog?.close()
        name?.let(context::deleteDatabase)
    }

    private suspend fun write(key: String, value: String) {
        val db = catalog!!.db
        db.criticalWrite { db.searchDao().putKv(KvEntity(key, value)) }
    }

    /**
     * The shape SearchEngine creates: its 2.5 s semantic deadline expires while the index is
     * waiting to persist its sequence watermark behind another writer. The write must still
     * complete, and the next write must find the single writer free.
     */
    @Test
    fun expiredDeadlineNeverAbandonsAWrite() = runBlocking {
        open("deadline")
        val db = catalog!!.db
        val held = CompletableDeferred<Unit>()
        val holder =
            launch(Dispatchers.IO) {
                db.withWriteTransaction {
                    db.searchDao().putKv(KvEntity("holder", "1"))
                    held.await()
                }
            }
        delay(200)
        // The writer is busy; this write's caller gives up at 150 ms, and the holder releases at
        // 600 ms. The write must still reach the database.
        launch(Dispatchers.IO) {
            delay(600)
            held.complete(Unit)
        }
        withTimeoutOrNull(150) { db.criticalWrite { db.searchDao().putKv(KvEntity("seq", "1")) } }
        withTimeout(3_000) { holder.join() }
        assertEquals("the critical write was abandoned with the caller", "1", db.searchDao().kv("seq"))
        withTimeout(1_000) { write("after", "1") }
    }

    /**
     * A transaction abandoned while suspended must not keep the catalog's only writer permit; a
     * second write completes promptly. This is the regression for the whole class, not a Room
     * internal: it fails the moment any real path holds the permit across a suspension.
     */
    @Test
    fun anAbandonedTransactionReleasesTheWriter() = runBlocking {
        open("abandoned")
        val db = catalog!!.db
        val held = CompletableDeferred<Unit>()
        val job =
            launch(Dispatchers.IO) {
                db.withWriteTransaction {
                    db.searchDao().putKv(KvEntity("holding", "1"))
                    held.await()
                }
            }
        delay(200)
        job.cancel()
        delay(200)
        withTimeout(1_000) { write("after", "1") }
    }

    /** Room 3.0.3's default would print and retry forever; the catalog switches it to throw. */
    @Test
    fun writerContentionIsAnErrorNotAStall() = runBlocking {
        open("policy")
        val db = catalog!!.db
        // First write opens the database and creates the pool; the policy is installed on it.
        write("open", "1")
        write("open2", "2")
        val policy = CatalogWrites.onTimeoutOf(db)
        assertNotNull("the connection pool could not be inspected", policy)
        assertEquals("write-timeout policy must throw, not retry", 1, policy)
    }
}
