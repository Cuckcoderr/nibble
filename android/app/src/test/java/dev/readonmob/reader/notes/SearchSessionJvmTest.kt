package dev.readonmob.reader.notes

import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.text.FoundPassage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchSessionJvmTest {
    /** The test decides when each search finds something. */
    private class Source : SearchSource {
        val asked = ArrayList<Pair<String, Set<String>>>()
        val steps = ArrayList<Channel<SearchStep>>()
        var all: BookResults? = null

        override fun search(query: String, opened: Set<String>, marks: Boolean): Flow<SearchStep> {
            asked += query to opened
            return Channel<SearchStep>(Channel.UNLIMITED).also { steps += it }.receiveAsFlow()
        }

        override suspend fun allIn(query: String, bookId: String): BookResults? = all
    }

    private val source = Source()
    private fun TestScope.session() = SearchSession(backgroundScope, source)

    private fun book(id: String, vararg words: Int, more: Boolean = false) =
        BookResults(BookEntity(id, id, null, 100, 1), words.map { FoundPassage(0, it, "$id $it") }, emptyList(), more)

    private fun SearchSession.ids() = state.value.books.map { it.book.id }

    @Test
    fun resultsAppearBookByBookAndAWordTypedLaterNeverShowsOldOnes() = runTest {
        val session = session()
        session.search(" lan ")
        assertEquals("lan" to SearchStage.RUNNING, session.state.value.run { query to stage })
        runCurrent()
        source.steps[0].trySend(SearchStep.InBook(book("a", 1)))
        runCurrent()
        assertEquals(listOf("a"), session.ids())
        assertEquals(SearchStage.RUNNING, session.state.value.stage)

        session.search("lantern")
        assertEquals(emptyList<String>(), session.ids())
        runCurrent()
        source.steps[0].trySend(SearchStep.InBook(book("old", 1)))
        source.steps[1].trySend(SearchStep.InBook(book("b", 2)))
        source.steps[1].trySend(SearchStep.Unreadable("Lost Folio"))
        source.steps[1].close()
        runCurrent()
        assertEquals(listOf("b"), session.ids())
        assertEquals(listOf("Lost Folio"), session.state.value.unreadable)
        assertEquals(SearchStage.DONE, session.state.value.stage)

        session.search("  ")
        assertEquals(SearchState(), session.state.value)
    }

    @Test
    fun aFailedSearchSaysSoAndCanRunAgain() = runTest {
        var fails = true
        val session = SearchSession(backgroundScope, object : SearchSource {
            override fun search(query: String, opened: Set<String>, marks: Boolean) = flow {
                emit(SearchStep.InBook(book("a", 1)))
                if (fails) error("Storage read error")
            }

            override suspend fun allIn(query: String, bookId: String) = null
        })
        session.search("dawn")
        runCurrent()
        assertEquals(SearchStage.FAILED, session.state.value.stage)
        assertEquals("What it found before stays", listOf("a"), session.ids())
        fails = false
        session.refresh()
        runCurrent()
        assertEquals(SearchStage.DONE, session.state.value.stage)
        assertEquals(listOf("a"), session.ids())
    }

    @Test
    fun aRefreshKeepsTheOldResultsUntilTheNewOnesAreComplete() = runTest {
        val session = session()
        session.search("dawn")
        runCurrent()
        source.steps[0].trySend(SearchStep.InBook(book("a", 1)))
        source.steps[0].trySend(SearchStep.InBook(book("b", 1)))
        source.steps[0].close()
        runCurrent()

        session.refresh()
        runCurrent()
        source.steps[1].trySend(SearchStep.InBook(book("b", 1)))
        runCurrent()
        assertEquals(listOf("a", "b"), session.ids())
        assertEquals(SearchStage.DONE, session.state.value.stage)
        source.steps[1].close()
        runCurrent()
        assertEquals(listOf("b"), session.ids())
    }

    @Test
    fun moreInThisBookStaysAfterARefreshAndGoesWithTheWord() = runTest {
        val session = session()
        session.search("dawn")
        runCurrent()
        source.steps[0].trySend(SearchStep.InBook(book("a", 1, 2, 3, more = true)))
        runCurrent()
        source.all = book("a", 1, 2, 3, 4, 5)
        session.showAll("a")
        runCurrent()
        source.steps[0].trySend(SearchStep.InBook(book("b", 1)))
        source.steps[0].close()
        runCurrent()
        assertEquals(listOf(5, 1), session.state.value.books.map { it.passages.size })

        session.refresh()
        session.showAll("b")
        runCurrent()
        assertEquals("dawn" to setOf("a", "b"), source.asked.last())
        session.search("dusk")
        runCurrent()
        assertEquals("dusk" to emptySet<String>(), source.asked.last())
    }

    /** [source], but each "More in this book" waits for its answer. */
    private fun answeredLater(answers: Map<String, CompletableDeferred<BookResults>>) = object : SearchSource by source {
        override suspend fun allIn(query: String, bookId: String) = answers.getValue(bookId).await()
    }

    @Test
    fun moreForTwoBooksThenANewWordShowsNoOldResults() = runTest {
        val answers = mapOf("a" to CompletableDeferred<BookResults>(), "b" to CompletableDeferred())
        val session = SearchSession(backgroundScope, answeredLater(answers))
        session.search("lan")
        runCurrent()
        source.steps[0].trySend(SearchStep.InBook(book("a", 1, more = true)))
        source.steps[0].trySend(SearchStep.InBook(book("b", 1, more = true)))
        source.steps[0].close()
        runCurrent()
        session.showAll("a")
        session.showAll("b")
        runCurrent()

        session.search("lantern")
        runCurrent()
        source.steps[1].trySend(SearchStep.InBook(book("a", 9)))
        source.steps[1].close()
        runCurrent()
        answers.getValue("a").complete(book("a", 1, 2, 3, 4))
        runCurrent()
        assertEquals(listOf("a 9"), session.state.value.books.single().passages.map { it.text })
    }

    @Test
    fun twoTapsForMoreBothShowAllPassages() = runTest {
        val answers = mapOf("a" to CompletableDeferred<BookResults>(), "b" to CompletableDeferred())
        val session = SearchSession(backgroundScope, answeredLater(answers))
        session.search("lan")
        runCurrent()
        source.steps[0].trySend(SearchStep.InBook(book("a", 1, more = true)))
        source.steps[0].trySend(SearchStep.InBook(book("b", 1, more = true)))
        source.steps[0].close()
        runCurrent()
        session.showAll("a")
        session.showAll("b")
        runCurrent()
        answers.getValue("b").complete(book("b", 1, 2, 3))
        answers.getValue("a").complete(book("a", 1, 2, 3, 4))
        runCurrent()
        assertEquals(listOf(4, 3), session.state.value.books.map { it.passages.size })
    }

    @Test
    fun aListItemHoldsUpToThreeResultsSoTheBookBesideThemHasRoom() {
        val page = JournalPage(JournalEntryEntity("j1", "s1", reflection = "sea", position = 0, createdAtMillis = 1, updatedAtMillis = 1), "sea")
        val state = SearchState(
            "sea", listOf(book("a", 1, 2, 3, 4, more = true), book("b", 7)), listOf(JournalResults(JournalSectionEntity("s1", "Days", 0, 1), listOf(page))),
            stage = SearchStage.DONE,
        )
        val items = state.items()
        assertEquals(listOf("book:a:0:1:0", "book:a:0:4:3", "more:a", "book:b:0:7:0", "journal:j1"), items.map { it.key })
        assertEquals(listOf(0, 0, 0, 1, 2), items.map { it.group })
        assertEquals(listOf(true, false, false, true, true), items.map { it.first })
        assertEquals(listOf(false, false, true, true, true), items.map { it.last })
        assertEquals(3, items.first().results.size)
    }

    @Test
    fun passagesAtOneWordStillHaveTheirOwnIdsAndTheSameOnesNextTime() {
        fun state() = SearchState("a", listOf(book("a", 0, 0, 0, 0, more = true)), stage = SearchStage.DONE)
        fun ids(state: SearchState) = state.items().flatMap { item -> item.results.map { it.id } }
        assertEquals("Two results with one id", ids(state()).size, ids(state()).toSet().size)
        assertEquals(ids(state()), ids(state()))
    }

    @Test
    fun aVeryLongQueryIsSearchedByItsFirst200Letters() = runTest {
        val session = session()
        session.search("  " + "a".repeat(70_000))
        runCurrent()
        assertEquals("a".repeat(200), source.asked.single().first)
        assertEquals("a".repeat(200), session.state.value.query)
    }

    @Test
    fun aLongTextStartsWhereTheWordsAre() {
        val accented = "A long day ended in the square. We finally found a quiet cafe\u0301"
        assertEquals("\u2026We finally found a quiet cafe\u0301", accented.startingNear("caf\u00e9", accented.lastIndex))
        val near = "The sea was calm."
        assertEquals(near, near.startingNear("sea", 90))
        val far = "One thing after another happened that day, and nobody said a word. ".repeat(3) + "Then at last we all saw the sea, quite calm."
        assertEquals("…Then at last we all saw the sea, quite calm.", far.startingNear("sea", 90))
    }
}
