package dev.readonmob.reader.notes

import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.CategoryRules
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.NotePaperTone
import dev.readonmob.reader.data.WritingDraftPayload.NoteDraft
import dev.readonmob.reader.data.WritingDraftRecord
import dev.readonmob.reader.data.asCategory
import dev.readonmob.reader.data.of

private const val MARK = "mark:"

/** One slip in Notes: a note, a highlight, or a note with its highlight. [parts] stand in reading order. */
internal data class SlipItem(
    val key: String,
    val bookId: String,
    val note: NoteEntity?,
    val parts: List<HighlightEntity>,
    val color: HighlightMarker,
    val category: BookCategory?,
    val journalPages: Int = 0,
    /** Words that the reader has not saved yet. */
    val draft: WritingDraftRecord? = null,
) {
    /** A note without words is a highlight, also when it has a star. */
    val isHighlight: Boolean get() = note?.body.isNullOrBlank()

    /** Only a draft. Nothing of it is saved. */
    val isOnlyDraft: Boolean get() = draft != null && note?.id == draft.id

    val madeAt: Long get() = note?.createdAtMillis ?: parts.minOf { it.createdAtMillis }

    /** Where a tap opens the book. */
    val startWord: Int get() = note?.startWord ?: parts.first().startWord
}

internal data class BookSlips(val book: BookEntity, val slips: List<SlipItem>)

/** One slip in the list, with its place among the slips of its book. */
internal class SlipRow(val item: SlipItem, val book: BookSlips, val bookIndex: Int, val first: Boolean, val last: Boolean)

/** Everything the reader wrote or marked, by book. The book whose slip is newest comes first. */
internal class NotesList(
    val books: List<BookSlips>,
    private val categories: BookCategories,
    private val titles: Map<String, String> = emptyMap(),
) {
    /** Known for every book in the library, also when its last slip is gone. */
    fun titleOf(bookId: String): String? = titles[bookId]

    /** The same categories and titles with the books of a search. */
    fun of(found: List<BookResults>) = NotesList(found.map { BookSlips(it.book, it.slips) }, categories, titles)

    /** A highlight gets a note of its own with its first star, so its mark finds it too. */
    fun find(key: String): SlipItem? = books.firstNotNullOfOrNull { book -> book.slips.firstOrNull { it.key == key } }
        ?: key.takeIf { it.startsWith(MARK) }?.removePrefix(MARK)?.let { id -> books.firstNotNullOfOrNull { book -> book.slips.firstOrNull { slip -> slip.parts.any { it.id == id } } } }

    /** The book's own categories. */
    fun categoriesOf(bookId: String): List<BookCategory> = categories.forBook(bookId)

    /** The filter without a category that its book no longer has. */
    fun valid(filter: NotesFilterState): NotesFilterState {
        val book = filter.selectedBookId ?: return filter
        val category = filter.selectedCategoryId ?: return filter
        return if (categoriesOf(book).any { it.id == category }) filter else filter.copy(selectedCategoryId = null)
    }

    val usual: List<BookCategory> get() = categories.usual

    fun shown(filter: NotesFilterState): List<BookSlips> {
        val wanted = if (filter.selectedBookId == null) books else books.filter { it.book.id == filter.selectedBookId }
        return wanted.mapNotNull { group ->
            val slips = group.slips.filter { filter.shows(it) }
            when (slips.size) {
                0 -> null
                group.slips.size -> group
                else -> group.copy(slips = slips)
            }
        }
    }

    /** Every saved note and highlight, or those of one book, the newest first. A draft is not saved yet. */
    fun newestFirst(bookId: String? = null): List<Pair<SlipItem, BookEntity>> = books
        .filter { bookId == null || it.book.id == bookId }
        .flatMap { group -> group.slips.filterNot { it.isOnlyDraft }.map { it to group.book } }
        .sortedByDescending { it.first.madeAt }

    fun count(filter: NotesFilterState): Int = shown(filter).sumOf { it.slips.size }

    companion object {
        val Empty = NotesList(emptyList(), BookCategories(emptyMap(), CategoryRules.starting.map { it.asCategory() }))
    }
}

internal fun NotesFilterState.shows(item: SlipItem): Boolean {
    val inTab = when (mode) {
        NotesFilterMode.ALL -> true
        NotesFilterMode.STARRED -> item.note?.starred == true
        NotesFilterMode.HIGHLIGHTS -> item.isHighlight
    }
    return inTab &&
        (selectedBookId == null || item.bookId == selectedBookId) &&
        (selectedCategoryId == null || item.category?.id == selectedCategoryId) &&
        (!quotesOnly || item.note?.isQuote == true)
}

internal fun List<BookSlips>.rows(): List<SlipRow> = flatMapIndexed { index, group ->
    group.slips.mapIndexed { i, item -> SlipRow(item, group, index, first = i == 0, last = i == group.slips.lastIndex) }
}

/** Turns stored records into slips. It has no Android code, and it is slow enough for thousands of notes to stay off the main thread. */
internal object NotesListModel {
    fun build(
        books: List<BookEntity>,
        notes: List<NoteEntity>,
        highlights: List<HighlightEntity>,
        categories: BookCategories,
        journalPages: Map<String, Int> = emptyMap(),
        drafts: List<WritingDraftRecord> = emptyList(),
    ): NotesList {
        val draftsOf = drafts.groupBy { (it.payload as? NoteDraft)?.bookId }
        val marksOf = highlights.groupBy { it.bookId }
        val notesOf = notes.groupBy { it.bookId }
        val groups = books.mapNotNull { book ->
            val slips = slips(notesOf[book.id].orEmpty(), marksOf[book.id].orEmpty(), categories.forBook(book.id), journalPages, draftsOf[book.id].orEmpty())
            if (slips.isEmpty()) null else BookSlips(book, slips)
        }
        return NotesList(groups.sortedWith(compareByDescending<BookSlips> { it.slips.first().madeAt }.thenBy { it.book.id }), categories, books.associate { it.id to it.title })
    }

    private fun slips(
        notes: List<NoteEntity>,
        highlights: List<HighlightEntity>,
        categories: List<BookCategory>,
        journalPages: Map<String, Int>,
        drafts: List<WritingDraftRecord>,
    ): List<SlipItem> {
        val noteIds = notes.mapTo(HashSet()) { it.id }
        val marks = highlights.sortedWith(compareBy({ it.startWord }, { it.id }))
        // Every part of a highlight belongs to its note, also when the link is on one part only.
        val noteOfMark = marks.filter { it.noteId in noteIds }.associate { it.originalMarkId to it.noteId }
        val byNote = marks.groupBy { noteOfMark[it.originalMarkId] }
        val slips = ArrayList<SlipItem>(notes.size + marks.size)
        for (note in notes) {
            val parts = byNote[note.id].orEmpty().sameLook(note, categories)
            val own = parts.firstOrNull().orEmpty()
            val category = categories.of(note, own.firstOrNull())
            slips += SlipItem("note:${note.id}", note.bookId, note, own, colorOf(note, own, category), category, journalPages[note.id] ?: 0)
            // A part with another color has its own slip. The note stays on the first one.
            parts.drop(1).mapTo(slips) { it.asSlip(note, categories) }
        }
        byNote[null].orEmpty().groupBy { it.originalMarkId }.values
            .flatMap { it.sameLook(null, categories) }
            .mapTo(slips) { it.asSlip(null, categories) }
        for (draft in drafts) {
            val words = draft.payload as NoteDraft
            val at = slips.indexOfFirst { slip -> if (draft.targetId != null) slip.note?.id == draft.targetId else slip.parts.any { it.id in words.linkedHighlightIds } }
            if (at >= 0) slips[at] = slips[at].copy(draft = draft) else if (draft.targetId == null) slips += draftSlip(draft, words, categories)
        }
        return slips.sortedWith(compareByDescending<SlipItem> { it.madeAt }.thenByDescending { it.startWord }.thenBy { it.key })
    }

    /** A new note that was never saved. It looks like the note it will be. */
    private fun draftSlip(draft: WritingDraftRecord, words: NoteDraft, categories: List<BookCategory>): SlipItem {
        val note = NoteEntity(
            draft.id, words.bookId, words.startWord, words.endWordExclusive, words.excerpt, words.body, draft.updatedAtMillis, draft.updatedAtMillis,
            categoryId = words.categoryId, starred = words.starred, isQuote = words.isQuote, paperTone = words.paperTone,
        )
        val category = categories.of(note, null)
        return SlipItem("draft:${draft.id}", words.bookId, note, emptyList(), colorOf(note, emptyList(), category), category, draft = draft)
    }

    /** The parts of one highlight in groups of one category or color. The group with the first words comes first. */
    private fun List<HighlightEntity>.sameLook(note: NoteEntity?, categories: List<BookCategory>): List<List<HighlightEntity>> =
        groupBy { categories.of(note, it)?.id ?: it.markerId }.values.toList()

    private fun List<HighlightEntity>.asSlip(note: NoteEntity?, categories: List<BookCategory>): SlipItem {
        val category = categories.of(note, first())
        return SlipItem("$MARK${first().id}", first().bookId, null, this, colorOf(null, this, category), category)
    }

    private fun colorOf(note: NoteEntity?, parts: List<HighlightEntity>, category: BookCategory?): HighlightMarker =
        category?.color
            ?: parts.firstOrNull()?.let { HighlightMarker.fromId(it.markerId) ?: HighlightMarker.STONE }
            ?: paperColor(note?.paperTone)

    /** A note with only a paper color keeps the closest category color. A note that never chose one was shown on Butter. */
    fun paperColor(tone: String?): HighlightMarker = when (NotePaperTone.fromId(tone)) {
        NotePaperTone.MINT -> HighlightMarker.SAGE
        NotePaperTone.POWDER -> HighlightMarker.SKY
        NotePaperTone.BLUSH -> HighlightMarker.ROSE
        NotePaperTone.LAVENDER -> HighlightMarker.LILAC
        NotePaperTone.PLAIN -> HighlightMarker.STONE
        NotePaperTone.BUTTER, null -> HighlightMarker.HONEY
    }
}
