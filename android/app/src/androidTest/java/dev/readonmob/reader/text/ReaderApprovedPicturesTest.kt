package dev.readonmob.reader.text

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.ApprovedPictures
import dev.readonmob.reader.WheelGeometry
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.appearance.ReadingLineHeight
import dev.readonmob.reader.appearance.ReadingSettingsScreen
import dev.readonmob.reader.appearance.SettingsPage
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.HighlightMutationStore
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.lookup.DictionaryLookupOutcome
import dev.readonmob.reader.lookup.DictionaryLookupResult
import dev.readonmob.reader.lookup.DictionarySense
import dev.readonmob.reader.notes.NoteEditorSessionState
import dev.readonmob.reader.notes.NotePanel
import dev.readonmob.reader.notes.NotePanelActions
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** The eleven approved pictures of the reader, with the content of the boards that drew them. See [ApprovedPictures]. */
class ReaderApprovedPicturesTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    private val pictures by lazy { ApprovedPictures(ui) }
    private val name = "approved-${UUID.randomUUID()}"
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, name)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var database: ReaderDatabase? = null
    private lateinit var marks: ReaderHighlightController
    private lateinit var page: TextReaderState.Ready
    private var theme by mutableStateOf(AppTheme.LIGHT)
    private var shown by mutableStateOf<@Composable () -> Unit>({})

    @After
    fun close() {
        scope.cancel()
        database?.close()
        context.deleteDatabase("$name.db")
        directory.deleteRecursively()
    }

    @Test
    fun savePictures() {
        pictures.start()
        openTheLighthouse()
        ui.setContent { pictures.Screen(theme) { shown() } }
        pageAndFan()
        note()
        chaptersAndBookmarks()
        lookUp()
        settings()
    }

    /** The book holds the three drawn passages. It has no heading, because the picture shows a page after the first. */
    private fun openTheLighthouse() = runBlocking {
        check(directory.mkdirs())
        val database = ReaderDatabase.open(context, "$name.db").also { database = it }
        val importer = EpubImporter(context, database.readerDao(), File(directory, "library"))
        val body = listOf(BEFORE, PASSAGE, AFTER).joinToString("") { "<p>$it</p>" }
        importer.importBook(Uri.fromFile(textEpub(directory, "a.epub", "To the Lighthouse", listOf("The Window" to body)))) {}
        val book = database.readerDao().observeBooks().first().single()
        val index = TextBookIndex(importer.indexDirectory(book.id))
        val chapter = index.chapters().single()
        val source = index.immutableChapterSource(chapter, book.wordCount)
        val categories = BookCategoryStore(database)
        listOf("The sea", "Time").forEach { check(categories.add(book.id, it) is CategoryChange.Done) }
        marks = ReaderHighlightController(book.id, scope, AnnotationStore(database), HighlightMutationStore(database), categories, loadChapterSource = { source })
        val passages = index.slides(chapter, wordLimit = 1_000).flatMap { it.paragraphs }.map { paragraph ->
            val words = checkNotNull(paragraph.source).words
            TextSlide(listOf(paragraph), words.first().wordIndex, words.last().wordIndex + 1)
        }
        check(passages.map { it.paragraphs.single().text } == listOf(BEFORE, PASSAGE, AFTER)) { "The passages are cut in other places" }
        page = TextReaderState.Ready(
            bookId = book.id, bookTitle = book.title, chapters = listOf(chapter), chapterIndex = 0, previous = passages[0], current = passages[1], next = passages[2],
            canGoBack = true, canGoForward = true, settings = ReaderSettings(), isPreview = false,
        )
    }

    private fun show(content: @Composable () -> Unit) = ui.runOnIdle { shown = content }

    @Composable
    private fun Reader(state: TextReaderState.Ready, marks: ReaderHighlightController? = null, bookmarks: List<BookmarkEntity> = emptyList(), sentences: Map<Int, String> = emptyMap()) =
        TextReaderScreen(
            state = state, onClose = {}, onPrevious = {}, onNext = {}, onChapter = {}, onSettings = {}, onResumeHere = {}, onReturnToPlace = {},
            highlightController = marks, bookmarks = bookmarks, onReadSentence = { sentences[it] },
        )

    private fun pageAndFan() {
        show { Reader(page, marks) }
        pictures.save("03-reading-page")
        choose("as if it were settled", "bound to take place")
        fan { click(it(FanGeometry.WORD, 10f)) }
        // A color leaves the selection open so the reader can add a note.
        ui.waitUntil(5_000) { marks.state.value.highlights.isNotEmpty() }
        check(isShown("Copy"))
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.waitUntil(5_000) { !isShown("Copy") }
        check(marks.state.value.highlights.single().markerId == HighlightMarker.HONEY.id) { "The first slice is not Ideas" }
        choose("which he had", "looked forward")
        pictures.save("04-selection-fan")
        // The board turned the fan by 70 degrees.
        fan { at ->
            down(at(FanGeometry.WORD, 80f))
            for (angle in 75 downTo 10 step 5) moveTo(at(FanGeometry.WORD, angle.toFloat()))
            up()
        }
        pictures.save("04-selection-fan-turned")
    }

    private fun fan(touch: TouchInjectionScope.((Float, Float) -> Offset) -> Unit) = ui.onNodeWithTag("category_fan").performTouchInput {
        touch { radius, angle ->
            // The fan ends 12 dp outside its ring, and its middle stands above the phone's own bar.
            val lift = height - (FanGeometry.OUTER + 12f).dp.toPx()
            val (x, y) = WheelGeometry.point(radius, angle, false)
            Offset(width + x.dp.toPx(), height - lift + y.dp.toPx())
        }
    }

    /** Holds the first of the words and drags to the last, as a finger does. */
    private fun choose(first: String, last: String) {
        val node = ui.onNodeWithText(PASSAGE)
        val found = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
        val from = found.single().getBoundingBox(PASSAGE.indexOf(first) + 1).center
        val to = found.single().getBoundingBox(PASSAGE.indexOf(last) + last.length - 2).center
        node.performTouchInput {
            down(from)
            moveTo(from, delayMillis = viewConfiguration.longPressTimeoutMillis + 100L)
            for (step in 1..12) moveTo(from + (to - from) * (step / 12f), delayMillis = 16L)
            up()
        }
        ui.waitUntil(5_000) { isShown("Copy") }
    }

    private fun isShown(text: String) = ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** The drawn keyboard is 260 dp high. The phone's own keyboard has another height, so it stays closed and its room is empty. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun note() {
        val words = "which he had looked forward"
        val start = checkNotNull(page.current.startWord) + PASSAGE.substringBefore(words).trim().split(' ').size
        val request = ReaderNoteRequest(page.bookId, start, start + 5, words, marksWords = true)
        val session = NoteEditorSessionState.fromNew(request).withBody("James has waited years for one day. Mrs. Ramsay knows what a promise means to a child.").withCategory("People")
        val actions = NotePanelActions({}, {}, {}, {}, {}, { CategoryChange.Missing }, {}, {})
        val keyboard = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (260 * ui.density.density).roundToInt())).setVisible(WindowInsetsCompat.Type.ime(), true).build()
        show {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(keyboard)) {
                InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                    NotePanel(session, listOf(BookCategory("People", "People", HighlightMarker.SKY)), "The Window", false, false, false, actions) { color, modifier ->
                        NotePassage(page.current, request, color, emptyList(), page.settings, modifier)
                    }
                }
            }
        }
        pictures.save("05-write-a-note")
    }

    /** The board names chapters 37 to 47 and gives their lengths. Its strip is filled to 30.6 percent, the end of chapter 41 of 134. */
    private fun chaptersAndBookmarks() {
        var start = 0
        val chapters = List(134) { i ->
            val (title, words) = DRAWN[i + 1] ?: ("Chapter" to 1_000)
            TextChapter(i, title, start, words, "section-$i.json").also { start += words }
        }
        val saved = chapters[40]
        val sentences = BOOKMARKS.entries.associate { (chapter, sentence) -> chapters[chapter - 1].wordStart + 10 to sentence }
        val bookmarks = sentences.keys.mapIndexed { i, word -> BookmarkEntity("$i", "moby", word, null, i.toLong()) }
        val state = page.copy(
            bookId = "moby", bookTitle = "Moby-Dick", chapters = chapters, chapterIndex = 40, savedChapterIndex = 40, savedWord = saved.wordStart + saved.wordCount, wordsPerMinute = 230.0,
        )
        show { key("moby") { Reader(state, bookmarks = bookmarks, sentences = sentences) } }
        ui.onNodeWithText("Chapters").performClick()
        pictures.save("19-chapters")
        ui.onNodeWithText("Bookmarks").performClick()
        pictures.save("19-bookmarks")
    }

    private fun lookUp() {
        val meanings = listOf(
            DictionarySense(1, "To move something from one place to another."),
            DictionarySense(2, "To take or carry someone from one place to another.", usageTags = listOf("dated")),
            DictionarySense(3, "To communicate; to make known; to portray.", synonyms = listOf("express", "send", "relay", "impart")),
        ) + List(3) { DictionarySense(4 + it, "An older meaning.", usageTags = listOf("obsolete")) }
        val convey = DictionaryLookupResult(
            headword = "convey", language = "en", languageName = "English", pronunciation = "/k\u0259n\u02c8ve\u026a/", meanings = emptyList(), editionId = "en", entryId = 1L,
            partOfSpeech = "verb", senses = meanings, etymology = "From Old French conveier.",
        )
        val start = checkNotNull(page.current.startWord) + 5
        show {
            ReaderLookupHost(
                ReaderLookup("conveyed", start, start + 1), page, "The Window", emptySet(), { word, _ -> DictionaryLookupOutcome(word, word, listOf("en"), listOf(convey)) },
                null, null, { _, _, _, _ -> }, null, null, null, null, null, {}, {},
            )
        }
        ui.waitUntil(5_000) { isShown(meanings[2].gloss) }
        ui.onNodeWithText(meanings[2].gloss, substring = true).performClick()
        pictures.save("20-look-up")
    }

    private fun settings() {
        for ((picture, slice, style) in listOf(
            Triple("color", 0, AppearanceStyle(theme = AppTheme.DARK)), Triple("font", 1, AppearanceStyle(font = ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT)),
            Triple("size", 2, AppearanceStyle()), Triple("lines", 3, AppearanceStyle(theme = AppTheme.CREAM, lineHeight = ReadingLineHeight.RELAXED)),
        )) {
            theme = style.theme
            show { key(picture) { ReadingSettingsScreen(style, SettingsPage(page.current, page.next), {}, {}) } }
            ui.waitForIdle()
            ui.onRoot().performTouchInput {
                val (x, y) = WheelGeometry.point(180f, 7.6f + 15f * slice, false)
                click(Offset(width + x.dp.toPx(), height - WheelGeometry.lift(0f).dp.toPx() + y.dp.toPx()))
            }
            pictures.save("21-reading-settings-$picture")
        }
    }

    private companion object {
        const val BEFORE = "\u201cYes, of course, if it\u2019s fine tomorrow,\u201d said Mrs. Ramsay. \u201cBut you\u2019ll have to be up with the lark,\u201d she added."
        const val PASSAGE = "To her son these words conveyed an extraordinary joy, as if it were settled, the expedition were bound to take place, and the wonder to which he had looked " +
            "forward, for years and years it seemed, was, after a night\u2019s darkness and a day\u2019s sail, within touch."
        const val AFTER = "Since he belonged, even at the age of six, to that great clan which cannot keep this feeling separate from that, but must let future prospects, with their joys " +
            "and sorrows, cloud what is actually at hand, since to such people even in earliest childhood any turn in the wheel of sensation has the power to crystallise and " +
            "transfix the moment upon which its gloom or radiance rests, James Ramsay, sitting on the floor cutting out pictures from the illustrated catalogue of the Army and " +
            "Navy stores, endowed the picture of a refrigerator, as his mother spoke, with heavenly bliss."
        val DRAWN = mapOf(
            1 to ("Loomings" to 2_200), 3 to ("The Spouter-Inn" to 5_900), 24 to ("The Advocate" to 1_500), 36 to ("The Quarter-Deck" to 3_000), 37 to ("Sunset" to 501),
            38 to ("Dusk" to 391), 39 to ("First Night-Watch" to 258), 40 to ("Midnight, Forecastle" to 1_513), 41 to ("Moby Dick" to 3_761),
            42 to ("The Whiteness of the Whale" to 3_608), 43 to ("Hark!" to 298), 44 to ("The Chart" to 2_026), 45 to ("The Affidavit" to 3_540), 46 to ("Surmises" to 992),
            47 to ("The Mat-Maker" to 918),
        )
        val BOOKMARKS = mapOf(
            1 to "Yes, as every one knows, meditation and water are wedded for ever.", 3 to "Better sleep with a sober cannibal than a drunken Christian.",
            24 to "a whale-ship was my Yale College and my Harvard.", 36 to "All visible objects, man, are but as pasteboard masks.",
        )
    }
}
