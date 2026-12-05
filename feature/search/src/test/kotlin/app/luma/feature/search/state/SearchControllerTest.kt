package app.luma.feature.search.state

import androidx.compose.runtime.snapshots.Snapshot
import app.luma.core.model.IndexSpace
import app.luma.core.model.MatchStrength
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.PersonId
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchPhase
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchResult
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchSpaceCoverage
import app.luma.core.model.SearchUnavailable
import app.luma.feature.search.ScriptedRepository
import app.luma.feature.search.controllerScope
import app.luma.feature.search.data.FakeSearchPeopleDirectory
import app.luma.feature.search.data.FakeSearchRepository
import app.luma.feature.search.data.FakeTiming
import app.luma.feature.search.hit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchControllerTest {
    @Test
    fun preparingResidentQuerySurvivesTheInitialUiDeadlineAndPublishesLateHits() = runTest {
        val source = ScriptedRepository(emptyMap())
        val repo =
            object : app.luma.core.data.api.SearchRepository by source {
                override fun observeEncoderReady() = MutableStateFlow(true)

                override fun search(query: SearchQuery) = flow {
                    emit(
                        SearchResult(
                            query,
                            SearchPhase.Refined,
                            emptyList(),
                            source.coverageFlow.value,
                            true,
                            SearchUnavailable.Preparing,
                        )
                    )
                    delay(10_000)
                    emit(
                        SearchResult(
                            query,
                            SearchPhase.Final,
                            listOf(hit(7)),
                            source.coverageFlow.value,
                            false,
                            null,
                        )
                    )
                }
            }
        val c = controller(repo)
        c.start()
        c.onTextChange("shirt")
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(SearchUnavailable.Preparing, c.unavailableNow)
        assertTrue(c.running)
        advanceUntilIdle()
        assertEquals(listOf(7L), c.hits.map { it.mediaId.value })
        assertFalse(c.running)
        assertEquals(SearchMode.Results, c.mode)
    }

    @Test
    fun aSilentSearchStillStopsAtTheShortUiDeadline() = runTest {
        val source = ScriptedRepository(emptyMap())
        val repo =
            object : app.luma.core.data.api.SearchRepository by source {
                override fun search(query: SearchQuery) = flow<SearchResult> { delay(100_000) }
            }
        val c = controller(repo)
        c.start()
        c.onTextChange("shirt")
        advanceTimeBy(5_000)
        runCurrent()
        assertFalse(c.running)
        assertEquals(SearchUnavailable.TimedOut, c.unavailableNow)
    }

    @Test
    fun preparationThatNeverFinishesStillHasAHardRecoveryBound() = runTest {
        val source = ScriptedRepository(emptyMap())
        val repo =
            object : app.luma.core.data.api.SearchRepository by source {
                override fun observeEncoderReady() = MutableStateFlow(false)

                override fun search(query: SearchQuery) = flow {
                    emit(
                        SearchResult(
                            query,
                            SearchPhase.Refined,
                            emptyList(),
                            source.coverageFlow.value,
                            true,
                            SearchUnavailable.Preparing,
                        )
                    )
                    delay(100_000)
                }
            }
        val c = controller(repo)
        c.start()
        c.onTextChange("shirt")
        advanceTimeBy(66_000)
        runCurrent()
        assertFalse(c.running)
        assertEquals(SearchUnavailable.Preparing, c.unavailableNow)
        assertEquals(SearchMode.NotReady, c.mode)
    }

    private fun TestScope.controller(repo: app.luma.core.data.api.SearchRepository) =
        SearchController(
            repo,
            FakeSearchPeopleDirectory(),
            controllerScope(),
            StandardTestDispatcher(testScheduler),
        )

    @Test
    fun changingUnderstandingConsentRefreshesTheCurrentQueryWithoutTyping() = runTest {
        fun coverage(enabled: Boolean, indexed: Int = 80) =
            SearchCoverage(
                100,
                indexed,
                0,
                0,
                spaces =
                    listOf(
                        SearchSpaceCoverage(IndexSpace.Visual, 100, indexed, consented = enabled)
                    ),
            )
        val source = ScriptedRepository(emptyMap(), coverage(false))
        var searches = 0
        val repo =
            object : app.luma.core.data.api.SearchRepository by source {
                override fun search(query: SearchQuery) = flow {
                    searches++
                    val cov = source.coverageFlow.value
                    val enabled = cov.space(IndexSpace.Visual).consented
                    emit(
                        SearchResult(
                            query,
                            SearchPhase.Final,
                            if (enabled) listOf(hit(7)) else emptyList(),
                            cov,
                            true,
                            if (enabled) null else SearchUnavailable.IndexNotStarted,
                        )
                    )
                }
            }
        val c = controller(repo)
        c.start(SearchEntry.Text("shirt"))
        advanceUntilIdle()
        assertTrue(c.hits.isEmpty())
        source.coverageFlow.value = coverage(true)
        advanceUntilIdle()
        assertEquals(listOf(MediaId(7)), c.hits.map { it.mediaId })
        assertEquals("shirt", c.text)
        assertEquals(2, searches)

        // Normal index progress must not restart search and reorder the touched results.
        source.coverageFlow.value = coverage(true, 81)
        advanceUntilIdle()
        assertEquals(2, searches)

        source.coverageFlow.value = coverage(false, 81)
        advanceUntilIdle()
        assertTrue(c.hits.isEmpty())
        assertEquals(SearchUnavailable.IndexNotStarted, c.unavailable)
        assertEquals(3, searches)
    }

    @Test
    fun reconnectingEncoderRetriesAnUnavailableQueryOnce() = runTest {
        for (reason in
            listOf(
                SearchUnavailable.Preparing,
                SearchUnavailable.Restarting,
                SearchUnavailable.ModelMissing,
                SearchUnavailable.RuntimeBusy,
                SearchUnavailable.TimedOut,
            )) {
            val source = ScriptedRepository(emptyMap())
            val ready = MutableStateFlow(false)
            var searches = 0
            val repo =
                object : app.luma.core.data.api.SearchRepository by source {
                    override fun observeEncoderReady() = ready

                    override fun search(query: SearchQuery) = flow {
                        searches++
                        emit(
                            SearchResult(
                                query,
                                SearchPhase.Final,
                                if (ready.value) listOf(hit(7)) else emptyList(),
                                source.coverageFlow.value,
                                false,
                                if (ready.value) null else reason,
                            )
                        )
                    }
                }
            val c = controller(repo)
            c.start(SearchEntry.Text("shirt"))
            advanceUntilIdle()
            ready.value = true
            advanceUntilIdle()
            assertEquals("$reason should recover without another keystroke", 2, searches)
            assertEquals(listOf(MediaId(7)), c.hits.map { it.mediaId })
            ready.value = false
            advanceUntilIdle()
            ready.value = true
            advanceUntilIdle()
            assertEquals("encoder flapping must not loop", 2, searches)
        }
    }

    @Test
    fun firstCommittedVectorsRefreshAQueryThatHadNoIndex() = runTest {
        val source = ScriptedRepository(emptyMap(), SearchCoverage(100, 0, 0, 0))
        var searches = 0
        val repo =
            object : app.luma.core.data.api.SearchRepository by source {
                override fun search(query: SearchQuery) = flow {
                    searches++
                    val coverage = source.coverageFlow.value
                    val hasIndex = coverage.visualIndexed > 0
                    emit(
                        SearchResult(
                            query,
                            SearchPhase.Final,
                            if (hasIndex) listOf(hit(7)) else emptyList(),
                            coverage,
                            true,
                            if (hasIndex) null else SearchUnavailable.IndexNotStarted,
                        )
                    )
                }
            }
        val c = controller(repo)
        c.start(SearchEntry.Text("shirt"))
        advanceUntilIdle()
        assertTrue(c.hits.isEmpty())
        source.coverageFlow.value = SearchCoverage(100, 1, 0, 0)
        advanceUntilIdle()
        assertEquals(listOf(MediaId(7)), c.hits.map { it.mediaId })
        assertEquals(2, searches)
    }

    @Test
    fun readinessArrivingBeforeAnUnavailableFinalStillRefreshesTheQuery() = runTest {
        for (reason in listOf(SearchUnavailable.Restarting, SearchUnavailable.IndexNotStarted)) {
            val source = ScriptedRepository(emptyMap(), SearchCoverage(100, 0, 0, 0))
            val ready = MutableStateFlow(false)
            val releaseFinal = CompletableDeferred<Unit>()
            var searches = 0
            val repo =
                object : app.luma.core.data.api.SearchRepository by source {
                    override fun observeEncoderReady() = ready

                    override fun search(query: SearchQuery) = flow {
                        searches++
                        val first = searches == 1
                        if (first) releaseFinal.await()
                        emit(
                            SearchResult(
                                query,
                                SearchPhase.Final,
                                if (first) emptyList() else listOf(hit(7)),
                                source.coverageFlow.value,
                                true,
                                if (first) reason else null,
                            )
                        )
                    }
                }
            val c = controller(repo)
            c.start(SearchEntry.Text("shirt"))
            runCurrent()
            ready.value = true
            source.coverageFlow.value = SearchCoverage(100, 1, 0, 0)
            runCurrent()
            releaseFinal.complete(Unit)
            advanceUntilIdle()
            assertEquals("$reason recovery must handle either event order", 2, searches)
            assertEquals(listOf(MediaId(7)), c.hits.map { it.mediaId })
        }
    }

    @Test
    fun manualRetryIsVisibleAsRetryingUntilTheRunEnds() = runTest {
        val repo = ScriptedRepository(mapOf("beach" to listOf(hit(1))))
        val c = controller(repo)
        c.start()
        c.onTextChange("beach")
        advanceUntilIdle()
        c.refreshCurrent()
        assertTrue(c.retrying)
        advanceUntilIdle()
        assertFalse(c.retrying)
    }

    @Test
    fun blank_isIdle_andRunsNothing() = runTest {
        val repo = ScriptedRepository(emptyMap())
        val c = controller(repo)
        c.start()
        advanceUntilIdle()
        assertEquals(SearchMode.Idle, c.mode)
        assertTrue(repo.asked.isEmpty())
    }

    @Test
    fun typing_supersedesWithoutDebounce_oneQueryOwnsDelivery() = runTest {
        val repo = FakeSearchRepository(timing = FakeTiming.Realistic)
        val c = controller(repo)
        c.start()
        for (t in listOf("b", "be", "bea", "beach")) {
            c.onTextChange(t)
            runCurrent()
            // The previous query's collector is cancelled before the next one starts.
            assertTrue("active=${repo.activeSearches}", repo.activeSearches <= 1)
            advanceTimeBy(40)
        }
        advanceUntilIdle()
        assertEquals(0, repo.activeSearches)
        assertEquals("beach", repo.started.last().text)
        assertEquals(SearchPhase.Final, c.phase)
        assertFalse(c.running)
        assertTrue(c.hits.isNotEmpty())
        assertEquals(SearchMode.Results, c.mode)
    }

    @Test
    fun documentsEntryIsARealTextScopeNotAQueryString() = runTest {
        val repo = ScriptedRepository(mapOf(null to listOf(hit(7), hit(9))))
        val c = controller(repo)
        c.start(SearchEntry.Scope(SearchScope(hasText = true)))
        advanceUntilIdle()

        assertEquals(SearchScope(hasText = true), c.scope)
        assertEquals(2, c.hits.size)
        assertTrue(repo.asked.last().scope.hasText)
        assertNull(repo.asked.last().text)
        assertEquals(SearchMode.Results, c.mode)

        // Reset filters stays inside Documents; the chip is the way out.
        c.resetFilters()
        advanceUntilIdle()
        assertTrue(repo.asked.last().scope.hasText)
        c.setHasText(false)
        advanceUntilIdle()
        assertFalse(c.scope.hasText)
        assertEquals(SearchMode.Idle, c.mode)
        assertTrue(c.hits.isEmpty())
    }

    @Test
    fun touchedResults_doNotMove_refinedOrderWaits() = runTest {
        val repo = FakeSearchRepository(timing = FakeTiming.Realistic)
        val c = controller(repo)
        c.start()
        c.onTextChange("beach")
        advanceTimeBy(FakeTiming.Realistic.coarseMillis + 1)
        runCurrent()
        assertEquals(SearchPhase.Coarse, c.phase)
        val coarse = c.hits.map { it.mediaId }
        c.markTouched()
        advanceUntilIdle()
        // Everything shown keeps its slot; anything new appends after it.
        assertEquals(coarse, c.hits.take(coarse.size).map { it.mediaId })
        if (c.refinedPending) {
            c.applyRefined()
            assertFalse(c.refinedPending)
        }
    }

    @Test
    fun unavailableEncoderDoesNotQueueReformulationEmbeddings() = runTest {
        for (reason in
            listOf(
                SearchUnavailable.Preparing,
                SearchUnavailable.RuntimeFailure,
                SearchUnavailable.Restarting,
                SearchUnavailable.Throttled,
                SearchUnavailable.RuntimeBusy,
                SearchUnavailable.ModelMissing,
            )) {
            val scripted = ScriptedRepository(mapOf("umbrella" to listOf(hit(1))))
            val repository =
                object : app.luma.core.data.api.SearchRepository by scripted {
                    override fun search(query: SearchQuery) =
                        scripted.search(query).map { it.copy(unavailableReason = reason) }
                }
            val c = controller(repository)
            c.start()
            c.onTextChange("red umbrella")
            advanceUntilIdle()
            assertEquals(
                "unavailable=$reason must not queue more encoder work",
                1,
                scripted.asked.size,
            )
            assertEquals(reason, c.unavailable)
            assertFalse(c.reformulated)
            assertFalse(c.running)
        }
    }

    @Test
    fun noResults_offersReformulations_andBackRestoresOriginal() = runTest {
        val repo = ScriptedRepository(mapOf("umbrella" to listOf(hit(1), hit(2))))
        val c = controller(repo)
        c.start()
        c.onTextChange("red umbrella")
        advanceUntilIdle()
        assertEquals(SearchMode.NoResults, c.mode)
        assertTrue(c.reformulated)
        val drop = c.reformulations.single()
        assertEquals(ReformulationKind.DropTerm, drop.reformulation.kind)
        assertEquals(2, drop.count)

        c.applyReformulation(drop)
        advanceUntilIdle()
        assertEquals("umbrella", c.text)
        assertEquals(SearchMode.Results, c.mode)
        assertTrue(c.canGoBack)

        assertTrue(c.back())
        advanceUntilIdle()
        assertEquals("red umbrella", c.text)
        assertFalse(c.canGoBack)
    }

    @Test
    fun partialIndex_readsNotReady_neverNoResults() = runTest {
        val repo = ScriptedRepository(emptyMap(), SearchCoverage(100, 40, 100, 0))
        val c = controller(repo)
        c.start()
        c.onTextChange("zebra")
        advanceUntilIdle()
        assertEquals(SearchMode.NotReady, c.mode)
    }

    @Test
    fun scopeOnly_isAQuery() = runTest {
        val repo = ScriptedRepository(emptyMap())
        val c = controller(repo)
        c.start()
        c.runRecent(SearchQuery(scope = SearchScope(people = setOf(PersonId(1)))))
        advanceUntilIdle()
        assertEquals(1, repo.asked.size)
        assertEquals(SearchMode.NoResults, c.mode)
    }

    @Test
    fun findSimilar_setsImageQuery_andBackReturns() = runTest {
        val repo = ScriptedRepository(mapOf("beach" to listOf(hit(7)), null to listOf(hit(8))))
        val c = controller(repo)
        c.start()
        c.onTextChange("beach")
        advanceUntilIdle()
        c.findSimilar(MediaId(7))
        advanceUntilIdle()
        assertEquals(MediaId(7), repo.asked.last().image?.mediaId)
        assertEquals(listOf(8L), c.hits.map { it.mediaId.value })
        assertTrue(c.back())
        advanceUntilIdle()
        assertEquals("beach", c.text)
        assertEquals(null, c.image)
    }

    @Test
    fun imageRegionFeedsTheExistingImageQuery_andClearRestoresTheWholePhoto() = runTest {
        val repo = ScriptedRepository(mapOf(null to listOf(hit(8))))
        val c = controller(repo)
        c.start()
        c.findSimilar(MediaId(7))
        advanceUntilIdle()
        val part = NormBox(0.2f, 0.3f, 0.6f, 0.7f)

        c.regionOpen = true
        c.setImageRegion(part)
        advanceUntilIdle()
        assertEquals(part, repo.asked.last().image?.region)
        assertFalse(c.regionOpen)

        c.setImageRegion(null)
        advanceUntilIdle()
        assertEquals(null, repo.asked.last().image?.region)
        assertEquals(MediaId(7), repo.asked.last().image?.mediaId)
    }

    @Test
    fun suggestions_followText() = runTest {
        val repo = FakeSearchRepository(timing = FakeTiming.Instant)
        val c = controller(repo)
        c.start()
        runCurrent()
        c.onTextChange("as")
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
        val asha = c.suggestions.first { it.label == "Asha" }
        c.applySuggestion(asha)
        advanceUntilIdle()
        assertEquals("Asha", c.personNames[asha.query.scope.people.single()])
        assertTrue(c.scope.people.isNotEmpty())
    }

    @Test
    fun coverageUpdatesLiveFromTheRepository() = runTest {
        val repo = ScriptedRepository(emptyMap(), SearchCoverage(100, 40, 100, 0))
        val c = controller(repo)
        c.start()
        advanceUntilIdle()
        assertEquals(40, c.coverage.visualIndexed)

        val next = SearchCoverage(100, 75, 100, 0)
        repo.coverageFlow.value = next
        advanceUntilIdle()
        assertEquals(next, c.coverage)
    }

    /**
     * The mandatory face-scope contract at the controller layer: hiding people removes a
     * person-only hit and strips face evidence from a mixed hit, while literal and visual hits
     * stay.
     */
    @Test
    fun hidingPeopleExcludesPersonOnlyHits_andKeepsLiteralAndVisualHits() = runTest {
        val mixed =
            hit(1)
                .copy(
                    evidence =
                        listOf(
                            SearchEvidence.Person(PersonId(1), null),
                            SearchEvidence.Visual(MatchStrength.Good),
                        )
                )
        val personOnly = hit(2).copy(evidence = listOf(SearchEvidence.Person(PersonId(1), null)))
        val text =
            hit(3).copy(evidence = listOf(SearchEvidence.Text("boarding pass", listOf(0 until 8))))
        val visual = hit(4)
        val repo = ScriptedRepository(mapOf("asha" to listOf(mixed, personOnly, text, visual)))
        val c = controller(repo)
        c.start()
        c.onTextChange("asha")
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L, 3L, 4L), c.hits.map { it.mediaId.value })
        assertTrue(c.showFaceScope)

        c.setPeopleHidden(true)
        assertEquals(listOf(1L, 3L, 4L), c.hits.map { it.mediaId.value })
        assertTrue(c.hits.all { h -> h.evidence.none { it is SearchEvidence.Person } })
        assertEquals(SearchMode.Results, c.mode)

        c.setPeopleHidden(false)
        assertEquals(listOf(1L, 2L, 3L, 4L), c.hits.map { it.mediaId.value })
    }

    @Test
    fun hidingPeopleWhenOnlyFacesMatched_isANamedStateNotNoResults() = runTest {
        val repo =
            ScriptedRepository(
                mapOf(
                    "asha" to
                        listOf(
                            hit(1).copy(evidence = listOf(SearchEvidence.Person(PersonId(1), null)))
                        )
                )
            )
        val c = controller(repo)
        c.start()
        c.onTextChange("asha")
        advanceUntilIdle()
        c.setPeopleHidden(true)
        assertTrue(c.hits.isEmpty())
        assertEquals(SearchMode.PeopleHidden, c.mode)
        assertFalse(c.reformulated)
    }

    @Test
    fun faceChoiceIsRememberedPerQuery_notGlobally() = runTest {
        val repo =
            ScriptedRepository(
                mapOf(
                    "asha" to
                        listOf(
                            hit(1).copy(evidence = listOf(SearchEvidence.Person(PersonId(1), null)))
                        ),
                    "beach" to listOf(hit(2)),
                )
            )
        val c = controller(repo)
        c.start()
        c.onTextChange("asha")
        advanceUntilIdle()
        c.setPeopleHidden(true)

        c.onTextChange("beach")
        advanceUntilIdle()
        assertFalse("another query starts with everything shown", c.hidePeople)
        assertEquals(1, c.hits.size)

        c.onTextChange("asha")
        advanceUntilIdle()
        assertTrue("the same query restores its own choice", c.hidePeople)
        assertTrue(c.hits.isEmpty())
        assertEquals(SearchMode.PeopleHidden, c.mode)
    }

    @Test
    fun aNameInsideALongerQuery_contributesThatPersonsPhotosWithEvidence() = runTest {
        val repo =
            ScriptedRepository(
                mapOf(
                    "Asha red shirt" to listOf(hit(10)),
                    "red shirt" to listOf(hit(10), hit(11)),
                )
            )
        val c = controller(repo)
        c.start()
        c.onTextChange("Asha red shirt")
        advanceUntilIdle()

        assertEquals(listOf(10L, 11L), c.hits.map { it.mediaId.value })
        assertTrue(
            "the added photo says why it matched",
            c.hits.last().evidence.any {
                it is SearchEvidence.Person && it.personId == PersonId(1)
            },
        )
        assertEquals(listOf(PersonId(1)), c.peopleMatches.map { it.id })
        val personQuery =
            repo.asked.firstOrNull {
                it.text == "red shirt" && it.scope.people == setOf(PersonId(1))
            }
        assertTrue("a real person-scoped query ran", personQuery != null)
        assertEquals(personQuery, c.viewerQuery(11))
        assertEquals("Asha red shirt", c.viewerQuery(10).text)
    }

    @Test
    fun resultSelection_isIndependentOfRefinement_andTrashDropsTheRow() = runTest {
        val repo = ScriptedRepository(mapOf("beach" to listOf(hit(1), hit(2), hit(3))))
        val c = controller(repo)
        c.start()
        c.onTextChange("beach")
        advanceUntilIdle()

        c.toggleSelected(2)
        c.toggleSelected(3)
        assertTrue(c.selecting)
        assertEquals(setOf(2L, 3L), c.selection)

        c.removeHits(setOf(2L))
        assertEquals(listOf(1L, 3L), c.hits.map { it.mediaId.value })
        assertFalse("trash ends the selection", c.selecting)

        // A new query is a new result set: nothing from the old list stays selected.
        c.toggleSelected(3)
        c.onTextChange("beach sunset")
        advanceUntilIdle()
        assertFalse(c.selecting)
    }
}
