package dev.readonmob.reader.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfManagementStateJvmTest {

    @Test
    fun selectionDraftTogglesPreservesAcrossSaveRestoreAndPrunesDeletedShelves() {
        val initial = ShelfSelectionDraft.fromInitial(
            bookId = "book-1",
            selectedShelfIds = setOf("favorites"),
        )
        assertTrue(initial.isSelected("favorites"))
        assertFalse(initial.isSelected("scifi"))

        val edited = initial.toggle("scifi").toggle("history")
        assertEquals(setOf("favorites", "scifi", "history"), edited.selectedShelfIds)

        // New shelf created while open stays unchecked unless explicitly toggled; deleted shelf is pruned on commit.
        val availableAfterExternalChanges = setOf("favorites", "scifi", "new-shelf")
        assertEquals(2, edited.visibleSelectedCount(availableAfterExternalChanges))
        assertEquals(setOf("favorites", "scifi"), edited.committedSelection(availableAfterExternalChanges))

        // Unchecking every shelf commits an empty set cleanly.
        val cleared = edited.toggle("favorites").toggle("scifi").toggle("history")
        assertEquals(emptySet<String>(), cleared.committedSelection(availableAfterExternalChanges))
    }

    @Test
    fun positionFormatterSpeaksOrdinalAndTotalForSmallAndLargeShelves() {
        assertEquals("First of one", ShelfPositionFormatter.formatPositionOfTotal(1, 1))
        assertEquals("First of two", ShelfPositionFormatter.formatPositionOfTotal(1, 2))
        assertEquals("Second of five", ShelfPositionFormatter.formatPositionOfTotal(2, 5))
        assertEquals("Fifth of five", ShelfPositionFormatter.formatPositionOfTotal(5, 5))
        assertEquals("Twelfth of twenty", ShelfPositionFormatter.formatPositionOfTotal(12, 20))
        assertEquals("1st of 21", ShelfPositionFormatter.formatPositionOfTotal(1, 21))
        assertEquals("2nd of 25", ShelfPositionFormatter.formatPositionOfTotal(2, 25))
        assertEquals("3rd of 25", ShelfPositionFormatter.formatPositionOfTotal(3, 25))
        assertEquals("11th of 30", ShelfPositionFormatter.formatPositionOfTotal(11, 30))
        assertEquals("12th of 30", ShelfPositionFormatter.formatPositionOfTotal(12, 30))
        assertEquals("13th of 30", ShelfPositionFormatter.formatPositionOfTotal(13, 30))
        assertEquals("21st of 100", ShelfPositionFormatter.formatPositionOfTotal(21, 100))
        assertEquals("22nd of 100", ShelfPositionFormatter.formatPositionOfTotal(22, 100))
        assertEquals("23rd of 100", ShelfPositionFormatter.formatPositionOfTotal(23, 100))
        assertEquals("100th of 100", ShelfPositionFormatter.formatPositionOfTotal(100, 100))
        assertEquals("2 of 5", ShelfPositionFormatter.formatCompactPosition(2, 5))
    }

    @Test
    fun moveAvailabilityDisablesImpossibleMovesAtBoundsAndSingleBookShelves() {
        assertEquals(ShelfMoveAvailability(canMoveUp = false, canMoveDown = false), ShelfReorderState.moveAvailability(0, 0))
        assertEquals(ShelfMoveAvailability(canMoveUp = false, canMoveDown = false), ShelfReorderState.moveAvailability(0, 1))
        assertEquals(ShelfMoveAvailability(canMoveUp = false, canMoveDown = true), ShelfReorderState.moveAvailability(0, 5))
        assertEquals(ShelfMoveAvailability(canMoveUp = true, canMoveDown = true), ShelfReorderState.moveAvailability(2, 5))
        assertEquals(ShelfMoveAvailability(canMoveUp = true, canMoveDown = false), ShelfReorderState.moveAvailability(4, 5))
    }

    @Test
    fun reorderOnlyConfirmsAfterUpdatedShelfReflectsNewPosition() {
        val books = listOf(
            ShelfBookDescriptor("b1", "Alpha", "Author 1", 10L),
            ShelfBookDescriptor("b2", "Beta", "Author 2", 20L),
            ShelfBookDescriptor("b3", "Gamma", "Author 3", 30L),
            ShelfBookDescriptor("b4", "Delta", "Author 4", 40L),
            ShelfBookDescriptor("b5", "Epsilon", "Author 5", 50L),
        )
        val labels = ShelfBookDisambiguator.distinguish(
            books = books,
            unknownAuthorLabel = "Unknown author",
            editionLabel = { "Copy $it" },
        )

        // Impossible move at top is rejected before creating a pending move.
        assertNull(
            ShelfReorderState.requestMove(
                books = books,
                bookId = "b1",
                direction = -1,
                firstVisibleIndex = 0,
                firstVisibleOffset = 0,
                visibleIndices = 0..4,
            ),
        )
        // Impossible move at bottom is rejected.
        assertNull(
            ShelfReorderState.requestMove(
                books = books,
                bookId = "b5",
                direction = 1,
                firstVisibleIndex = 0,
                firstVisibleOffset = 0,
                visibleIndices = 0..4,
            ),
        )

        // Move Gamma (3rd) up to 2nd of five.
        val pending = ShelfReorderState.requestMove(
            books = books,
            bookId = "b3",
            direction = -1,
            firstVisibleIndex = 0,
            firstVisibleOffset = 0,
            visibleIndices = 0..4,
        )
        assertNotNull(pending)

        // Unchanged list must NOT confirm or announce a move.
        assertEquals(
            ShelfMoveReconciliation.StillPending,
            ShelfReorderState.reconcileMove(pending!!, books, labels, nextSequence = 1),
        )

        // Once the backing shelf updates, confirmation emits "Second of five" and preserves list position.
        val updatedBooks = listOf(books[0], books[2], books[1], books[3], books[4])
        val reconciled = ShelfReorderState.reconcileMove(pending, updatedBooks, labels, nextSequence = 1)
        assertTrue(reconciled is ShelfMoveReconciliation.Confirmed)
        val confirmed = reconciled as ShelfMoveReconciliation.Confirmed
        assertEquals("Gamma", confirmed.move.bookLabel)
        assertEquals(2, confirmed.move.position)
        assertEquals(5, confirmed.move.total)
        assertEquals("Second of five", confirmed.move.positionText)
        assertEquals(ShelfScrollAdjustment(0, 0), confirmed.scrollAdjustment)

        // If the book disappeared before confirmation, drop pending cleanly with no announcement.
        val withoutMovedBook = books.filterNot { it.id == "b3" }
        assertEquals(
            ShelfMoveReconciliation.Dropped,
            ShelfReorderState.reconcileMove(pending, withoutMovedBook, labels, nextSequence = 2),
        )
    }

    @Test
    fun scrollPlannerPreservesViewportWhenVisibleAndFollowsWhenCrossingEdges() {
        // Moving book 0 down to 1 while 0..4 are visible keeps (0, 0) instead of letting LazyColumn jump to index 1.
        assertEquals(
            ShelfScrollAdjustment(0, 0),
            ShelfReorderScrollPlanner.planAfterMove(
                previousFirstVisibleIndex = 0,
                previousFirstVisibleOffset = 0,
                previousVisibleIndices = 0..4,
                movedToIndex = 1,
                totalCount = 5,
            ),
        )

        // Moving book inside middle of a long list preserves exact pixel offset.
        assertEquals(
            ShelfScrollAdjustment(15, 42),
            ShelfReorderScrollPlanner.planAfterMove(
                previousFirstVisibleIndex = 15,
                previousFirstVisibleOffset = 42,
                previousVisibleIndices = 15..20,
                movedToIndex = 17,
                totalCount = 50,
            ),
        )

        // Moving top visible book up above viewport scrolls up by one to keep it in view.
        assertEquals(
            ShelfScrollAdjustment(14, 0),
            ShelfReorderScrollPlanner.planAfterMove(
                previousFirstVisibleIndex = 15,
                previousFirstVisibleOffset = 10,
                previousVisibleIndices = 15..20,
                movedToIndex = 14,
                totalCount = 50,
            ),
        )

        // Moving bottom visible book down below viewport scrolls down by one to keep it in view.
        assertEquals(
            ShelfScrollAdjustment(16, 0),
            ShelfReorderScrollPlanner.planAfterMove(
                previousFirstVisibleIndex = 15,
                previousFirstVisibleOffset = 0,
                previousVisibleIndices = 15..20,
                movedToIndex = 21,
                totalCount = 50,
            ),
        )
    }

    @Test
    fun disambiguatorDistinguishesIdenticalAndSimilarTitlesWithoutClutteringUniqueOnes() {
        val uniqueBooks = listOf(
            ShelfBookDescriptor("u1", "First Classic", "Author One", 10L),
            ShelfBookDescriptor("u2", "Second Classic", null, 20L),
        )
        val uniqueLabels = ShelfBookDisambiguator.distinguish(
            books = uniqueBooks,
            unknownAuthorLabel = "Unknown author",
            editionLabel = { "Copy $it" },
        )
        assertEquals("First Classic", uniqueLabels.getValue("u1").accessibleLabel)
        assertNull(uniqueLabels.getValue("u1").editionDetail)
        assertFalse(uniqueLabels.getValue("u1").expandTitleLines)
        assertEquals("Second Classic", uniqueLabels.getValue("u2").accessibleLabel)

        val collidingBooks = listOf(
            ShelfBookDescriptor("c1", "Dune", "Frank Herbert", 100L),
            ShelfBookDescriptor("c2", "dune ", "Frank Herbert", 200L),
            ShelfBookDescriptor("c3", "Dune", "Brian Herbert", 300L),
            ShelfBookDescriptor("c4", "Dune", null, 400L),
        )
        val collidingLabels = ShelfBookDisambiguator.distinguish(
            books = collidingBooks,
            unknownAuthorLabel = "Unknown author",
            editionLabel = { "Copy $it" },
        )
        assertEquals("Dune, Frank Herbert, Copy 1", collidingLabels.getValue("c1").accessibleLabel)
        assertEquals("Copy 1", collidingLabels.getValue("c1").editionDetail)
        assertEquals("dune, Frank Herbert, Copy 2", collidingLabels.getValue("c2").accessibleLabel)
        assertEquals("Copy 2", collidingLabels.getValue("c2").editionDetail)
        assertEquals("Dune, Brian Herbert", collidingLabels.getValue("c3").accessibleLabel)
        assertNull(collidingLabels.getValue("c3").editionDetail)
        assertEquals("Dune, Unknown author", collidingLabels.getValue("c4").accessibleLabel)
        assertEquals("Unknown author", collidingLabels.getValue("c4").editionDetail)

        // Stability check: reordering c2 before c1 keeps c1 as Copy 1 and c2 as Copy 2!
        val reorderedLabels = ShelfBookDisambiguator.distinguish(
            books = listOf(collidingBooks[1], collidingBooks[0], collidingBooks[2], collidingBooks[3]),
            unknownAuthorLabel = "Unknown author",
            editionLabel = { "Copy $it" },
        )
        assertEquals("Copy 1", reorderedLabels.getValue("c1").editionDetail)
        assertEquals("Copy 2", reorderedLabels.getValue("c2").editionDetail)

        // Similar long-prefix titles expand title lines and include author when authors differ.
        val similarBooks = listOf(
            ShelfBookDescriptor("s1", "The Complete Chronicles of the Northern Realm: Volume 1", "Author A", 10L),
            ShelfBookDescriptor("s2", "The Complete Chronicles of the Northern Realm: Volume 2", "Author B", 20L),
        )
        val similarLabels = ShelfBookDisambiguator.distinguish(
            books = similarBooks,
            unknownAuthorLabel = "Unknown author",
            editionLabel = { "Copy $it" },
        )
        assertTrue(similarLabels.getValue("s1").expandTitleLines)
        assertTrue(similarLabels.getValue("s2").expandTitleLines)
        assertEquals(
            "The Complete Chronicles of the Northern Realm: Volume 1, Author A",
            similarLabels.getValue("s1").accessibleLabel,
        )
        assertEquals(
            "The Complete Chronicles of the Northern Realm: Volume 2, Author B",
            similarLabels.getValue("s2").accessibleLabel,
        )
    }

    @Test
    fun duplicateShelfNamesGetStableDistinguishingLabels() {
        val unique = ShelfNameDisambiguator.distinguish(
            shelves = listOf(
                ShelfNameDescriptor("s1", "Favorites", 10L),
                ShelfNameDescriptor("s2", "Sci-Fi", 20L),
            ),
            duplicateDetail = { "Shelf $it" },
        )
        assertEquals("Favorites", unique.getValue("s1"))
        assertEquals("Sci-Fi", unique.getValue("s2"))

        val duplicate = ShelfNameDisambiguator.distinguish(
            shelves = listOf(
                ShelfNameDescriptor("s2", "favorites ", 20L),
                ShelfNameDescriptor("s1", "Favorites", 10L),
            ),
            duplicateDetail = { "Shelf $it" },
        )
        assertEquals("Favorites (Shelf 1)", duplicate.getValue("s1"))
        assertEquals("favorites (Shelf 2)", duplicate.getValue("s2"))
    }
}
