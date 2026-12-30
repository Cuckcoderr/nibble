package dev.readonmob.reader.profile

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.epub.CoverShapes
import dev.readonmob.reader.text.ReadingPace
import dev.readonmob.reader.text.TextBookIndex
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Activity for one year, with what its rows need. [ratios] has the cover shapes of the books that show at first. */
internal data class ActivityPage(
    val facts: YearActivity,
    val years: List<Int>,
    val dates: List<FinishDate>,
    val ratios: Map<String, Float>,
)

/**
 * Reads what Profile shows. Nothing here runs until Profile is open, and leaving Profile cancels it. The last result stays,
 * so a page that opens again has something to show at once.
 */
internal class ProfileRecordsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ReaderApplication
    private val dao = app.database.progressDao()
    private val shapes = CoverShapes(::coverFile)

    @Volatile private var lastActivity: ActivityPage? = null

    fun coverFile(bookId: String): File = app.epubImporter.coverFile(bookId)

    /** The last page for [year]. A null year is this one. */
    fun remembered(year: Int?): ActivityPage? = lastActivity?.takeIf { if (year == null) it.facts.isThisYear else it.facts.year == year }

    suspend fun activity(progress: Progress, year: Int?): ActivityPage = withContext(Dispatchers.IO) {
        val preferences = app.readerPreferences
        val learned = if (preferences.contains(ReadingPace.KEY)) ReadingPace.saved(preferences) else null
        val years = ActivityFacts.years(progress.days, progress.today)
        val shown = year?.takeIf { it in years } ?: years.last()
        val records = ActivityRecords(progress.today, progress.zone, progress.days, progress.finishes, progress.goals, dao.booksWithTime(), learned, progress.periods)
        val facts = ActivityFacts.year(shown, records)
        val dates = ActivityFacts.finishDates(
            dao.openReadings(), preferences.getString(LAST_OPENED, null), ReadingPace.saved(preferences), facts.lastWeek, progress.today, ::chapters,
        )
        val seen = dates.map { it.reading.bookId } + facts.books.take(BOOKS_AT_FIRST).map { it.bookId }
        ActivityPage(facts, years, dates, shapes.of(seen)).also { lastActivity = it }
    }

    suspend fun ratios(bookIds: List<String>): Map<String, Float> = shapes.of(bookIds)

    /** Null when the book's text is not on this phone. */
    private fun chapters(bookId: String) = try {
        TextBookIndex(app.epubImporter.indexDirectory(bookId)).chapters().ifEmpty { null }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    companion object {
        const val BOOKS_AT_FIRST = 5
        private const val LAST_OPENED = "last_opened_book"
    }
}
