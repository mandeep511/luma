package app.luma.feature.all.create

import android.graphics.RectF
import app.luma.core.model.MediaId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CollageLayoutTest {
    @Test
    fun everyTemplateCoversTheCanvasWithoutOverlap() {
        for (template in CollageTemplate.entries) {
            for (count in CollageLayout.MIN_PHOTOS..CollageLayout.MAX_PHOTOS) {
                val slots = CollageLayout.slots(template, count)
                assertEquals("$template/$count slot count", count, slots.size)
                val area = slots.sumOf { (it.width * it.height).toDouble() }
                assertEquals("$template/$count coverage", 1.0, area, 0.0001)
                for (i in slots.indices) {
                    val a = slots[i]
                    assertTrue(
                        "$template/$count stays inside",
                        a.left >= -0.0001f &&
                            a.top >= -0.0001f &&
                            a.right <= 1.0001f &&
                            a.bottom <= 1.0001f,
                    )
                    for (j in i + 1 until slots.size) {
                        val b = slots[j]
                        val overlapW = minOf(a.right, b.right) - maxOf(a.left, b.left)
                        val overlapH = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
                        assertTrue(
                            "$template/$count slots $i and $j overlap",
                            overlapW <= 0.0001f || overlapH <= 0.0001f,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun everyVisibleStyleIsADifferentPicture() {
        for (count in CollageLayout.MIN_PHOTOS..CollageLayout.MAX_PHOTOS) {
            val styles = CollageLayout.stylesFor(count)
            assertTrue("$count styles", styles.size >= 2)
            for (i in styles.indices) {
                for (j in i + 1 until styles.size) {
                    val a = CollageLayout.slots(styles[i], count)
                    val b = CollageLayout.slots(styles[j], count)
                    assertTrue(
                        "$count: ${styles[i]} and ${styles[j]} are the same picture",
                        !sameWithin(a, b, CollageLayout.TWIN_TOLERANCE),
                    )
                }
            }
            // Whatever family the session holds, exactly one tile in the rail lights up for it.
            for (template in CollageTemplate.entries) {
                val chosen = CollageLayout.representativeOf(template, count)
                assertTrue("$count: $template has a shown representative", chosen in styles)
                assertTrue(
                    "$count: $template's representative is the same picture",
                    sameWithin(
                        CollageLayout.slots(chosen, count),
                        CollageLayout.slots(template, count),
                        CollageLayout.TWIN_TOLERANCE,
                    ),
                )
            }
        }
    }

    @Test
    fun everyCountMatchesOrBeatsTheReferenceCatalog() {
        // Google Photos' own collage grid catalog ships 4 / 6 / 5 / 4 / 4 templates for 2..6
        // photos (`grid_template_group.binarypb`, `GRID_TWO_1..4`, `GRID_THREE_1..6`,
        // `GRID_FOUR_1..5`, `GRID_FIVE_1..4`, `GRID_SIX_1..4`). Running out of options is the
        // fastest way to make a collage feel cheap, so two photos still offer four genuinely
        // different arrangements and every other count offers at least six.
        val reference = mapOf(2 to 4, 3 to 6)
        for (count in CollageLayout.MIN_PHOTOS..CollageLayout.MAX_PHOTOS) {
            val expected = reference[count] ?: 6
            val actual = CollageLayout.stylesFor(count).size
            assertTrue(
                "$count photos should offer at least $expected arrangements, had $actual",
                actual >= expected,
            )
        }
    }

    @Test
    fun theLadderIsWeightedBandsNotEqualRows() {
        for (count in 3..CollageLayout.MAX_PHOTOS) {
            val ladder = CollageLayout.slots(CollageTemplate.Ladder, count)
            val rows = CollageLayout.slots(CollageTemplate.Rows, count)
            assertEquals(count, ladder.size)
            assertTrue(
                "$count: the ladder must not collapse into equal rows",
                !sameWithin(ladder, rows, 0.01f),
            )
            val heights = ladder.map { it.bottom - it.top }
            assertTrue("$count: the ladder should weight its bands", heights.distinct().size > 1)
        }
    }

    private fun sameWithin(a: List<CollageSlot>, b: List<CollageSlot>, tolerance: Float): Boolean =
        a.size == b.size &&
            a.all { left ->
                b.any { right ->
                    kotlin.math.abs(left.left - right.left) <= tolerance &&
                        kotlin.math.abs(left.top - right.top) <= tolerance &&
                        kotlin.math.abs(left.right - right.right) <= tolerance &&
                        kotlin.math.abs(left.bottom - right.bottom) <= tolerance
                }
            }

    @Test
    fun repeatedFocusNeverTogglesThePillOff() {
        // The transform gesture calls focus() on every pointer frame. A toggle there made the
        // "Photo N" pill flash at frame rate; focus must be a set, and clearing is explicit.
        val session =
            CollageSession(
                frames = listOf(CollageFrame(MediaId(1)), CollageFrame(MediaId(2))),
                initial = CollageOptions(template = CollageTemplate.Grid),
            )
        repeat(8) { session.focus(1) }
        assertEquals(1, session.focusedSlot)
        session.focus(0)
        assertEquals(0, session.focusedSlot)
    }

    @Test
    fun framingNeverExposesTheSlotAndRotationGrowsToCover() {
        val slot = RectF(10f, 20f, 310f, 220f)
        val matrix = android.graphics.Matrix()
        for (scale in listOf(1f, 1.3f, 2f, 4f)) {
            CollageExportMath.frameMatrix(
                out = matrix,
                dst = slot,
                srcW = 4000,
                srcH = 3000,
                scale = scale,
                panX = 0f,
                panY = 0f,
                rotationDegrees = 0f,
            )
            val drawn = RectF(0f, 0f, 4000f, 3000f).also { matrix.mapRect(it) }
            assertTrue(
                "scale $scale covers width",
                drawn.left <= slot.left + 0.01f && drawn.right >= slot.right - 0.01f,
            )
            assertTrue(
                "scale $scale covers height",
                drawn.top <= slot.top + 0.01f && drawn.bottom >= slot.bottom - 0.01f,
            )
        }
        assertEquals(1f, CollageExportMath.minScaleForRotation(0f, 300f, 200f), 0.0001f)
        assertEquals(1.5f, CollageExportMath.minScaleForRotation(90f, 300f, 200f), 0.0001f)
        assertEquals(
            kotlin.math.sqrt(2f),
            CollageExportMath.minScaleForRotation(45f, 200f, 200f),
            0.0001f,
        )
        // The crop itself is slack: a 4:3 photo already drags horizontally in a square slot at
        // scale 1, while a square photo has nowhere to go until it is zoomed or rotated.
        val untouched = CollageExportMath.panLimits(400, 400, 200f, 200f, 1f, 0f)
        assertEquals(0f, untouched.x, 0.0001f)
        assertEquals(0f, untouched.y, 0.0001f)
        val landscape = CollageExportMath.panLimits(400, 300, 200f, 200f, 1f, 0f)
        assertTrue("a 4:3 photo drags sideways at fit", landscape.x > 0.1f)
        assertEquals(0f, landscape.y, 0.0001f)
        val portrait = CollageExportMath.panLimits(300, 400, 200f, 200f, 1f, 0f)
        assertEquals(0f, portrait.x, 0.0001f)
        assertTrue("a 3:4 photo drags vertically at fit", portrait.y > 0.1f)
        // After a pinch the slack grows, and it is capped at half a slot per axis.
        assertTrue(CollageExportMath.panLimits(400, 400, 200f, 200f, 2f, 0f).x > 0.4f)
        assertEquals(0.5f, CollageExportMath.panLimits(400, 400, 200f, 200f, 4f, 0f).x, 0.0001f)

        // A square photo at 45° must still cover a square slot: every slot corner inverses into
        // the source rectangle, not outside it.
        val square = RectF(0f, 0f, 200f, 200f)
        CollageExportMath.frameMatrix(
            out = matrix,
            dst = square,
            srcW = 200,
            srcH = 200,
            scale = 1f,
            panX = 0f,
            panY = 0f,
            rotationDegrees = 45f,
        )
        val inverse = android.graphics.Matrix()
        assertTrue(matrix.invert(inverse))
        val points = floatArrayOf(0f, 0f, 200f, 0f, 0f, 200f, 200f, 200f)
        inverse.mapPoints(points)
        for (i in points.indices step 2) {
            assertTrue("x inside source", points[i] >= -0.01f && points[i] <= 200.01f)
            assertTrue("y inside source", points[i + 1] >= -0.01f && points[i + 1] <= 200.01f)
        }
    }

    @Test
    fun outputKeepsTheAspectWithinAPixel() {
        for (aspect in CollageAspect.entries) {
            val (w, h) = CollageExportMath.outputSize(aspect)
            val actual = w.toFloat() / h
            assertEquals(aspect.ratio.toDouble(), actual.toDouble(), 0.002)
        }
    }

    @Test
    fun addReplaceAndDraftRestoreKeepTheSessionCoherent() {
        val ids = (1L..2L).map { app.luma.core.model.MediaId(it) }
        val session = CollageSession(ids.map { CollageFrame(it) })
        val added = session.addPhotos((3L..12L).map { app.luma.core.model.MediaId(it) })
        assertEquals(CollageLayout.MAX_PHOTOS - 2, added.size)
        assertEquals(CollageLayout.MAX_PHOTOS, session.count)
        assertTrue(session.addPhotos(listOf(app.luma.core.model.MediaId(20L))).isEmpty())

        val old = session.replacePhoto(0, app.luma.core.model.MediaId(99L))
        assertEquals(app.luma.core.model.MediaId(1L), old)
        assertEquals(99L, session.order.first())
        session.undo()
        assertEquals(1L, session.order.first())
        assertEquals(app.luma.core.model.MediaId(1L), session.frameAt(0)?.mediaId)

        val draft =
            CollageDraft(
                options =
                    CollageOptions(
                        template = CollageTemplate.Hero,
                        borderDp = 20f,
                        radiusDp = 4f,
                    ),
                order = listOf(3L, 1L, 2L),
            )
        val restored =
            CollageSession((1L..3L).map { CollageFrame(app.luma.core.model.MediaId(it)) })
        restored.restoreDraft(draft)
        assertEquals(CollageTemplate.Hero, restored.options.template)
        assertEquals(20f, restored.options.borderDp, 0.0001f)
        assertEquals(listOf(3L, 1L, 2L), restored.order.toList())

        // A replaced-away route photo must not be resurrected just because it was loaded as a
        // source candidate; the draft order is authoritative.
        val replaced =
            CollageSession((1L..3L).map { CollageFrame(app.luma.core.model.MediaId(it)) })
        replaced.replacePhoto(0, app.luma.core.model.MediaId(9L))
        val after =
            CollageSession(
                (1L..3L).map { CollageFrame(app.luma.core.model.MediaId(it)) } +
                    CollageFrame(app.luma.core.model.MediaId(9L))
            )
        after.restoreDraft(
            CollageDraft(order = replaced.order.toList(), options = replaced.options)
        )
        assertEquals(listOf(9L, 2L, 3L), after.order.toList())
        assertTrue(after.frameFor(app.luma.core.model.MediaId(1L)) == null)
    }

    @Test
    fun draftSaverRoundTripsFormatOrderAndFramingByIdentity() {
        val draft =
            CollageDraft(
                routeIds = listOf(9L, 2L, 5L),
                options =
                    CollageOptions(
                        template = CollageTemplate.Strip,
                        aspect = CollageAspect.Portrait,
                        background = CollageBackground.Charcoal,
                        borderDp = 14f,
                        radiusDp = 6f,
                    ),
                order = listOf(9L, 2L, 5L),
                framing = mapOf(2L to FrameTransform(2f, 0.2f, -0.3f, 90f)),
            )
        val scope =
            object : androidx.compose.runtime.saveable.SaverScope {
                override fun canBeSaved(value: Any): Boolean = true
            }
        val saved = with(CollageDraft.Saver) { scope.save(draft) }
        val restored = CollageDraft.Saver.restore(requireNotNull(saved))
        assertEquals(draft, restored)
        val session = CollageSession(draft.order.reversed().map { CollageFrame(MediaId(it)) })
        session.restoreDraft(requireNotNull(restored))
        assertEquals(draft, session.captureDraft(draft.routeIds))
        assertEquals(FrameTransform(), session.frameAt(0)?.transform)
        assertEquals(draft.framing[2L], session.frameAt(1)?.transform)
        val legacy = CollageDraft.Saver.restore((saved as List<*>).take(7))
        assertEquals(draft.copy(framing = emptyMap()), legacy)
    }

    @Test
    fun savingResetsTheUnsavedBaselineIncludingFraming() {
        val session =
            CollageSession((1..3).map { CollageFrame(app.luma.core.model.MediaId(it.toLong())) })
        session.frameAt(0)?.scale = 2f
        assertTrue(session.isEdited)
        session.markSaved()
        assertTrue(!session.isEdited)
        session.frameAt(0)?.offsetX = 0.2f
        assertTrue(session.isEdited)
    }

    @Test
    fun sessionsUndoRestoresLayoutAndOrder() {
        val frames = (1..4).map { CollageFrame(app.luma.core.model.MediaId(it.toLong())) }
        val session = CollageSession(frames)
        session.change { it.copy(template = CollageTemplate.Hero) }
        session.swap(0, 2)
        val shuffledFirst = session.order.first()
        session.undo()
        assertEquals(1L, session.order.first())
        session.undo()
        assertEquals(CollageTemplate.Grid, session.options.template)
        session.redo()
        assertEquals(CollageTemplate.Hero, session.options.template)
        assertEquals(shuffledFirst, 3L)
    }

    @Test
    fun removingAPhotoIsUndoableAndNeverBelowTwo() {
        val session = CollageSession((1..3).map { CollageFrame(MediaId(it.toLong())) })
        assertTrue(session.removeAt(1))
        assertEquals(2, session.count)
        session.undo()
        assertEquals(3, session.count)
        assertTrue(session.removeAt(0))
        assertEquals(2, session.count)
        assertTrue(!session.removeAt(0))
        assertEquals(2, session.count)
    }

    @Test
    fun aDropPointFindsTheSlotUnderIt() {
        val slots = CollageLayout.slots(CollageTemplate.Grid, 4)
        assertEquals(0, CollageExportMath.slotIndexAt(slots, 1000, 1000, 0f, 10f, 10f))
        assertEquals(1, CollageExportMath.slotIndexAt(slots, 1000, 1000, 0f, 990f, 10f))
        assertEquals(2, CollageExportMath.slotIndexAt(slots, 1000, 1000, 0f, 10f, 990f))
        assertEquals(3, CollageExportMath.slotIndexAt(slots, 1000, 1000, 0f, 990f, 990f))
        assertEquals(-1, CollageExportMath.slotIndexAt(slots, 1000, 1000, 0f, -5f, 500f))
    }

    @Test
    fun snapAidsAreDeliberatelySmall() {
        assertEquals(0f, CollageSnap.centre(0.01f))
        assertEquals(null, CollageSnap.centre(0.05f))
        assertEquals(0f, CollageSnap.rightAngle(2.5f))
        assertEquals(90f, CollageSnap.rightAngle(88f))
        assertEquals(null, CollageSnap.rightAngle(20f))
        assertEquals(90f, CollageSnap.nearestRightAngle(47f))
        assertEquals(-90f, CollageSnap.nearestRightAngle(-100f))
        assertEquals(-179f, CollageSnap.normalize(181f))
        assertEquals(180f, CollageSnap.normalize(180f))
    }

    @Test
    fun slowFingersCanLeaveCentreAndAngleDetents() {
        val frame = CollageFrame(MediaId(1))
        val motion = CollageMotion(frame)
        repeat(2) {
            motion.move(frame, 0.006f, -0.006f, PanLimit(.5f, .5f))
            frame.rotation = motion.turn(1f)
        }
        assertEquals(FrameTransform(), frame.transform)
        repeat(2) {
            motion.move(frame, 0.006f, -0.006f, PanLimit(.5f, .5f))
            frame.rotation = motion.turn(1f)
        }
        assertEquals(.024f, frame.offsetX, .0001f)
        assertEquals(-.024f, frame.offsetY, .0001f)
        assertEquals(4f, frame.rotation, .0001f)
    }

    @Test
    fun untouchedGesturePreservesRedo() {
        val frame = CollageFrame(MediaId(1))
        val session = CollageSession(listOf(frame))
        session.editFrame(0) { it.rotateQuarterTurn() }
        session.undo()
        session.beginFrameEdit()
        session.endFrameEdit()
        assertTrue(session.canRedo)
        session.redo()
        assertEquals(90f, frame.rotation, .0001f)
    }

    @Test
    fun framingGestureIsOneUndoStepAndUndoRestoresIt() {
        val frame = CollageFrame(MediaId(1))
        val session = CollageSession(listOf(frame))
        session.beginFrameEdit()
        frame.scale = 2f
        frame.offsetX = 0.2f
        frame.rotation = 12f
        session.endFrameEdit()
        assertTrue(session.canUndo)
        session.undo()
        assertEquals(1f, frame.scale, 0.0001f)
        assertEquals(0f, frame.offsetX, 0.0001f)
        assertEquals(0f, frame.rotation, 0.0001f)
        session.redo()
        assertEquals(2f, frame.scale, 0.0001f)
        assertEquals(12f, frame.rotation, 0.0001f)
    }

    @Test
    fun anUnchangedFramingGestureLeavesNoHistory() {
        val session = CollageSession(listOf(CollageFrame(MediaId(1))))
        session.beginFrameEdit()
        session.endFrameEdit()
        assertTrue(!session.canUndo)
    }

    @Test
    fun alignAndStraightenAreUndoable() {
        val frame = CollageFrame(MediaId(1))
        val session = CollageSession(listOf(frame))
        frame.offsetX = 0.2f
        frame.rotation = 12f
        assertTrue(session.editFrame(0) { it.centre() })
        assertEquals(0f, frame.offsetX, 0.0001f)
        assertTrue(session.editFrame(0) { it.straighten() })
        assertEquals(0f, frame.rotation, 0.0001f)
        session.undo()
        assertEquals(12f, frame.rotation, 0.0001f)
        session.undo()
        assertEquals(0.2f, frame.offsetX, 0.0001f)
        assertTrue(session.editFrame(0) { it.reset() })
        assertTrue(!session.editFrame(0) { it.reset() })
    }
}
