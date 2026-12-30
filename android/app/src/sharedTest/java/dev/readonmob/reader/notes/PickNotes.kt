package dev.readonmob.reader.notes

import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.CategoryRules
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.asCategory
import java.io.File

/** An invented note for "Add from Notes". A higher [made] is newer. */
internal fun pickNote(id: String, bookId: String, excerpt: String, body: String, made: Long, word: Int = 10) =
    NoteEntity(id, bookId, word, word + 4, excerpt, body, made, made)

/** What the panel shows for these [notes] in the books of [titles]. */
internal fun pickNotes(titles: Map<String, String> = emptyMap(), notes: List<NoteEntity> = emptyList()) = JournalNotes(
    NotesListModel.build(
        titles.map { (id, title) -> BookEntity(id, title, null, 60_000, 1) }, notes, emptyList(),
        BookCategories(emptyMap(), CategoryRules.starting.map { it.asCategory() }),
    ),
    SlipWords({ File("/nonexistent") }), BookArt({ File("/nonexistent") }, emptyMap()),
)
