package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.DraftSaveResult
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.rememberReaderHaptics
import dev.readonmob.reader.text.MarkedWords
import dev.readonmob.reader.text.drawMarks
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val DRAFT_IDLE_FLUSH_MS = 800L

internal val ReaderNoteRequestSaver: Saver<ReaderNoteRequest?, String> = Saver(
    save = { it?.let(ReaderNoteRequestCodec::encode).orEmpty() },
    restore = { raw -> if (raw.isEmpty()) null else ReaderNoteRequestCodec.decode(raw) },
)

@Composable
internal fun ReaderNoteEditor(
    request: ReaderNoteRequest,
    annotations: AnnotationsViewModel,
    store: NoteStore,
    categories: List<BookCategory>,
    title: String,
    dark: Boolean,
    leftHanded: Boolean,
    onDismiss: () -> Unit,
    passage: @Composable (HighlightMarker?, Modifier) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = rememberReaderHaptics()
    var session by remember(request) { mutableStateOf<NoteEditorSessionState?>(null) }
    var asksOverlap by remember(request) { mutableStateOf(false) }
    var ownDraftId by rememberSaveable(request) { mutableStateOf(UUID.randomUUID().toString()) }
    // Every write of the draft waits for the one before it.
    val draftWrites = remember(request) { Mutex() }
    var discarding by remember(request) { mutableStateOf(false) }
    var reloading by remember(request) { mutableStateOf(false) }

    LaunchedEffect(request) {
        // A draft of the same note goes on by itself.
        val loaded = store.load(request, ownDraftId)
        loaded.recoverableDraft?.let { ownDraftId = it.id }
        session = loaded.applyRecoverableDraft()
    }

    DisposableEffect(lifecycleOwner, request) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !discarding && !reloading) {
                // Read the state itself. A reload may have replaced it before the next frame.
                session?.let { current ->
                    if (current.hasMeaningfulChanges && current.draftStatus !is DraftSaveStatus.Saved &&
                        current.commitStatus !is NoteCommitStatus.Saved && current.commitStatus !is NoteCommitStatus.Saving
                    ) {
                        annotations.flushNoteDraftInBackground(current)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    /** The caller holds [draftWrites]. */
    suspend fun storeDraft(): DraftSaveResult? {
        val latest = session ?: return null
        session = latest.copy(draftStatus = DraftSaveStatus.Saving)
        val result = annotations.saveNoteDraft(latest)
        when (result) {
            is DraftSaveResult.Saved -> {
                session = session?.let { s ->
                    if (s.currentSnapshot == latest.currentSnapshot) {
                        s.copy(
                            draftId = result.draft.id,
                            draftUpdatedAtMillis = result.draft.updatedAtMillis,
                            draftStatus = DraftSaveStatus.Saved(result.draft.updatedAtMillis),
                        )
                    } else {
                        s.copy(draftId = result.draft.id, draftUpdatedAtMillis = result.draft.updatedAtMillis)
                    }
                }
            }
            is DraftSaveResult.StaleDraft -> {
                session = session?.copy(
                    draftUpdatedAtMillis = result.currentUpdatedAtMillis,
                    draftStatus = DraftSaveStatus.Failed(null),
                )
            }
            is DraftSaveResult.Invalid -> {
                session = session?.copy(draftStatus = DraftSaveStatus.Failed(result.reason))
            }
        }
        return result
    }

    LaunchedEffect(session?.currentSnapshot, session?.commitStatus) {
        val current = session ?: return@LaunchedEffect
        if (!current.hasMeaningfulChanges || current.draftStatus !is DraftSaveStatus.Unsaved ||
            current.commitStatus is NoteCommitStatus.Saving
        ) return@LaunchedEffect
        delay(DRAFT_IDLE_FLUSH_MS)
        val latest = session ?: return@LaunchedEffect
        if (!latest.hasMeaningfulChanges || latest.currentSnapshot != current.currentSnapshot) return@LaunchedEffect
        // A letter typed now restarts this effect. The save must still report its time, or the next one is refused as stale.
        withContext(NonCancellable) {
            draftWrites.withLock {
                val waited = session ?: return@withLock
                if (!discarding && waited.hasMeaningfulChanges && waited.draftStatus is DraftSaveStatus.Unsaved &&
                    waited.commitStatus !is NoteCommitStatus.Saving && waited.commitStatus !is NoteCommitStatus.Saved
                ) storeDraft()
            }
        }
    }

    val currentSession = session ?: return

    fun save(target: NoteEditorSessionState, confirmed: Boolean = false) {
        // Two quick taps come before the next frame, and the second one must not store the note again.
        if (session?.commitStatus.let { it is NoteCommitStatus.Saving || it is NoteCommitStatus.Saved }) return
        asksOverlap = false
        session = target.copy(commitStatus = NoteCommitStatus.Saving)
        scope.launch {
            // The note must not be cut in half when the reader leaves the screen now.
            // A draft save that is still running must not bring back the draft that the saved note clears.
            when (val result = withContext(NonCancellable) { draftWrites.withLock { store.save(request, target, confirmed) } }) {
                NoteSaving.Saved -> {
                    session = session?.copy(commitStatus = NoteCommitStatus.Saved(target.noteId.orEmpty()))
                    haptics.done()
                    onDismiss()
                }
                NoteSaving.AsksOverlap -> {
                    session = session?.copy(commitStatus = NoteCommitStatus.Idle)
                    asksOverlap = true
                }
                // The result is a copy of [target]. A draft save that ended since then knows more about the draft.
                is NoteSaving.Changed -> {
                    haptics.notPossible()
                    session = (session ?: target).let {
                        result.session.copy(draftUpdatedAtMillis = it.draftUpdatedAtMillis, draftStatus = it.draftStatus)
                    }
                }
            }
        }
    }

    // An action may come before the next frame, so it reads the note as it is and not as it was drawn.
    fun now() = session ?: currentSession
    fun discard() {
        discarding = true
        scope.launch {
            draftWrites.withLock {
                now().draftId?.let { annotations.discardNoteDraft(it) }
                onDismiss()
            }
        }
    }
    val actions = NotePanelActions(
        onChange = { change -> session = session?.let(change) },
        onSave = { save(now()) },
        onClose = {
            when (now().closing) {
                NoteClosing.LEAVE -> onDismiss()
                NoteClosing.KEEP -> scope.launch {
                    draftWrites.withLock {
                        if (now().draftStatus is DraftSaveStatus.Saved || storeDraft() is DraftSaveResult.Saved) onDismiss()
                    }
                }
                NoteClosing.DISCARD -> discard()
            }
        },
        onReloadLatest = {
            scope.launch {
                draftWrites.withLock {
                    // A flush now could write the older words back after their draft is gone.
                    reloading = true
                    try {
                        val olderDraft = now().draftId
                        val freshDraft = UUID.randomUUID().toString()
                        val latest = store.load(request, freshDraft).dismissRecoverableDraft()
                        // The reader chose the latest note. Their older draft goes only once that note is here.
                        olderDraft?.let { annotations.discardNoteDraft(it) }
                        ownDraftId = freshDraft
                        session = latest.copy(textsLoaded = now().textsLoaded + 1)
                    } finally {
                        reloading = false
                    }
                }
            }
        },
        onOverwrite = { latest -> save(now().acceptLatestRevision(latest)) },
        onAddCategory = { store.addCategory(request.bookId, it) },
        onReplaceMarks = { save(now(), confirmed = true) },
        onKeepMarks = { asksOverlap = false },
    )
    NotePanel(
        session = currentSession,
        categories = categories,
        title = title,
        dark = dark,
        leftHanded = leftHanded,
        asksOverlap = asksOverlap,
        actions = actions,
        passage = passage,
    )
}

/** Edit note in Notes. The words the note keeps stand where the page would. */
@Composable
internal fun NotesTabEditorOverlay(
    request: ReaderNoteRequest?,
    notesState: NotesUiState,
    annotations: AnnotationsViewModel,
    categoryStore: BookCategoryStore,
    dark: Boolean,
    onDismiss: () -> Unit,
) {
    val active = request ?: return
    val item = notesState.notes.firstOrNull { it.note.id == active.noteId }
    val categories by remember(active.bookId) { categoryStore.observe(active.bookId) }.collectAsStateWithLifecycle(emptyList())
    ReaderNoteEditor(
        request = active,
        annotations = annotations,
        store = remember(categoryStore) { NoteStore(annotations, categoryStore) },
        categories = categories,
        title = item?.bookTitle ?: notesState.books.firstOrNull { it.id == active.bookId }?.title.orEmpty(),
        dark = dark,
        leftHanded = LocalLeftHanded.current,
        onDismiss = onDismiss,
    ) { color, modifier -> KeptWords(active.initialExcerpt, color, dark, modifier) }
}

@Composable
internal fun KeptWords(words: String, color: HighlightMarker?, dark: Boolean, modifier: Modifier) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val marks = remember(words, color, dark) {
        listOfNotNull(color?.takeIf { words.isNotEmpty() }?.let { ReaderTokens.slip(it, dark) }?.let { MarkedWords(0, words.length, it.fill, it.line) })
    }
    Box(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 28.dp)) {
        Text(
            text = words,
            modifier = Modifier.drawMarks(marks, { layout }),
            style = ReaderType.book(fontSize = 23.sp, lineHeight = 35.sp).fullLines(),
            onTextLayout = { layout = it },
        )
    }
}
