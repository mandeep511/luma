package app.luma.feature.editor

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EditorDraftFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun replacingDraftPublishesCompleteNewBytes() {
        val file = File(temporary.root, "drafts/1.json")
        EditorDraftFiles.write(file, "before")
        EditorDraftFiles.write(file, "after")
        assertEquals("after", file.readText())
        assertFalse(File(file.parentFile, file.name + ".tmp").exists())
    }

    @Test
    fun failedRemovalAndReplacementAreReportedInsteadOfClaimingSuccess() {
        val directory = temporary.newFolder("occupied")
        val retained = File(directory, "keep").apply { writeText("original") }
        assertThrows(IOException::class.java) { EditorDraftFiles.remove(directory) }
        assertThrows(IOException::class.java) { EditorDraftFiles.write(directory, "new") }
        assertEquals("original", retained.readText())
    }
}
