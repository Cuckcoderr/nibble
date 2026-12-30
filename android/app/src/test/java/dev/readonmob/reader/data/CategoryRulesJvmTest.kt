package dev.readonmob.reader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryRulesJvmTest {
    private val book = "a".repeat(64)

    private fun old(number: Int, name: String, color: Long, at: Long = number.toLong()) = NoteCategoryEntity(uuid(number), name, color, at)
    private fun own(number: Int, name: String, color: HighlightMarker) = BookCategory(uuid(number), name, color)
    private fun List<UsualCategoryEntity>.names() = map { it.name to it.colorId }

    @Test
    fun eachColorTheAppOfferedHasItsOwnMatchAndOthersTakeTheNearest() {
        val offered = mapOf(
            0xFFB85D3B to HighlightMarker.PEACH, 0xFF4E7A5B to HighlightMarker.SAGE, 0xFF3E6B89 to HighlightMarker.SKY,
            0xFFC28E2C to HighlightMarker.HONEY, 0xFF83557A to HighlightMarker.LILAC, 0xFF6B5B4D to HighlightMarker.STONE,
        )
        for ((argb, marker) in offered) assertEquals(marker, CategoryRules.markerFor(argb))
        assertEquals(HighlightMarker.TEAL, CategoryRules.markerFor(0xFF1F7070))
        assertEquals(HighlightMarker.ROSE, CategoryRules.markerFor(0xFFAA4040))
        // The database holds a signed number, so the top bits can differ.
        assertEquals(HighlightMarker.PEACH, CategoryRules.markerFor(0xFFB85D3B.toInt().toLong()))
    }

    @Test
    fun startingNamesAndTheirIdsNeverChange() {
        assertEquals(
            listOf("Ideas" to "honey", "Habits" to "sage", "People" to "sky", "Style" to "rose", "Funny" to "lilac"),
            CategoryRules.starting.names(),
        )
        assertEquals(
            listOf(
                "6f1c2a52-0c1f-4b0e-9a51-1d5f3c7e0a01", "6f1c2a52-0c1f-4b0e-9a51-1d5f3c7e0a02",
                "6f1c2a52-0c1f-4b0e-9a51-1d5f3c7e0a03", "6f1c2a52-0c1f-4b0e-9a51-1d5f3c7e0a04",
                "6f1c2a52-0c1f-4b0e-9a51-1d5f3c7e0a05",
            ),
            CategoryRules.starting.map { it.id },
        )
        assertTrue(CategoryRules.starting.all { AnnotationIds.isValidUuid(it.id) })
    }

    @Test
    fun theReadersOwnCategoriesComeFirstAndStartingNamesFillTheOtherColors() {
        val gold = old(1, "Quotes", 0xFFC28E2C)
        val clay = old(2, "Doubts", 0xFFB85D3B)
        val laterGold = old(3, "Later gold", 0xFFC28E2C)
        val brown = old(4, "habits", 0xFF6B5B4D)
        val usual = CategoryRules.usualFrom(listOf(brown, laterGold, clay, gold))
        assertEquals(
            listOf(
                "Quotes" to "honey", "Doubts" to "peach", "habits" to "stone",
                "Sage" to "sage", "People" to "sky", "Style" to "rose", "Funny" to "lilac",
            ),
            usual.names(),
        )
        assertEquals(listOf(gold.id, clay.id, brown.id), usual.take(3).map { it.id })
        assertEquals(usual.indices.toList(), usual.map { it.position })
        assertTrue(CategoryRules.usualFrom(emptyList()).isEmpty())
    }

    @Test
    fun aBookKeepsEveryCategoryItUsedAndGainsTheColorsItDidNotUse() {
        val first = old(1, "Quotes", 0xFFC28E2C)
        val second = old(2, "Also gold", 0xFFC28E2C)
        val usual = CategoryRules.usualFrom(listOf(first, second))
        val rows = CategoryRules.rowsFor(book, listOf(second), usual)
        assertEquals(
            listOf("Also gold" to "honey", "Habits" to "sage", "People" to "sky", "Style" to "rose", "Funny" to "lilac"),
            rows.map { it.name to it.colorId },
        )
        assertEquals(second.id, rows.first().id)
        val both = CategoryRules.rowsFor(book, listOf(second, first), usual)
        assertEquals(listOf("Quotes", "Also gold"), both.filter { it.colorId == "honey" }.map { it.name })

        val ten = List(10) { old(it + 1, "Name $it", 0xFFB85D3B) }
        val many = CategoryRules.rowsFor(book, ten, CategoryRules.usualFrom(ten))
        assertEquals(ten.map { it.id }, many.take(10).map { it.id })
        assertEquals(many.indices.toList(), many.map { it.position })
    }

    @Test
    fun aMarkFindsItsCategoryByIdThenByColor() {
        val ideas = own(1, "Ideas", HighlightMarker.HONEY)
        val alsoGold = own(2, "Quotes", HighlightMarker.HONEY)
        val habits = own(3, "Habits", HighlightMarker.SAGE)
        val list = listOf(ideas, alsoGold, habits)
        val note = NoteEntity(uuid(20), book, 0, 1, null, "Note", 1, 1, paperTone = "mint")
        val mark = highlight(21, book, "honey")

        assertEquals(habits, list.of(note.copy(categoryId = habits.id), mark))
        assertEquals(ideas, list.of(note, mark))
        assertEquals(ideas, list.of(null, mark))
        assertEquals(alsoGold, list.of(null, mark.copy(categoryId = alsoGold.id)))
        assertEquals(ideas, list.of(null, mark.copy(categoryId = uuid(99))))
        assertEquals(ideas, list.of(note.copy(categoryId = uuid(99)), mark))
        assertNull(list.of(note, null))
        assertNull(list.of(note.copy(categoryId = uuid(99)), null))
        assertNull(list.of(null, mark.copy(markerId = "lilac")))
        assertNull(list.of(null, mark.copy(markerId = "neon")))
        assertNull(list.of(null, null))
    }

    @Test
    fun theNextColorIsTheFirstUnusedOneAndStopsAtEight() {
        val all = HighlightMarker.entries.mapIndexed { index, marker -> own(index + 1, marker.id, marker) }
        assertEquals(
            listOf("honey", "sage", "sky", "rose", "lilac", "teal", "peach", "stone"),
            HighlightMarker.entries.map { it.id },
        )
        assertEquals(HighlightMarker.HONEY, emptyList<BookCategory>().nextColor())
        assertEquals(HighlightMarker.TEAL, all.take(5).nextColor())
        assertEquals(HighlightMarker.SKY, (all - all[2]).nextColor())
        assertNull(all.nextColor())
        assertNull(List(9) { own(it + 1, "$it", HighlightMarker.HONEY) }.nextColor())
    }
}
