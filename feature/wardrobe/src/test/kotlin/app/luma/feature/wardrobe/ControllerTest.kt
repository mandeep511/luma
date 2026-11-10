package app.luma.feature.wardrobe

import app.luma.core.model.GarmentSlot
import app.luma.core.model.GenError
import app.luma.core.model.GenEvent
import app.luma.core.model.ReferencePhotoId
import app.luma.designsystem.component.LumaReferenceStatus
import app.luma.feature.wardrobe.data.fake.InMemoryWardrobeEnvironment
import app.luma.feature.wardrobe.data.fake.WardrobeSamples
import app.luma.feature.wardrobe.generation.GenSubject
import app.luma.feature.wardrobe.generation.GenerationController
import app.luma.feature.wardrobe.generation.Recovery
import app.luma.feature.wardrobe.generation.RunState
import app.luma.feature.wardrobe.generation.SheetStep
import app.luma.feature.wardrobe.items.ItemsController
import app.luma.feature.wardrobe.outfit.BuilderController
import app.luma.feature.wardrobe.review.ReviewController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Controllers over the in-memory environment. The fakes never suspend and generation steps are 0
 * ms, so with an unconfined dispatcher every command settles before the next line.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GenerationControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())

    @After fun tearDown() = scope.cancel()

    private fun outfitSubject(env: InMemoryWardrobeEnvironment) =
        GenSubject.Outfit(
            WardrobeSamples.BeachEvening,
            "Beach evening",
            WardrobeSamples.items.take(3),
        )

    private fun controller(
        env: InMemoryWardrobeEnvironment = InMemoryWardrobeEnvironment.sample()
    ) = env to GenerationController(env, scope, outfitSubject(env))

    @Test
    fun includesUsableReferenceByDefault() {
        val (_, c) = controller()
        c.openChoice()
        assertTrue(c.include)
        assertEquals(LumaReferenceStatus.Ready, c.reference.status)
        assertEquals("On you", c.resultLabel)
        assertTrue(c.uploadSummary.contains("your reference photo"))
    }

    @Test
    fun noReferenceMeansFlatLayAndNoInclude() {
        val (_, c) = controller(InMemoryWardrobeEnvironment.sample(reference = null))
        c.openChoice()
        assertFalse(c.sendsReference)
        assertEquals(LumaReferenceStatus.None, c.reference.status)
        assertEquals("Flat-lay", c.resultLabel)
    }

    @Test
    fun onDeviceUnavailableIsListedDisabled_onlineSelected() {
        val (env, c) = controller()
        c.openChoice()
        val device = c.options.first { it.local }
        assertFalse(device.enabled)
        assertEquals("Unavailable on this device", device.supporting)
        assertEquals(env.generationFake.openRouter, c.selected)
    }

    @Test
    fun disclosureOnceThenRunsAndLinksPreview() {
        val (env, c) = controller()
        c.openChoice()
        c.proceed()
        assertEquals(SheetStep.Disclosure, c.sheet)
        c.proceed()
        assertTrue(c.run is RunState.Done)
        assertEquals(1f, c.progress(), 0f)
        assertEquals(listOf(ReferencePhotoId(1)), env.referencesFake.opened)
        // Second request: no disclosure (same provider and input class).
        c.openChoice()
        c.proceed()
        assertEquals(SheetStep.Hidden, c.sheet)
        assertTrue(c.run is RunState.Done)
    }

    @Test
    fun excludingReferenceNeverOpensIt() {
        val (env, c) = controller()
        c.openChoice()
        c.updateInclude(false)
        c.proceed()
        c.proceed()
        assertTrue(c.run is RunState.Done)
        assertTrue(env.referencesFake.opened.isEmpty())
        assertFalse(env.generationFake.generated.last().includesReference)
    }

    @Test
    fun modelThatCantTakeReferenceAsksAndNeverDropsSilently() {
        val env = InMemoryWardrobeEnvironment.sample()
        env.generationFake.openRouterMaxRefs = 3 // 3 cutouts fit, 3 + reference does not
        val c = GenerationController(env, scope, outfitSubject(env))
        c.openChoice()
        assertEquals(LumaReferenceStatus.Unsupported, c.reference.status)
        assertFalse(c.canProceed)
        c.proceed()
        assertTrue(env.generationFake.generated.isEmpty())
        // "Choose another model" moves to OpenAI, which takes four images.
        c.chooseAnotherModel()
        assertEquals(env.generationFake.openAi, c.selected)
        assertTrue(c.canProceed)
    }

    @Test
    fun makeFlatLayInsteadLeavesReferenceOut() {
        val env = InMemoryWardrobeEnvironment.sample()
        env.generationFake.openRouterMaxRefs = 3
        val c = GenerationController(env, scope, outfitSubject(env))
        c.openChoice()
        c.makeWithoutReference()
        assertTrue(c.canProceed)
        assertEquals("Flat-lay", c.resultLabel)
    }

    @Test
    fun costAboveThresholdAsks() {
        val env = InMemoryWardrobeEnvironment.sample()
        env.generationFake.pricePerImage = app.luma.core.model.Money(400_000)
        val c = GenerationController(env, scope, outfitSubject(env))
        c.openChoice()
        c.proceed() // disclosure
        c.proceed() // confirm
        assertEquals(SheetStep.Cost, c.sheet)
        c.proceed()
        assertTrue(c.run is RunState.Done)
    }

    @Test
    fun offlineQueuesForWifi() {
        val env = InMemoryWardrobeEnvironment.sample()
        env.generationFake.offline = true
        val c = GenerationController(env, scope, outfitSubject(env))
        c.openChoice()
        assertTrue(c.queues)
        c.proceed()
        c.proceed()
        assertNotNull(c.queued)
        assertTrue(c.queued!!.waitingForWifi)
        assertTrue(env.generationFake.generated.isEmpty())
    }

    @Test
    fun refusalWithReferenceOffersTryWithout() {
        val env = InMemoryWardrobeEnvironment.sample()
        env.generationFake.script = { _, _ ->
            flowOf(GenEvent.Failed(GenError.ContentRefused("OpenRouter"), retryable = false))
        }
        val c = GenerationController(env, scope, outfitSubject(env))
        c.openChoice()
        c.proceed()
        c.proceed()
        val failed = c.run as RunState.Failed
        assertTrue(Recovery.TryWithoutReference in failed.actions)
        assertTrue(failed.actions.none { it is Recovery.TryProvider })
        c.perform(Recovery.TryWithoutReference)
        assertFalse(c.include)
        assertEquals(SheetStep.Choice, c.sheet)
    }

    @Test
    fun cancelReturnsToIdle() {
        val env = InMemoryWardrobeEnvironment.sample()
        env.generationFake.script = { _, _ ->
            kotlinx.coroutines.flow.flow {
                emit(GenEvent.Queued(null))
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val c = GenerationController(env, scope, outfitSubject(env))
        c.openChoice()
        c.proceed()
        c.proceed()
        assertTrue(c.run is RunState.Running)
        c.cancel()
        assertEquals(RunState.Idle, c.run)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())

    @After fun tearDown() = scope.cancel()

    @Test
    fun itemsFilterBySlotAndHideRetiredByDefault() {
        val env = InMemoryWardrobeEnvironment.sample()
        val c = ItemsController(env, scope)
        assertTrue(c.items!!.none { it.ownership == app.luma.core.model.Ownership.Retired })
        c.showOnly(GarmentSlot.Footwear)
        assertEquals(setOf("Sandals", "White sneakers"), c.items!!.map { it.name }.toSet())
        assertEquals(8, c.candidateCount)
    }

    @Test
    fun reviewAddThenUndo() = runTest {
        val env = InMemoryWardrobeEnvironment.sample()
        val c = ReviewController(env, scope)
        assertEquals(8, c.total)
        assertEquals("Shirt", c.name)
        c.rename("Linen shirt (white)")
        c.add()
        assertEquals(2, c.position)
        assertEquals(7, c.candidates!!.size)
        val names = env.wardrobeFake.observeItems().first().map { it.name }
        assertTrue("Linen shirt (white)" in names)
    }

    @Test
    fun reviewNotMineKeepsPhotoAndAdvances() {
        val env = InMemoryWardrobeEnvironment.sample()
        val c = ReviewController(env, scope)
        val first = c.current!!.id
        c.notMine()
        assertTrue(c.current!!.id != first)
    }

    @Test
    fun builderSeedsPlacesAndSavesWithoutGeneration() {
        val env = InMemoryWardrobeEnvironment.sample()
        env.prefs.enabled.value = false
        val c =
            BuilderController(
                env,
                scope,
                null,
                listOf(WardrobeSamples.LinenShirt, WardrobeSamples.BlueJeans),
            )
        assertEquals(2, c.pieces.size)
        assertTrue(c.dirty)
        c.select(WardrobeSamples.LinenShirt)
        c.pinRest()
        assertTrue(c.pieces.first { it.itemId == WardrobeSamples.BlueJeans }.pinned)
        c.save()
        assertFalse(c.dirty)
        assertNotNull(c.outfitId)
    }
}
