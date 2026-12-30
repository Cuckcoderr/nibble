package dev.readonmob.reader.backup

import dev.readonmob.reader.data.ReadingRunEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadingPlaceMergeJvmTest {
    private fun run(id: String, started: Long, place: Int?, finished: Long? = null) =
        ReadingRunEntity(id, "book", started, finishedAtMillis = finished, resumeWord = place)

    /** The merge keeps every run of both sides. A run on both sides is the phone's here. */
    private fun moved(
        phone: List<ReadingRunEntity>,
        copy: List<ReadingRunEntity>,
        choice: RestoreConflictChoice = RestoreConflictChoice.KEEP_EXISTING,
    ): ReadingRunEntity? {
        val merged = (phone + copy).distinctBy { it.id }.sortedBy { it.startedAtMillis }
        return ReadingPlaceMerge.runWithNewPlace(phone, copy, merged, choice)
    }

    @Test
    fun aRunWithoutAPlaceTakesThePlaceOfTheCopy() {
        val phone = run("b", 5_000L, null)
        assertEquals(phone.copy(resumeWord = 60), moved(listOf(phone), listOf(run("a", 1_000L, 60))))
    }

    @Test
    fun theChoiceDecidesBetweenTwoPlaces() {
        val phone = run("b", 5_000L, 5)
        val copy = listOf(run("a", 1_000L, 60))
        assertNull(moved(listOf(phone), copy))
        assertEquals(phone.copy(resumeWord = 60), moved(listOf(phone), copy, RestoreConflictChoice.USE_BACKUP))
    }

    @Test
    fun aFinishedReadingOnThePhoneStaysAsItIs() {
        val phone = listOf(run("b", 5_000L, 5, finished = 6_000L))
        assertNull(moved(phone, listOf(run("a", 1_000L, 60)), RestoreConflictChoice.USE_BACKUP))
    }

    @Test
    fun aFinishedReadingInTheCopyGivesNoPlace() {
        val phone = listOf(run("b", 5_000L, 5))
        assertNull(moved(phone, listOf(run("a", 1_000L, 60, finished = 2_000L)), RestoreConflictChoice.USE_BACKUP))
    }

    @Test
    fun anOlderPlaceDoesNotGoIntoANewerReadingOfThisPhone() {
        val phone = listOf(run("a", 1_000L, 60), run("b", 5_000L, null))
        assertNull(moved(phone, listOf(run("a", 1_000L, 60)), RestoreConflictChoice.USE_BACKUP))
    }

    @Test
    fun aLaterRunOfTheCopyTakesThePlaceOfThePhone() {
        val copy = run("b", 5_000L, 60)
        assertEquals(copy.copy(resumeWord = 5), moved(listOf(run("a", 1_000L, 5)), listOf(copy)))
    }
}
