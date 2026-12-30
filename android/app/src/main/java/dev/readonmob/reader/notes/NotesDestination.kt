package dev.readonmob.reader.notes

import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.ListScrollAnchor
import dev.readonmob.reader.NavigationState
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.R
import dev.readonmob.reader.data.BookEntity

/** Connects the Notes screen to its view model and to the way back. */
@Composable
internal fun NotesDestination(
    notes: NotesViewModel,
    art: BookArt,
    contentPadding: PaddingValues,
    navigation: NavigationState,
    active: Boolean,
    onOpenPassage: (String, Int) -> Unit,
    onFilterChange: (NotesFilterState) -> Unit,
    onAnchorChange: (ListScrollAnchor) -> Unit,
    onDismissFocus: () -> Unit,
    returnBackLabel: String?,
    onReturnBack: (() -> Unit)?,
) {
    val list by notes.list.collectAsStateWithLifecycle()
    val wanted = navigation.notesFilters
    val filter = remember(list, wanted) { list?.valid(wanted) ?: wanted }
    LaunchedEffect(filter, wanted, active) { if (active && filter != wanted) onFilterChange(filter) }
    val focus = navigation.focusedNoteId?.let { it to navigation.focusToken }
    val openPassage by rememberUpdatedState(onOpenPassage)
    val context = LocalContext.current
    val actions = remember(notes, context) {
        val names = SlipActionNames(context)
        SlipActions(
            open = { openPassage(it.bookId, it.startWord) },
            hold = { item, book -> notes.openSlip(item, book) },
            delete = notes::delete,
            star = notes::toggleStar,
            quote = notes::toggleQuote,
            write = { notes.asked = SlipRequest(it, null, SlipAction.EDIT, showInNotes = false) },
            named = { item, book -> names.of(item, book, notes) },
        )
    }
    NotesScreen(
        list = list, words = notes.words, art = art, filter = filter, contentPadding = contentPadding, actions = actions,
        onFilter = onFilterChange,
        onOpenFilter = { if (active) notes.panel = NotesPanel.Filter(filter) },
        panelOpen = notes.panel != null,
        listAnchor = navigation.notesAnchor, onListAnchorChange = onAnchorChange,
        focusedNoteId = navigation.focusedNoteId, focusToken = navigation.focusToken, onDismissFocus = onDismissFocus,
        focusShown = notes.lastFocus == focus, onFocusShown = { notes.lastFocus = focus },
        returnBackLabel = returnBackLabel, onReturnBack = onReturnBack,
        restoredKey = notes.restoredSlip.takeIf { active },
        onRestored = notes::clearRestoredSlip,
        notice = { NotesNoticeBar(notes.notice, notes::undo, notes::dismissNotice) },
    )
}

/** The names of a slip's actions for TalkBack. They are read once, because a list has thousands of slips. */
internal class SlipActionNames(context: Context) {
    private val draft = context.getString(R.string.diary_delete_draft)
    private val star = context.getString(R.string.slip_star)
    private val unstar = context.getString(R.string.slip_unstar)
    private val edit = context.getString(R.string.slip_edit_note)
    private val write = context.getString(R.string.slip_write_note)
    private val picture = context.getString(R.string.slip_quote_picture)
    private val journal = context.getString(R.string.notes_send_to_journal)
    private val delete = context.getString(R.string.slip_delete_note)
    private val remove = context.getString(R.string.slip_remove_highlight)

    /** The same actions as in the panel, except the category and Quote. A hold opens the panel. */
    fun of(item: SlipItem, book: BookEntity, notes: NotesViewModel, showInNotes: Boolean = false): List<CustomAccessibilityAction> = buildList {
        val note = item.note
        fun ask(label: String, action: SlipAction) =
            add(CustomAccessibilityAction(label) { notes.asked = SlipRequest(item, book, action, showInNotes); true })
        ask(if (item.isHighlight) write else edit, SlipAction.EDIT)
        if (item.isOnlyDraft) {
            add(CustomAccessibilityAction(draft) { notes.delete(item); true })
            return@buildList
        }
        add(CustomAccessibilityAction(if (note?.starred == true) unstar else star) { notes.toggleStar(item); true })
        if (item.parts.isNotEmpty() || !note?.excerpt.isNullOrBlank()) ask(picture, SlipAction.PICTURE)
        ask(journal, SlipAction.JOURNAL)
        add(
            CustomAccessibilityAction(if (item.isHighlight) remove else delete) {
                if (item.asksBeforeDelete) notes.panel = NotesPanel.Slip(item, book, showInNotes, confirmingDelete = true) else notes.delete(item)
                true
            },
        )
    }
}
