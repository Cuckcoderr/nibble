package dev.readonmob.reader.profile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.ApprovedPictures
import dev.readonmob.reader.data.BookName
import dev.readonmob.reader.data.FinishedRunRow
import dev.readonmob.reader.data.GoalRevisionEntity
import dev.readonmob.reader.data.GoalTypeIds
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.library.BookMark
import dev.readonmob.reader.library.PaperTab
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

private const val DAY = 86_400_000L
private const val JANE = "jane-eyre"

/** The nine approved pictures of Profile, with the content of the boards that drew them. See [ApprovedPictures]. */
class ProfileApprovedPicturesTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    private val pictures by lazy { ApprovedPictures(ui) }
    private var shown by mutableStateOf<@Composable () -> Unit>({})
    private val today = LocalDate.of(2026, 12, 22).toEpochDay()

    /** One earlier day, because the board's reader can go back to 2025. */
    private val days = YEAR.mapIndexedNotNull { i, minutes ->
        if (minutes == 0) null else ReadingActivityDayEntity(LocalDate.of(2026, 1, 1).toEpochDay() + i, minutes * 60_000L, minutes * 230)
    }.let { listOf(ReadingActivityDayEntity(LocalDate.of(2025, 6, 1).toEpochDay(), 60_000L, 230)) + it }

    private fun finish(book: String, title: String, author: String, from: LocalDate, to: LocalDate, minutes: Int): FinishedRunRow =
        FinishedRunRow("run-$book", book, from.toEpochDay() * DAY, to.toEpochDay() * DAY, minutes * 60_000L, title, author, ApprovedPictures.words(book))

    private fun day(month: Int, day: Int): LocalDate = LocalDate.of(2026, month, day)

    private val runs: List<FinishedRunRow> = listOf(
        finish("anna-karenina", "Anna Karenina", "Leo Tolstoy", day(8, 10), day(11, 28), 1500),
        finish("the-great-gatsby", "The Great Gatsby", "F. Scott Fitzgerald", day(9, 10), day(9, 24), 210),
        finish("the-age-of-innocence", "The Age of Innocence", "Edith Wharton", day(8, 1), day(9, 1), 420),
        finish("persuasion", "Persuasion", "Jane Austen", day(7, 1), day(7, 28), 360),
        finish(JANE, "Jane Eyre", "Charlotte Bront\u00eb", day(5, 5), day(6, 22), 780),
        finish("the-call-of-the-wild", "The Call of the Wild", "Jack London", day(3, 10), day(3, 20), 150),
        finish("middlemarch", "Middlemarch", "George Eliot", day(1, 3), day(3, 9), 1380),
    )

    private fun goal(type: String, target: Int) = GoalRevisionEntity(type, type, type, target, today - 400, zoneId = "UTC", createdAtMillis = 0)

    private val progress = Progress(
        today, ZoneOffset.UTC, days, ReadingRecords.classifyFinishes(runs),
        listOf(goal(GoalTypeIds.DAILY_TIME, 20), goal(GoalTypeIds.WEEKLY_DAYS, 5), goal(GoalTypeIds.ANNUAL_BOOKS, 10)),
        emptyList(), today * DAY + DAY / 2,
    )

    private val emma = OpenReading("emma", "Emma", "Jane Austen", 160_000, today * DAY - 9 * DAY, 90 * 60_000L, 115_000)
    private val lighthouse = OpenReading("to-the-lighthouse", "To the Lighthouse", "Virginia Woolf", 70_000, today * DAY - 5 * DAY, 90 * 60_000L, 30_800)
    private val books = KeptFacts.finishedBooks(progress.finishes)
    private val ratios by lazy { runBlocking { ApprovedPictures.ratios(books.map { it.bookId } + listOf("emma", "to-the-lighthouse")) } }

    private val tabs: Map<String, List<PaperTab>> = mapOf(
        "anna-karenina" to tabs(.01f to "sky", .2f to "rose", .33f to "rose", .52f to "sage", .78f to "lilac", .93f to "sky"),
        "the-great-gatsby" to tabs(.03f to "honey", .5f to "sky", .97f to "honey"),
        "the-age-of-innocence" to tabs(.3f to "lilac", .68f to "rose"),
        "persuasion" to tabs(.12f to "sage", .88f to "rose"),
        JANE to tabs(.005f to "sky", .238f to "honey", .557f to "honey", .907f to "rose", .99f to "rose"),
        "the-call-of-the-wild" to tabs(.6f to "sage"),
        "middlemarch" to tabs(.02f to "honey", .24f to "lilac", .41f to "lilac", .7f to "sky", .995f to "honey"),
    )

    private fun tabs(vararg marks: Pair<Float, String>): List<PaperTab> = marks.map { (at, color) -> PaperTab(at, color) }

    private val meanings = mapOf(
        "sanguine" to "Cheerful and hopeful", "propitious" to "Likely to turn out well", "sagacity" to "Good judgment", "reticule" to "A small bag with a drawstring",
    )

    /** The newest saved word comes first in Kept, so these three keep the drawn order. */
    private val newest = listOf("reticule", "sagacity", "sanguine")
    private val records = MET.keys.map { word ->
        VocabularyEntity(word, word, "en", null, meanings[word] ?: "Meaning", JANE, 400, 1L + newest.indexOf(word))
    }
    private val entries = WordCounts.entries(records)
    private val names = (books.map { BookName(it.bookId, it.title, it.author, it.words) } + BookName("emma", "Emma", "Jane Austen", 160_000)).associateBy { it.bookId }
    private val saved by lazy {
        val counts = MET.mapValues { (word, times) ->
            WordCount(
                times, Met.Times(times, 3), if (word in newest) Ahead("emma", 1, nearTheEnd = word == "sanguine") else null,
                if (word == "sanguine") SENTENCES.keys.map { WordPlace(it, 400) } else listOf(WordPlace(JANE, 400)),
            )
        }
        SavedWords(entries, counts, MET.keys, books = names, widths = WordWidths(createFontFamilyResolver(InstrumentationRegistry.getInstrumentation().targetContext)))
    }
    private val words = WordActions(
        {}, { _, _ -> },
        { word, most ->
            saved.counts.getValue(word.key).sentences.take(most).map { place ->
                val text = SENTENCES.getValue(place.bookId)
                val at = text.indexOf("sanguine")
                FoundSentence(place, names.getValue(place.bookId), WordSentence(text, at, at + "sanguine".length))
            }
        },
        ApprovedPictures::cover, ApprovedPictures::ratios,
    )

    @Test
    fun savePictures() {
        pictures.start()
        ui.setContent { pictures.Screen { shown() } }
        activityAndKept()
        finishedBookAndWord()
        wordsAndGoals()
    }

    private fun show(content: @Composable () -> Unit) = ui.runOnIdle { shown = content }

    private fun showTab(content: @Composable (PaddingValues) -> Unit) = show { pictures.Tab(AppDestination.PROFILE, content) }

    private fun showPage(content: @Composable () -> Unit) = show { pictures.Tab(null) { content() } }

    private fun activityAndKept() {
        val facts = ActivityFacts.year(2026, ActivityRecords(today, ZoneOffset.UTC, days, progress.finishes, progress.goals, booksWithTime = 9, speed = 230.0))
        val dates = listOf(FinishDate(emma, 195, day(12, 29).toEpochDay()), FinishDate(lighthouse, 170, day(12, 28).toEpochDay()))
        val page = ActivityPage(facts, ActivityFacts.years(days, today), dates, ratios)
        val kept = KeptPage(KeptPassage(JANE, 100, "I am no bird; and no net ensnares me", day(6, 2).toEpochDay(), HighlightMarker.HONEY, "Jane Eyre"), books, tabs, ratios, allRatios = true)
        // The saved words switch on the row "Saved words", which the owner agreed to and the picture does not have.
        val state = ProfileUiState(
            progress = progress, vocabulary = records.map { SavedVocabularyItem(it, null) },
            savedVocabularyKeys = records.mapTo(mutableSetOf()) { VocabularySaveKey(it.word, "en", it.definition, it.bookId, it.startWord) },
        )
        val keptActions = KeptActions(KeptBookActions(ApprovedPictures::cover, {}, {}), ApprovedPictures::ratios, { _, _ -> }, {}, {})
        val pages = ProfilePages()
        showTab { padding ->
            ProfileScreen(
                state, pages, padding, page, ActivityActions({}, {}, ApprovedPictures::cover, ApprovedPictures::ratios), {}, {},
                { list -> KeptTab(kept, saved, state, list, keptActions) },
            ) { _, _ -> }
        }
        pictures.save("13-profile-activity", 2466.7f)
        ui.onNodeWithText("Kept").performClick()
        pictures.save("13-profile-kept", 1160f)
    }

    private fun finishedBookAndWord() {
        val drawn = listOf(
            Triple("There was no possibility of taking a walk that day.", HighlightMarker.SKY, "Mood"), Triple("women feel just as men feel", HighlightMarker.HONEY, "Freedom"),
            Triple("I am no bird; and no net ensnares me", HighlightMarker.HONEY, "Freedom"), Triple("I would always rather be happy than dignified", HighlightMarker.ROSE, "Love"),
            Triple("Reader, I married him.", HighlightMarker.ROSE, "Love"),
        )
        val marks = drawn.mapIndexed { i, (_, color, category) ->
            FinishedMark(BookMark("$i", i, HighlightEntity("$i", "$i", JANE, i, i + 1, 0, 0, 0, 0, 0, 9, color.id, null, 1, 1), null), color, category)
        }
        val pagesInJournal = List(2) { JournalEntryEntity("j$it", "days", bookId = JANE, reflection = "A page", position = it, createdAtMillis = 1, updatedAtMillis = 1) }
        val text = { mark: BookMark -> drawn[mark.id.toInt()].first }
        val page = FinishedPage(
            books.single { it.bookId == JANE }, LastReading(day(5, 5).toEpochDay(), day(6, 22).toEpochDay(), 780 * 60_000L, 1), ratios[JANE], tabs.getValue(JANE),
            marks, listOf("sanguine", "propitious").map { word -> entries.single { it.key == word } }, pagesInJournal, readingAgain = false,
        )
        showTab { FinishedBookPage(page, today, it, {}, FinishedActions(ApprovedPictures::cover, text, { mark -> text(mark) }, { _, _ -> }, {}, {}, {})) }
        pictures.save("14-finished-book", 1348f)
        showTab { OneWordPage(entries.single { word -> word.key == "sanguine" }, saved, false, it, {}, {}, {}, words) }
        pictures.save("15-one-word", 916f)
    }

    private fun wordsAndGoals() {
        showPage { WordsPage(saved, {}, words) }
        pictures.save("16-words-page")
        ui.onNodeWithText("sanguine").performClick()
        pictures.save("16-words-page-open")
        showPage { GoalsPage(progress, {}, { true }, ApprovedPictures::cover, ApprovedPictures::ratios) }
        pictures.save("25-goals")
    }

    private companion object {
        /** Minutes for each day of 2026 up to 22 December. The board's own search made them, so every total fits the picture. */
        val YEAR = ("32 22 25 0 0 24 0 29 23 57 64 25 0 27 0 24 0 76 0 31 0 22 21 0 0 29 28 0 23 18 0 61 0 0 22 0 22 0 0 41 40 26 30 0 30 " +
            "0 36 37 24 33 0 51 59 28 0 0 0 19 41 51 0 18 20 19 0 21 31 15 0 17 0 12 0 30 0 29 0 17 0 25 40 18 21 22 0 10 34 0 13 17 " +
            "0 0 13 35 33 0 0 12 16 9 32 0 0 14 13 18 0 28 31 16 0 23 16 0 34 26 0 17 15 19 13 0 21 0 18 19 0 11 28 31 18 15 14 10 14 " +
            "31 25 21 23 12 21 10 20 22 15 11 0 10 8 20 19 17 35 24 26 0 42 62 18 21 34 35 0 54 46 0 0 23 0 14 0 0 0 37 32 27 21 30 0 26 " +
            "36 0 15 0 0 41 15 0 0 0 0 42 50 23 22 13 0 0 32 32 0 21 14 29 0 33 39 26 30 23 22 18 31 58 14 0 29 0 0 0 42 25 0 0 33 " +
            "0 26 37 0 31 28 0 0 36 51 26 32 27 21 0 28 25 0 21 18 0 0 61 33 30 0 20 40 20 30 67 0 0 37 40 0 32 0 0 0 0 0 18 49 0 " +
            "0 0 24 15 0 24 29 16 17 11 17 0 19 16 8 16 12 9 9 19 20 14 15 14 19 12 17 32 11 20 9 0 0 0 0 0 0 0 0 13 45 43 24 17 15 " +
            "0 0 47 22 0 17 21 27 0 0 0 12 17 13 10 9 13 11 14 18 26 0 0 38 47 15 21 20 0 25 31 44 12 22 24 41 0 35 52 18 22").split(' ').map(String::toInt)
        val MET = linkedMapOf(
            "approbation" to 26, "ardent" to 41, "convey" to 52, "countenance" to 85, "cupidity" to 5, "inscrutable" to 7, "languid" to 13,
            "perdition" to 7, "physiognomy" to 14, "propitious" to 5, "reticule" to 4, "sagacity" to 2, "sanguine" to 9, "vex" to 39,
        )
        val SENTENCES = linkedMapOf(
            JANE to "I know that had I been a sanguine, brilliant, careless, exacting, handsome, romping child",
            "persuasion" to "His sanguine temper, and fearlessness of mind, operated very differently on her.",
            "emma" to "I would not have you too sanguine",
        )
    }
}
