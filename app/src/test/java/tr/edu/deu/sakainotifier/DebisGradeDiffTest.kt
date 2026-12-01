package tr.edu.deu.sakainotifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tr.edu.deu.sakainotifier.data.model.CourseGrade
import tr.edu.deu.sakainotifier.data.storage.DebisGradeStateManager

class DebisGradeDiffTest {

    private fun grade(
        code: String = "BLM301",
        name: String = "Algoritmalar",
        termId: String = "20261",
        evaluations: Map<String, String> = emptyMap(),
        letterGrade: String? = null,
        status: String? = null
    ) = CourseGrade(
        courseCode = code,
        courseName = name,
        termId = termId,
        evaluations = evaluations,
        letterGrade = letterGrade,
        status = status
    )

    @Test
    fun computeDifferences_detectsNewlyAnnouncedExamScore() {
        val old = listOf(grade(evaluations = mapOf("1. Vize" to "75")))
        val fresh = listOf(grade(evaluations = mapOf("1. Vize" to "75", "Final" to "88"), letterGrade = "BA", status = "B"))

        val diffs = DebisGradeStateManager.computeDifferences(old, fresh)
        assertEquals(1, diffs.size)
        val diff = diffs.first()
        assertEquals("Final", diff.evaluationType)
        assertNull(diff.oldValue)
        assertEquals("88", diff.newValue)
        assertEquals("BA", diff.letterGrade)
        assertEquals("B", diff.status)
    }

    @Test
    fun computeDifferences_detectsUpdatedExamScore() {
        val old = listOf(grade(evaluations = mapOf("1. Vize" to "70")))
        val fresh = listOf(grade(evaluations = mapOf("1. Vize" to "78")))

        val diffs = DebisGradeStateManager.computeDifferences(old, fresh)
        assertEquals(1, diffs.size)
        assertEquals("1. Vize (Güncellendi)", diffs.first().evaluationType)
        assertEquals("70", diffs.first().oldValue)
        assertEquals("78", diffs.first().newValue)
    }

    @Test
    fun computeDifferences_returnsEmptyWhenUnchanged() {
        val snapshot = listOf(grade(evaluations = mapOf("1. Vize" to "85"), letterGrade = "AA", status = "B"))
        val diffs = DebisGradeStateManager.computeDifferences(snapshot, snapshot)
        assertTrue(diffs.isEmpty())
    }

    @Test
    fun computeDifferences_returnsEmptyOnSemesterRollover() {
        val oldTerm = listOf(grade(termId = "20261", evaluations = mapOf("1. Vize" to "80")))
        val newTerm = listOf(grade(termId = "20262", evaluations = mapOf("1. Vize" to "95")))

        val diffs = DebisGradeStateManager.computeDifferences(oldTerm, newTerm)
        assertTrue("Semester rollover must be silent", diffs.isEmpty())
    }
}
