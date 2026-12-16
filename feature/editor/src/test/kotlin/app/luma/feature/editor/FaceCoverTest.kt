package app.luma.feature.editor

import app.luma.core.model.NormBox
import app.luma.feature.editor.data.FrameAnalysis
import app.luma.feature.editor.data.FrameSubject
import app.luma.feature.editor.data.SubjectKind
import app.luma.feature.editor.data.faceCovers
import app.luma.feature.editor.recipe.EditHistory
import app.luma.feature.editor.recipe.RedactStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceCoverTest {
    @Test
    fun facesAreSourceAnchoredAndOneUndoRemovesTheBatch() {
        val face = FrameSubject(NormBox(.1f, .2f, .3f, .6f), SubjectKind.Face, .9f)
        val second = face.copy(box = NormBox(.6f, .2f, .9f, .5f))
        val analysis =
            FrameAnalysis(
                listOf(
                    face,
                    second,
                    face,
                    face.copy(kind = SubjectKind.Object),
                    face.copy(box = NormBox(Float.NaN, .1f, .2f, .3f)),
                )
            )
        val covers = analysis.faceCovers(400, 800)
        assertEquals(2, covers.size)
        val first = covers.first()
        assertEquals(RedactStyle.Solid, first.style)
        assertEquals(.2f, first.cx, .0001f)
        assertEquals(.4f, first.cy, .0001f)
        assertEquals(.128f, first.w, .0001f)
        assertEquals(.544f, first.h, .0001f)
        val session = EditorSession(400, 800, EditHistory())
        assertEquals(2, session.addCovers(covers))
        assertEquals(0, session.addCovers(covers))
        session.undo()
        assertTrue(session.markup.isEmpty())
        session.redo()
        assertEquals(covers, session.markup)
    }
}
