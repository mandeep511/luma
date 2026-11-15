package app.luma.core.data.ml

import app.luma.core.data.TestCatalog
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.search.SearchEngine
import app.luma.core.data.util.Clock
import app.luma.core.ml.space.FileSpaceJournal
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchUnavailable
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.core.preferences.SourceSettingsStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A damaged publication record must fail **closed**: semantic ranking refuses, lexical search keeps
 * working, and nothing adopts a default identity that could mix two spaces. The record is written
 * atomically, so this only happens through tampering or disk damage — which is exactly when a silent
 * default would be most expensive.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpaceJournalFailClosedTest {
    private val context: android.content.Context
        get() = RuntimeEnvironment.getApplication()

    private lateinit var catalog: TestCatalog
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before
    fun setUp() {
        journalDir().deleteRecursively()
        catalog = TestCatalog()
    }

    @After
    fun tearDown() {
        journalDir().deleteRecursively()
        catalog.close()
        scope.cancel()
    }

    @Test
    fun aTruncatedRecordRefusesSemanticsButKeepsLexical() = runBlocking {
        val full =
            "v=1\nactive=prod|cpu|e301f74d|prep-v2-txt128-img70|256\nstate=Active\n" +
                "target=-\nmigration=-\ncompleted=0\ntotal=0\n"
        assertRefused(full.take(full.length - 12))
    }

    @Test
    fun anEmptyRecordIsDamageAndRefusesSemantics() = runBlocking { assertRefused("") }

    @Test
    fun aRecordWithAnUnknownVersionRefusesSemantics() = runBlocking {
        assertRefused(
            "v=9\nactive=prod|cpu|e301f74d|prep-v2-txt128-img70|256\nstate=Active\n" +
                "target=-\nmigration=-\ncompleted=0\ntotal=0\n"
        )
    }

    @Test
    fun aMissingRecordKeepsTheLegacyActiveSpace() = runBlocking {
        catalog.seed(2)
        val gateway = gateway()
        // No file at all: a fresh install, not damage. The legacy CPU id is the active corpus.
        val space = gateway.semanticSpace()
        assertEquals(SemanticSpaceState.Active, space.state)
        assertEquals("no record means legacy (unqualified) store id", null, space.storeId)
    }

    private suspend fun assertRefused(journalText: String) {
        catalog.seed(2)
        val file = journalDir().apply { mkdirs() }.resolve(FileSpaceJournal.NAME)
        file.writeText(journalText)
        val gateway = gateway()
        assertEquals(
            "a damaged record must not decode to an active identity",
            SemanticSpaceState.Rebuilding,
            gateway.semanticSpace().state,
        )

        val index =
            FlatVectorIndex(
                catalog.db,
                Clock { TestCatalog.NOW },
                scope,
                Dispatchers.IO,
                Dispatchers.Default,
            )
        val engine = SearchEngine(catalog.db, index, gateway, scope, Dispatchers.IO)
        val plan = engine.plan(SearchQuery(text = "IMG_1"))
        val (hits, reason) = engine.semanticHits(plan, coarse = false)
        assertTrue("nothing may be ranked from a damaged record", hits.isEmpty())
        assertEquals(SearchUnavailable.Rebuilding, reason)
        assertTrue(
            "lexical/OCR/file-name search never depended on the record",
            engine.textHits(plan).isNotEmpty(),
        )
    }

    private fun journalDir(): File = File(context.noBackupFilesDir, FileSpaceJournal.DIRECTORY)

    private fun gateway(): TestGateway {
        val ml = FakeMl()
        val store: SettingsStore =
            SourceSettingsStore(
                InMemorySettingsSource(
                    mapOf(
                        SettingKeys.AiUnderstandEnabled.id to "false",
                        SettingKeys.AiFaces.id to "false",
                        SettingKeys.AiReadText.id to "false",
                    )
                ),
                scope,
            )
        return TestGateway(
            ml,
            ml,
            context,
            catalog.db.mediaDao(),
            catalog.db.searchDao(),
            CatalogAssetRefResolver(catalog.db.mediaDao()),
            store,
            scope,
            packPresent = true,
        )
    }
}
