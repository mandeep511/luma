package app.luma.feature.editor.video

import app.luma.feature.editor.look.EditLooks
import app.luma.feature.editor.look.PhotoStats
import app.luma.feature.editor.look.strengthFor
import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.Adjustments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTreatmentTest {
    @get:org.junit.Rule val folder = org.junit.rules.TemporaryFolder()

    @Test
    fun onlyAbandonedRenderFilesAreReclaimed() {
        val now = System.currentTimeMillis()
        val old = folder.newFile("gallery-render-123.mp4")
        val current = folder.newFile("gallery-render-456.mp4")
        val unrelated = folder.newFile("clip.mp4")
        assertTrue(old.setLastModified(now - 172800000L))
        assertTrue(unrelated.setLastModified(now - 172800000L))
        removeAbandonedRenders(folder.root, now)
        assertFalse(old.exists())
        assertTrue(current.exists())
        assertTrue(unrelated.exists())
    }

    @Test
    fun resettingTrimAvoidsRenderingAndUndoRecoversPrecision() {
        val session = VideoEditSession(VideoEdit.initial(9000))
        session.setStart(900)
        session.setTreatment(VideoTreatment(precise = true))
        session.resetTrim()
        assertFalse(session.hasChanges)
        assertFalse(session.edit.outputTreatment.requiresRender)
        session.undo()
        assertTrue(session.edit.outputTreatment.precise)
    }

    @Test
    fun mutedAudioBypassesGainAndRemovingTextClearsItsPlacement() {
        val adjusted = VideoTreatment(level = 25)
        assertTrue(adjusted.requiresRender)
        assertFalse(adjusted.forOutput(muted = true).requiresRender)
        assertEquals(25, adjusted.forOutput(muted = false).level)
        assertTrue(adjusted.samePicture(VideoTreatment()))
        val title = VideoTreatment(title = "Morning", titlePosition = TitlePosition.Top)
        assertFalse(title.samePicture(title.copy(titlePosition = TitlePosition.Middle)))
        assertEquals(VideoTreatment(), title.withTitle(""))
    }

    @Test
    fun fadesRespectShortSelectionsAndLeaveTheMiddleUntouched() {
        val both = VideoTreatment(fadeIn = true, fadeOut = true)
        assertTrue(both.requiresRender)
        assertEquals(0f, both.brightnessAt(0, 200), 0f)
        assertEquals(.5f, both.brightnessAt(50, 200), .001f)
        assertEquals(1f, both.brightnessAt(100, 200), 0f)
        assertEquals(0f, both.brightnessAt(200, 200), 0f)
        assertEquals(1f, both.brightnessAt(1000, 3000), 0f)
    }

    @Test
    fun ordinaryEditsStayOnFastPath() {
        val session = VideoEditSession(VideoEdit.initial(12_000))
        session.rotateBy(90)
        session.setMuted(true)
        session.applyRange(1_000, 6_000)
        assertFalse(session.edit.treatment.requiresRender)
        val precise = VideoTreatment(precise = true)
        assertTrue(precise.requiresRender)
        assertTrue(precise.samePicture(VideoTreatment(speed = 2f)))
        assertFalse(precise.samePicture(precise.copy(title = "Hello")))
    }

    @Test
    fun combinationsSurviveTrimGesturesResetUndoAndRestore() {
        for (look in ClipLook.entries) for (crop in ClipCrop.entries) for (speed in
            VideoTreatment.speeds) {
            val treatment =
                VideoTreatment(
                    mirror = true,
                    look = look,
                    crop = crop,
                    speed = speed,
                    title = "Evening",
                )
            val session = VideoEditSession(VideoEdit.initial(30_000))
            session.setTreatment(treatment)
            session.beginTrim()
            session.previewStart(555)
            session.endTrim()
            assertEquals(treatment, session.edit.treatment)
            session.applyRange(2000, 7000)
            session.resetTrim()
            assertEquals(treatment, session.edit.treatment)
            session.undo()
            assertEquals(5000L, session.edit.selectionMs)
            assertEquals(treatment, session.edit.treatment)
            session.reset()
            assertFalse(session.hasChanges)
            session.undo()
            val draft =
                VideoEditDraft(
                    fingerprint = "source",
                    startMs = 2000,
                    endMs = 7000,
                    muted = false,
                    treatment = session.edit.treatment,
                )
            assertEquals(draft, VideoDraftCodec.decode(VideoDraftCodec.encode(draft)))
        }
    }

    @Test
    fun oldDraftOpensAndCorruptSpeedIsRejected() {
        val old = """{"fingerprint":"x","startMs":0,"endMs":5000,"muted":false}"""
        assertEquals(VideoTreatment(), VideoDraftCodec.decode(old)?.treatment)
        assertNull(VideoDraftCodec.decode(old.dropLast(1) + ""","treatment":{"speed":0}}"""))
    }

    @Test
    fun centerCropNeverUpscalesAndSpeedChangesDuration() {
        val reel = VideoTreatment(crop = ClipCrop.Reel, speed = .5f)
        assertEquals(540 to 960, reel.dimensions(1440, 960))
        assertEquals(1080 to 1920, reel.dimensions(1080, 1920))
        assertEquals(6000L, reel.playbackDuration(3000))
        assertEquals(1500L, reel.copy(speed = 2f).playbackDuration(3000))
    }

    @Test
    fun recipeRecoversLookStrengthWithoutMistakingCustomEdits() {
        val look = EditLooks.Warm
        val half =
            Adjustments.of(
                FloatArray(Adjustments.Count) { look.values[AdjustParam.entries[it]] * .5f }
            )
        assertEquals(.5f, look.strengthFor(half)!!, .0001f)
        assertNull(look.strengthFor(half.with(AdjustParam.Vignette, .9f)))
        val dark = EditLooks.auto(PhotoStats(.1f, .02f, .3f, .3f))
        val bright = EditLooks.auto(PhotoStats(.9f, .65f, .98f, .3f))
        assertEquals(0f, dark.values[AdjustParam.Highlights], .0001f)
        assertTrue(bright.values[AdjustParam.Highlights] < 0f)
    }
}
