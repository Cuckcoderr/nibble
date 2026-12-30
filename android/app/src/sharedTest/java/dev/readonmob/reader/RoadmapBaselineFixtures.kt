package dev.readonmob.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteCategoryEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.text.TextBookIndex
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * Reusable synthetic stage 0.1 fixtures for Read on Mob roadmap baselines and regression tests.
 * All titles, prose, notes, journal writing, and covers are invented test data (zero private data).
 */
internal object RoadmapBaselineFixtures {
    const val REPEATED_PHRASE = "amber glass compass"
    const val REPEATED_BOOK_TITLE = "Harbor Lanterns"
    const val REPEATED_BOOK_AUTHOR = "Clara Vermeer"
    const val SECOND_EDITION_TITLE = "Harbor Lanterns"
    const val SECOND_EDITION_AUTHOR = "Clara Vermeer (Revised 1928)"
    const val MISSING_COVER_TITLE = "Field Notes on Tidal Flats"
    const val MISSING_COVER_AUTHOR = "M. H. Corwin"
    const val LONG_BOOK_TITLE =
        "The Atlas of Quiet Harbors and Uncharted Estuaries: A Complete Coastal Survey"
    const val LONG_BOOK_AUTHOR = "Prof. Eleanor Vance-Whitmore"
    const val MARKED_PAGE_BREAK_LABEL = "Page 14"
    const val TOTAL_LIBRARY_BOOKS = 100

    const val REPEATED_PARAGRAPH_TEXT =
        "Nora kept the amber glass compass beside the ledger while wind rattled the shutters, " +
            "then lifted the amber glass compass toward the window."

    const val LONG_SENTENCE_TEXT =
        "Although the winter fog had settled over the outer breakwater before dusk and obscured " +
            "every distant marker along the curving granite pier, the watchkeeper remained at the " +
            "narrow casement tracing each faint ripple on the black harbor water until the ferry " +
            "bell sounded three slow notes across the channel and reminded every listener ashore " +
            "that the night crossing had finally begun without losing its bearings in the rising mist."

    const val CHAPTER_TWO_REPEATED_PARAGRAPH =
        "At dawn she checked the amber glass compass again on the wet timber steps before walking down to the ferry slip."

    const val UNLINKED_JOURNAL_REFLECTION =
        "Free entry without source link: the amber glass compass motif feels calmer after rereading the storm sequence."

    const val LINKED_JOURNAL_REFLECTION =
        "Linked reflection: notice how the amber glass compass links the interior ledger scene to the morning ferry."

    data class PhraseOccurrence(
        val occurrenceNumber: Int,
        val chapterIndex: Int,
        val chapterTitle: String?,
        val blockText: String,
        val charStart: Int,
        val charEndExclusive: Int,
        val startWord: Int,
        val endWordExclusive: Int,
    )

    data class SeededRoadmapLibrary(
        val repeatedPhraseBook: BookEntity,
        val secondEditionBook: BookEntity,
        val missingCoverBook: BookEntity,
        val longBook: BookEntity,
        val totalBookCount: Int,
        val missingCoverCount: Int,
        val shelves: List<ShelfEntity>,
        val categories: List<NoteCategoryEntity>,
        val notes: List<NoteEntity>,
        val bookmarks: List<BookmarkEntity>,
        val journalSections: List<JournalSectionEntity>,
        val journalEntries: List<JournalEntryEntity>,
        val unlinkedJournalEntry: JournalEntryEntity,
        val linkedJournalEntry: JournalEntryEntity,
    )

    /**
     * Small reflowable test book with:
     * - two chapters and headings (h1, h2)
     * - the invented phrase twice in one paragraph (Chapter 1) and once after a chapter break (Chapter 2)
     * - a marked page break ("Page 14")
     * - a single >65-word sentence
     * - embedded portrait cover art
     */
    fun createRepeatedPhraseEpub(directory: File, fileName: String = "roadmap-harbor-lanterns-ed1.epub"): File {
        val ch0Body = """
            <h1>The Bell Buoy</h1>
            <p>$REPEATED_PARAGRAPH_TEXT</p>
            <span epub:type="pagebreak" role="doc-pagebreak" title="$MARKED_PAGE_BREAK_LABEL" aria-label="$MARKED_PAGE_BREAK_LABEL">14</span>
            <h2>The Long Watch</h2>
            <p>$LONG_SENTENCE_TEXT</p>
            <p>Lantern oil stayed warm on the sill while gulls circled above the stone jetty.</p>
        """.trimIndent()

        val ch1Body = """
            <h1>Fog Across the Pier</h1>
            <p>$CHAPTER_TWO_REPEATED_PARAGRAPH</p>
            <p>Salt dried along the rail as the first morning boat cleared the headland and turned toward open water.</p>
        """.trimIndent()

        return writeCoverEpub(
            directory = directory,
            name = fileName,
            title = REPEATED_BOOK_TITLE,
            creator = REPEATED_BOOK_AUTHOR,
            identifier = "urn:roadmap:harbor-lanterns:edition-1",
            chapters = listOf(
                "The Bell Buoy" to ch0Body,
                "Fog Across the Pier" to ch1Body,
            ),
            coverBytes = syntheticCoverPng(
                width = 240,
                height = 360,
                background = Color.rgb(18, 61, 64),
                accent = Color.rgb(231, 193, 123),
                band = Color.rgb(98, 183, 180),
            ),
        )
    }

    /**
     * Second edition sharing the exact title "Harbor Lanterns" with distinct EPUB bytes (and SHA-256 ID).
     */
    fun createSecondEditionEpub(directory: File, fileName: String = "roadmap-harbor-lanterns-ed2.epub"): File {
        val ch0Body = """
            <h1>Editor’s Preface (Revised Edition)</h1>
            <p>This revised printing restores the original coastal appendices and adds tidal tables from the outer lighthouse.</p>
            <p>Harbor lanterns mark every channel bend between the shoals and the granite quay.</p>
        """.trimIndent()
        val ch1Body = """
            <h1>The Bell Buoy (Annotated)</h1>
            <p>Calm swells carried the brass bell tone across the cove while mist lifted from the cedar pilings.</p>
        """.trimIndent()

        return writeCoverEpub(
            directory = directory,
            name = fileName,
            title = SECOND_EDITION_TITLE,
            creator = SECOND_EDITION_AUTHOR,
            identifier = "urn:roadmap:harbor-lanterns:edition-2",
            chapters = listOf(
                "Editor’s Preface (Revised Edition)" to ch0Body,
                "The Bell Buoy (Annotated)" to ch1Body,
            ),
            coverBytes = syntheticCoverPng(
                width = 280,
                height = 360,
                background = Color.rgb(148, 64, 44),
                accent = Color.rgb(245, 221, 173),
                band = Color.rgb(212, 126, 74),
            ),
        )
    }

    /**
     * Reflowable test book intentionally omitting cover artwork to exercise fallback cover rendering.
     */
    fun createMissingCoverEpub(directory: File, fileName: String = "roadmap-missing-cover.epub"): File {
        val ch0Body = """
            <h1>Low Water Transects</h1>
            <p>At spring low tide the mudflats expose ribbed sandbars, eelgrass ribbons, and narrow drainage channels.</p>
            <p>Each wooden stake along the survey line records sediment drift across four seasons of storms.</p>
        """.trimIndent()
        val ch1Body = """
            <h1>Salt Marsh Margins</h1>
            <p>Cordgrass borders the upper bench where brackish creeks pause before returning to the bay.</p>
        """.trimIndent()

        return writeCoverEpub(
            directory = directory,
            name = fileName,
            title = MISSING_COVER_TITLE,
            creator = MISSING_COVER_AUTHOR,
            identifier = "urn:roadmap:tidal-flats:no-cover",
            chapters = listOf(
                "Low Water Transects" to ch0Body,
                "Salt Marsh Margins" to ch1Body,
            ),
            coverBytes = null,
        )
    }

    /**
     * Multi-chapter long book with a long title and wide (mismatched aspect ratio) cover image.
     */
    fun createLongBookEpub(
        directory: File,
        fileName: String = "roadmap-long-coastal-atlas.epub",
        chapterCount: Int = 12,
        paragraphsPerChapter: Int = 6,
    ): File {
        val chapters = (1..chapterCount).map { chapterNum ->
            val heading = "Survey $chapterNum: Outer Soundings and Anchorage Notes"
            val paragraphs = (1..paragraphsPerChapter).joinToString("\n") { p ->
                val sentenceA = numberedSentence("survey${chapterNum}p${p}a", 24)
                val sentenceB = numberedSentence("survey${chapterNum}p${p}b", 26)
                "<p>$sentenceA $sentenceB</p>"
            }
            heading to "<h1>$heading</h1>\n$paragraphs"
        }

        return writeCoverEpub(
            directory = directory,
            name = fileName,
            title = LONG_BOOK_TITLE,
            creator = LONG_BOOK_AUTHOR,
            identifier = "urn:roadmap:coastal-atlas:long-v1",
            chapters = chapters,
            coverBytes = syntheticCoverPng(
                width = 360,
                height = 240,
                background = Color.rgb(32, 56, 84),
                accent = Color.rgb(227, 188, 103),
                band = Color.rgb(66, 118, 148),
            ),
        )
    }

    /**
     * Locates every exact occurrence of [phrase] in the EpubIndexer JSON output, returning
     * ground-truth source word bounds `[startWord, endWordExclusive)` for each occurrence.
     */
    fun findPhraseOccurrencesInIndex(indexDirectory: File, phrase: String): List<PhraseOccurrence> {
        val bookIndex = TextBookIndex(indexDirectory)
        val chapters = bookIndex.chapters()
        val results = mutableListOf<PhraseOccurrence>()
        var occurrenceCounter = 0

        for (chapter in chapters) {
            val sectionFile = File(indexDirectory, chapter.blocksFile)
            JsonReader(sectionFile.bufferedReader()).use { reader ->
                reader.beginArray()
                while (reader.hasNext()) {
                    val block = readIndexedBlock(reader)
                    if (block.text.isEmpty() || block.wordSpans.isEmpty()) continue
                    var searchFrom = 0
                    while (true) {
                        val hitStart = block.text.indexOf(phrase, startIndex = searchFrom, ignoreCase = true)
                        if (hitStart < 0) break
                        val hitEnd = hitStart + phrase.length
                        val firstWordIndex = block.wordSpans.indexOfFirst { (_, endChar) -> endChar > hitStart }
                        val lastWordIndex = block.wordSpans.indexOfLast { (startChar, _) -> startChar < hitEnd }
                        if (firstWordIndex >= 0 && lastWordIndex >= firstWordIndex) {
                            occurrenceCounter++
                            results.add(
                                PhraseOccurrence(
                                    occurrenceNumber = occurrenceCounter,
                                    chapterIndex = chapter.index,
                                    chapterTitle = chapter.title,
                                    blockText = block.text,
                                    charStart = hitStart,
                                    charEndExclusive = hitEnd,
                                    startWord = block.wordStart + firstWordIndex,
                                    endWordExclusive = block.wordStart + lastWordIndex + 1,
                                ),
                            )
                        }
                        searchFrom = hitStart + 1
                    }
                }
                reader.endArray()
            }
        }
        return results
    }

    /**
     * Seeds a complete, deterministic 100-book mixed library, named shelves, populated notes,
     * bookmarks, journal (linked + unlinked entries), vocabulary and reading activity.
     */
    suspend fun seedRoadmapBaselineLibrary(
        dao: ReaderDao,
        importer: EpubImporter,
        epubStagingDir: File,
        baseTimeMillis: Long = 1_766_000_000_000L,
    ): SeededRoadmapLibrary {
        epubStagingDir.mkdirs()

        // 1. Seed 96 synthetic mixed-library catalog records FIRST so their importedAtMillis is older,
        // keeping our 4 primary real EPUB fixtures right at the top of "Currently reading" on launch.
        val syntheticBookIds = mutableListOf<String>()
        var missingCoverCount = 1 // Accounts for createMissingCoverEpub below.
        val coverPalette = listOf(
            Triple(Color.rgb(22, 68, 56), Color.rgb(232, 204, 146), 240 to 360),
            Triple(Color.rgb(112, 54, 48), Color.rgb(240, 224, 196), 300 to 360),
            Triple(Color.rgb(42, 64, 92), Color.rgb(214, 186, 128), 360 to 270),
            Triple(Color.rgb(84, 52, 81), Color.rgb(235, 198, 144), 220 to 360),
            Triple(Color.rgb(64, 88, 56), Color.rgb(245, 232, 200), 260 to 360),
        )
        val syntheticTitles = listOf(
            "Salt & Timber",
            "Salt & Timber", // Intentional second same-title synthetic pair in catalog.
            "Letters from the Northern Lighthouse",
            "The Quiet Chartmaker’s Almanac of Winter Channels and Deep Soundings",
            "Winter Tides",
            "Notes from an Island Observatory",
            "Stone Breakwaters of the North Coast",
            "A Field Handbook of Rain, Driftwood, and Shorebirds",
        )

        val syntheticCount = TOTAL_LIBRARY_BOOKS - 4
        for (i in 1..syntheticCount) {
            val id = sha256Hex("roadmap-baseline-synthetic-book-$i")
            val baseTitle = syntheticTitles[(i - 1) % syntheticTitles.size]
            val title = if (i <= 2) baseTitle else "$baseTitle · Vol. $i"
            val author = if (i % 9 == 0) null else "Synthetic Author ${((i - 1) % 18) + 1}"
            val wordCount = 1_200 + (i * 185)
            val importedAt = baseTimeMillis - ((syntheticCount - i + 10) * 60_000L)
            dao.addBook(
                BookEntity(
                    id = id,
                    title = title,
                    author = author,
                    wordCount = wordCount,
                    importedAtMillis = importedAt,
                ),
            )
            syntheticBookIds.add(id)

            // Leave ~25% without covers to exercise missing-cover fallback across a large library.
            val hasCover = (i % 4 != 0)
            if (hasCover) {
                val (bg, accent, dims) = coverPalette[i % coverPalette.size]
                val coverFile = importer.coverFile(id)
                coverFile.parentFile?.mkdirs()
                coverFile.writeBytes(syntheticCoverPng(dims.first, dims.second, bg, accent, accent))
            } else {
                missingCoverCount++
            }
        }

        // 2. Import the 4 real reflowable EPUB fixtures (order: long, missing-cover, edition-2, repeated-phrase)
        // so "Harbor Lanterns" Ed. 1 + Ed. 2, missing cover, and long book appear first in Library.
        val longEpub = createLongBookEpub(epubStagingDir)
        val missingCoverEpub = createMissingCoverEpub(epubStagingDir)
        val secondEditionEpub = createSecondEditionEpub(epubStagingDir)
        val repeatedEpub = createRepeatedPhraseEpub(epubStagingDir)

        importer.importBook(Uri.fromFile(longEpub)) {}
        importer.importBook(Uri.fromFile(missingCoverEpub)) {}
        importer.importBook(Uri.fromFile(secondEditionEpub)) {}
        importer.importBook(Uri.fromFile(repeatedEpub)) {}

        val allBooks = dao.allBooks()
        val repeatedBook = allBooks.first { it.title == REPEATED_BOOK_TITLE && it.author == REPEATED_BOOK_AUTHOR }
        val secondEditionBook = allBooks.first { it.title == SECOND_EDITION_TITLE && it.author == SECOND_EDITION_AUTHOR }
        val missingCoverBook = allBooks.first { it.title == MISSING_COVER_TITLE }
        val longBook = allBooks.first { it.title == LONG_BOOK_TITLE }

        // 3. Create active runs, finished runs, and named shelves across the mixed library.
        val activeRunRepeated = ReadingRunEntity(
            id = deterministicUuid("run-repeated-active"),
            bookId = repeatedBook.id,
            startedAtMillis = baseTimeMillis - 86_400_000L,
            finishedAtMillis = null,
            resumeWord = 0,
            activeMillis = 420_000L,
        )
        dao.addRun(activeRunRepeated)
        dao.addWordCredit(activeRunRepeated.id, 0, minOf(26, repeatedBook.wordCount))

        val activeRunMissingCover = ReadingRunEntity(
            id = deterministicUuid("run-missing-cover-active"),
            bookId = missingCoverBook.id,
            startedAtMillis = baseTimeMillis - 172_800_000L,
            finishedAtMillis = null,
            resumeWord = minOf(12, missingCoverBook.wordCount - 1),
            activeMillis = 300_000L,
        )
        dao.addRun(activeRunMissingCover)
        dao.addWordCredit(activeRunMissingCover.id, 0, minOf(20, missingCoverBook.wordCount))

        val activeRunLong = ReadingRunEntity(
            id = deterministicUuid("run-long-active"),
            bookId = longBook.id,
            startedAtMillis = baseTimeMillis - 259_200_000L,
            finishedAtMillis = null,
            resumeWord = minOf(420, longBook.wordCount - 1),
            activeMillis = 1_800_000L,
        )
        dao.addRun(activeRunLong)
        dao.addWordCredit(activeRunLong.id, 0, minOf(450, longBook.wordCount))

        // Mark 24 synthetic books as finished (some finished twice for rereads).
        val finishedSyntheticIds = syntheticBookIds.take(24)
        finishedSyntheticIds.forEachIndexed { idx, bookId ->
            val finishedAt = baseTimeMillis - ((idx + 1) * 86_400_000L)
            val runId = deterministicUuid("run-finished-$idx")
            dao.addRun(
                ReadingRunEntity(
                    id = runId,
                    bookId = bookId,
                    startedAtMillis = finishedAt - 3_600_000L,
                    finishedAtMillis = finishedAt,
                    resumeWord = 100,
                    activeMillis = 3_600_000L,
                ),
            )
            if (idx < 3) {
                dao.addRun(
                    ReadingRunEntity(
                        id = deterministicUuid("run-reread-$idx"),
                        bookId = bookId,
                        startedAtMillis = finishedAt + 10_000L,
                        finishedAtMillis = finishedAt + 2_400_000L,
                        resumeWord = 200,
                        activeMillis = 2_400_000L,
                    ),
                )
            }
        }

        // Shelves
        val shelfCoastal = dao.createShelf("Coastal Classics", baseTimeMillis - 500_000L, deterministicUuid("shelf-coastal"))
        val shelfLong = dao.createShelf("Long Reads", baseTimeMillis - 400_000L, deterministicUuid("shelf-long"))
        val shelfField = dao.createShelf("Field Guides", baseTimeMillis - 300_000L, deterministicUuid("shelf-field"))
        val shelves = listOf(shelfCoastal, shelfLong, shelfField)

        finishedSyntheticIds.take(6).forEach { dao.setBookShelves(it, setOf(shelfCoastal.id)) }
        finishedSyntheticIds.drop(6).take(6).forEach { dao.setBookShelves(it, setOf(shelfLong.id)) }
        finishedSyntheticIds.drop(12).take(6).forEach { dao.setBookShelves(it, setOf(shelfField.id)) }
        // Remaining 6 finished books stay in unshelved Finished.

        // 4. Populate Note Categories, Notes, and Bookmarks.
        val catMotifs = dao.createNoteCategory("Motifs", ReaderTokens.categoryPaletteArgb[0], baseTimeMillis - 200_000L, deterministicUuid("cat-motifs"))
        val catPassages = dao.createNoteCategory("Passages", ReaderTokens.categoryPaletteArgb[1], baseTimeMillis - 190_000L, deterministicUuid("cat-passages"))
        val catQuestions = dao.createNoteCategory("Questions", ReaderTokens.categoryPaletteArgb[2], baseTimeMillis - 180_000L, deterministicUuid("cat-questions"))
        val categories = listOf(catMotifs, catPassages, catQuestions)

        val noteRepeated = NoteEntity(
            id = deterministicUuid("note-repeated-1"),
            bookId = repeatedBook.id,
            startWord = 0,
            endWordExclusive = minOf(26, repeatedBook.wordCount),
            excerpt = REPEATED_PHRASE,
            body = "Baseline note anchored to slide bounds for the repeated amber glass compass phrase.",
            createdAtMillis = baseTimeMillis - 120_000L,
            updatedAtMillis = baseTimeMillis - 120_000L,
            categoryId = catMotifs.id,
            starred = true,
            isQuote = true,
        )
        val noteLong = NoteEntity(
            id = deterministicUuid("note-long-1"),
            bookId = longBook.id,
            startWord = 10,
            endWordExclusive = 30,
            excerpt = "Survey1p1a word2 word3 word4 word5.",
            body = "Dense coastal sounding notation — check how long book title wraps in Notes header.",
            createdAtMillis = baseTimeMillis - 110_000L,
            updatedAtMillis = baseTimeMillis - 110_000L,
            categoryId = catPassages.id,
            starred = false,
            isQuote = true,
        )
        val noteMissing = NoteEntity(
            id = deterministicUuid("note-missing-1"),
            bookId = missingCoverBook.id,
            startWord = 0,
            endWordExclusive = minOf(20, missingCoverBook.wordCount),
            excerpt = "At spring low tide the mudflats expose ribbed sandbars, eelgrass ribbons, and narrow drainage channels.",
            body = "Missing cover book note to verify source header fallback thumbnail.",
            createdAtMillis = baseTimeMillis - 100_000L,
            updatedAtMillis = baseTimeMillis - 100_000L,
            categoryId = catQuestions.id,
            starred = true,
            isQuote = false,
        )
        val noteSecondEdition = NoteEntity(
            id = deterministicUuid("note-ed2-1"),
            bookId = secondEditionBook.id,
            startWord = 0,
            endWordExclusive = minOf(18, secondEditionBook.wordCount),
            excerpt = "This revised printing restores the original coastal appendices.",
            body = "Second edition note — shares the Harbor Lanterns title with edition 1.",
            createdAtMillis = baseTimeMillis - 90_000L,
            updatedAtMillis = baseTimeMillis - 90_000L,
            categoryId = catPassages.id,
            starred = false,
            isQuote = false,
        )
        val notes = listOf(noteRepeated, noteLong, noteMissing, noteSecondEdition)
        notes.forEach { dao.addNote(it) }

        val bm1 = BookmarkEntity(
            id = deterministicUuid("bm-repeated-1"),
            bookId = repeatedBook.id,
            wordOffset = 0,
            label = "Opening bell buoy paragraph",
            createdAtMillis = baseTimeMillis - 85_000L,
        )
        val bm2 = BookmarkEntity(
            id = deterministicUuid("bm-long-1"),
            bookId = longBook.id,
            wordOffset = 420,
            label = "Mid-survey anchorage",
            createdAtMillis = baseTimeMillis - 80_000L,
        )
        val bookmarks = listOf(bm1, bm2)
        bookmarks.forEach { dao.addBookmark(it) }

        // 5. Populated Journal (3 sections, both linked-note entries and free unlinked entries).
        val secReflections = dao.createJournalSection("Reading Reflections", baseTimeMillis - 70_000L, deterministicUuid("jsec-reflections"))
        val secImagery = dao.createJournalSection("Harbor Imagery", baseTimeMillis - 60_000L, deterministicUuid("jsec-imagery"))
        val secMarginalia = dao.createJournalSection("Marginalia", baseTimeMillis - 50_000L, deterministicUuid("jsec-marginalia"))
        val journalSections = listOf(secReflections, secImagery, secMarginalia)

        val linkedEntry = dao.addJournalEntry(
            sectionId = secImagery.id,
            reflection = LINKED_JOURNAL_REFLECTION,
            noteId = noteRepeated.id,
            bookId = repeatedBook.id,
            startWord = noteRepeated.startWord,
            excerpt = noteRepeated.excerpt,
            createdAtMillis = baseTimeMillis - 45_000L,
            id = deterministicUuid("jentry-linked-compass"),
        )
        val unlinkedEntry = dao.addJournalEntry(
            sectionId = secReflections.id,
            reflection = UNLINKED_JOURNAL_REFLECTION,
            noteId = null,
            bookId = null,
            startWord = null,
            excerpt = null,
            createdAtMillis = baseTimeMillis - 40_000L,
            id = deterministicUuid("jentry-unlinked-compass"),
        )
        val linkedLongEntry = dao.addJournalEntry(
            sectionId = secMarginalia.id,
            reflection = "Comparing the long coastal survey cadence against shorter chapters.",
            noteId = noteLong.id,
            bookId = longBook.id,
            startWord = noteLong.startWord,
            excerpt = noteLong.excerpt,
            createdAtMillis = baseTimeMillis - 35_000L,
            id = deterministicUuid("jentry-linked-long"),
        )
        val freeEntry2 = dao.addJournalEntry(
            sectionId = secReflections.id,
            reflection = "Evening reading pace feels steadier at 50 words per slide in Paper mode.",
            createdAtMillis = baseTimeMillis - 30_000L,
            id = deterministicUuid("jentry-free-pace"),
        )
        val journalEntries = listOf(linkedEntry, unlinkedEntry, linkedLongEntry, freeEntry2)

        // 6. Vocabulary and Reading Activity for populated Profile.
        dao.addVocabulary(
            VocabularyEntity(
                id = deterministicUuid("vocab-lantern"),
                word = "lantern",
                language = "en",
                pronunciation = "/ˈlæntərn/",
                definition = "n. A lamp with a transparent case protecting the flame.",
                bookId = repeatedBook.id,
                startWord = 0,
                createdAtMillis = baseTimeMillis - 25_000L,
            ),
        )
        dao.addVocabulary(
            VocabularyEntity(
                id = deterministicUuid("vocab-estuary"),
                word = "estuary",
                language = "en",
                pronunciation = "/ˈɛstʃuˌɛri/",
                definition = "n. The tidal mouth of a large river where tide meets stream.",
                bookId = longBook.id,
                startWord = 10,
                createdAtMillis = baseTimeMillis - 20_000L,
            ),
        )

        val todayEpoch = baseTimeMillis / 86_400_000L
        for (offset in 0L..4L) {
            dao.mergeReadingActivityDay(
                ReadingActivityDayEntity(
                    dayEpoch = todayEpoch - offset,
                    activeMillis = 900_000L + (offset * 120_000L),
                    creditedWords = 1_200 + (offset.toInt() * 150),
                ),
            )
        }

        return SeededRoadmapLibrary(
            repeatedPhraseBook = repeatedBook,
            secondEditionBook = secondEditionBook,
            missingCoverBook = missingCoverBook,
            longBook = longBook,
            totalBookCount = dao.allBooks().size,
            missingCoverCount = missingCoverCount,
            shelves = shelves,
            categories = categories,
            notes = notes,
            bookmarks = bookmarks,
            journalSections = journalSections,
            journalEntries = journalEntries,
            unlinkedJournalEntry = unlinkedEntry,
            linkedJournalEntry = linkedEntry,
        )
    }

    private fun writeCoverEpub(
        directory: File,
        name: String,
        title: String,
        creator: String,
        identifier: String,
        chapters: List<Pair<String, String>>,
        coverBytes: ByteArray?,
    ): File {
        val manifestItems = buildList {
            chapters.indices.forEach { i ->
                add("""<item id="c$i" href="text/ch$i.xhtml" media-type="application/xhtml+xml"/>""")
            }
            add("""<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
            if (coverBytes != null) {
                add("""<item id="cover-image" href="images/cover.png" media-type="image/png" properties="cover-image"/>""")
            }
        }.joinToString("\n")
        val metadataExtra = if (coverBytes != null) """<meta name="cover" content="cover-image"/>""" else ""
        val spine = chapters.indices.joinToString("") { i -> """<itemref idref="c$i"/>""" }
        val toc = chapters.mapIndexed { i, (label, _) ->
            """<li><a href="text/ch$i.xhtml">$label</a></li>"""
        }.joinToString("")
        val entries = linkedMapOf<String, ByteArray>(
            "OPS/nav.xhtml" to xhtmlDoc("""<nav epub:type="toc"><ol>$toc</ol></nav>"""),
        )
        chapters.forEachIndexed { i, (_, body) -> entries["OPS/text/ch$i.xhtml"] = xhtmlDoc(body) }
        if (coverBytes != null) {
            entries["OPS/images/cover.png"] = coverBytes
        }
        val pkgXml = epubPackageXml(
            title = title,
            manifest = manifestItems,
            spine = spine,
            metadata = metadataExtra,
            creator = creator,
            identifier = identifier,
        )
        return writeEpub(directory, name, pkgXml, entries)
    }

    internal fun syntheticCoverPng(
        width: Int,
        height: Int,
        background: Int,
        accent: Int,
        band: Int,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(background)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = band
        canvas.drawRect(0f, height * 0.62f, width.toFloat(), height.toFloat(), paint)
        paint.color = accent
        canvas.drawCircle(width * 0.5f, height * 0.42f, minOf(width, height) * 0.16f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        canvas.drawRect(10f, 10f, width - 10f, height - 10f, paint)
        return try {
            ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private data class RawBlock(
        val text: String,
        val wordStart: Int,
        val wordSpans: List<Pair<Int, Int>>,
    )

    private fun readIndexedBlock(reader: JsonReader): RawBlock {
        var text = ""
        var wordStart = 0
        val spans = mutableListOf<Pair<Int, Int>>()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "text" -> text = if (reader.peek() == JsonToken.NULL) { reader.nextNull(); "" } else reader.nextString()
                "wordStart" -> wordStart = reader.nextInt()
                "wordOffsets" -> {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        reader.beginArray()
                        val s = reader.nextInt()
                        val e = reader.nextInt()
                        spans.add(s to e)
                        reader.endArray()
                    }
                    reader.endArray()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return RawBlock(text, wordStart, spans)
    }

    private fun sha256Hex(seed: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun deterministicUuid(seed: String): String =
        UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString().lowercase()
}
