package dev.readonmob.reader.notes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.room.withTransaction
import dev.readonmob.reader.FullScreenDialog
import dev.readonmob.reader.data.JournalLook
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.changeJournalLook
import dev.readonmob.reader.data.createJournalBook

/** The journal book was deleted while its page was open. */
internal class JournalBookGone : IllegalStateException()

/**
 * One journal book while the page for its cover is open. Every change is stored when the reader makes it, so closing the page drops nothing.
 * An empty [sectionId] stands for a book that does not exist. Done makes it, and [thenWrite] says that its first entry comes next.
 */
internal class JournalDressing(
    sectionId: String,
    look: JournalLook,
    name: String,
    val thenWrite: Boolean = false,
) {
    var sectionId by mutableStateOf(sectionId)
        private set
    var look by mutableStateOf(look)
    var name by mutableStateOf(name)
    var failed by mutableStateOf(false)
    private var storedLook = look
    private var storedName = name

    /** A new book on the page, before Done. */
    val unmade get() = sectionId.isEmpty()

    /** What Android keeps of a new book while the app is away. Until Done it exists nowhere else. */
    fun keep() = arrayListOf(name, storedLook.cloth, look.cloth, thenWrite.toString())

    /** Makes the new book with the look and the name that the page shows. */
    suspend fun make(database: ReaderDatabase) {
        val shown = look
        val called = name
        sectionId = database.withTransaction {
            val id = database.createJournalBook(called).id
            if (!shown.sameAs(storedLook)) checkNotNull(database.changeJournalLook(id) { it.copy(cloth = shown.cloth) })
            id
        }
        storedLook = shown
        storedName = called
        failed = false
    }

    /** Stores what differs from the last time, over the newest look in the database. Fails when the book was deleted. */
    suspend fun store(database: ReaderDatabase, look: JournalLook, name: String) {
        val dressed = !look.sameAs(storedLook)
        val renamed = name != storedName
        if (!dressed && !renamed) return
        database.withTransaction {
            if (database.readerDao().journalSections().none { it.id == sectionId }) throw JournalBookGone()
            if (dressed) checkNotNull(database.changeJournalLook(sectionId) { it.copy(cloth = look.cloth) })
            if (renamed) database.readerDao().renameJournalSection(sectionId, name)
        }
        storedLook = look
        storedName = name
    }

    companion object {
        /** The new book from [keep]. */
        fun from(kept: List<String>) = JournalDressing("", JournalLook("", kept[1]), kept[0], kept[3].toBoolean()).apply { look = look.copy(cloth = kept[2]) }
    }
}

/** The page above the Journal, while the reader changes a book. */
@Composable
internal fun JournalDressingHost(model: JournalViewModel, sections: List<JournalSectionGroup>) {
    val session = model.dressing ?: return
    val books = remember(sections, model.bookLooks) { buildJournalBookCards(sections, model.bookLooks) }
    var deleting by rememberSaveable(session.sectionId) { mutableStateOf(false) }
    val stored = books
        .find { it.sectionId == session.sectionId } ?: JournalBookCard(session.sectionId, session.name)
    val book = stored.copy(name = session.name, cloth = session.look.cloth)
    FullScreenDialog(onDismiss = model::leaveDressing) {
        JournalCoverScreen(
            book = book,
            failed = session.failed,
            onColor = { session.look = session.look.copy(cloth = it) },
            onColorDone = model::storeDressing,
            nameIsUsed = { name ->
                books.any { it.sectionId != book.sectionId && it.name.equals(name, ignoreCase = true) }
            },
            onName = {
                session.name = it
                model.storeDressing()
            },
            onDone = model::finishDressing,
            onClose = model::leaveDressing,
            onDelete = if (session.sectionId.isEmpty()) null else ({ deleting = true }),
        )
        if (deleting) {
            DeleteJournalDialog(
                removing = book,
                others = books.filter { it.sectionId != book.sectionId },
                onDelete = { moveTo ->
                    deleting = false
                    model.deleteDressed(moveTo, book.entries.size)
                },
                onDismiss = { deleting = false },
            )
        }
    }
}
