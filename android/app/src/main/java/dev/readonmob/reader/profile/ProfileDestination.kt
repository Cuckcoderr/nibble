package dev.readonmob.reader.profile

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.readonmob.reader.epub.EpubImportViewModel

/** What Profile does with a whole book: opens it at its saved place, starts it again, or shows its own page. */
internal class ProfileBooks(val onOpen: (String) -> Unit, val onReread: (String) -> Unit, val onAbout: (String) -> Unit)

/** Connects Profile to its records, the library and the reader. */
@Composable
internal fun ProfileDestination(
    profile: ProfileViewModel,
    state: ProfileUiState,
    pages: ProfilePages,
    contentPadding: PaddingValues,
    active: Boolean,
    onLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    books: ProfileBooks,
    onOpenPassage: (String, Int) -> Unit,
) {
    val activity = LocalActivity.current as ComponentActivity
    val records = remember(activity) { ViewModelProvider(activity)[ProfileRecordsViewModel::class.java] }
    var year by rememberSaveable { mutableStateOf<Int?>(null) }
    var page by remember { mutableStateOf(records.remembered(year)) }
    val progress = state.progress
    LaunchedEffect(progress, year) { if (progress != null) page = records.activity(progress, year) }
    val openBooks by rememberUpdatedState(onLibrary)
    val actions = remember(records) { ActivityActions({ year = it }, { openBooks() }, records::coverFile, records::ratios) }
    val saved = remember(activity) { ViewModelProvider(activity)[SavedWordsViewModel::class.java] }
    val words by saved.state.collectAsStateWithLifecycle()
    val importing by remember(activity) { ViewModelProvider(activity)[EpubImportViewModel::class.java] }.state.collectAsStateWithLifecycle()
    val openPassage by rememberUpdatedState<(String, Int) -> Unit> { book, word -> if (active) onOpenPassage(book, word) }
    val keeping = remember(activity) { ViewModelProvider(activity)[KeptRecordsViewModel::class.java] }
    val wholeBooks by rememberUpdatedState(books)
    val vocabulary = remember(state.vocabulary) { state.vocabulary.map { it.entry } }
    val lifecycle = LocalLifecycleOwner.current
    if (active && progress != null) {
        // An import needs the disk, so only the counting waits for its end.
        val count = !importing.isInProgress
        LaunchedEffect(vocabulary, lifecycle, count) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { saved.follow(vocabulary, count) } }
    }
    Box(Modifier.pointerInput(saved) { awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); saved.touched() } } }) {
        ProfileScreen(
            state = state,
            pages = pages,
            contentPadding = contentPadding,
            activity = page,
            actions = actions,
            onOpenSettings = { if (active) onOpenSettings() },
            onRetry = profile::retry,
            kept = { list ->
                var kept by remember { mutableStateOf(keeping.lastKept) }
                LaunchedEffect(progress) { if (progress != null) kept = keeping.kept(progress) }
                val keptActions = remember(keeping) {
                    KeptActions(
                        KeptBookActions(keeping::coverFile, { pages.open(ProfilePages.book(it)) }, { wholeBooks.onAbout(it) }),
                        keeping::ratios, { book, word -> openPassage(book, word) }, { pages.open(ProfilePages.word(it)) }, pages::open,
                    )
                }
                kept?.let { KeptTab(it, words, state, list, keptActions) }
            },
            beside = { open, step ->
                val word = ProfilePages.wordKey(open)
                if (word != null) {
                    // A deleted word is still among the words that its page holds.
                    val order = (saved.held(pages.visitOf(open)) ?: words).words
                    order.nextTo(step) { it.key == word }?.let { ProfilePages.word(it.key) }
                } else {
                    keeping.lastKept?.books?.nextTo(step) { it.bookId == ProfilePages.bookId(open) }?.let { ProfilePages.book(it.bookId) }
                }
            },
        ) { open, close ->
            if (open == ProfilePages.GOALS) {
                val data = progress ?: return@ProfileScreen
                LaunchedEffect(Unit) { profile.goalsSeen(data) }
                GoalsPage(data, close, { profile.saveGoals(it).await() }, records::coverFile, records::ratios)
                return@ProfileScreen
            }
            ProfilePages.bookId(open)?.let { id ->
                val data = progress ?: return@ProfileScreen
                var finished by remember(id) { mutableStateOf(keeping.lastFinished(id)) }
                LaunchedEffect(id, data, vocabulary) { keeping.finished(id, data, vocabulary).let { if (it == null) close() else finished = it } }
                val use = remember(keeping) {
                    FinishedActions(
                        keeping::coverFile, keeping::known, keeping::words, { book, word -> openPassage(book, word) },
                        { pages.open(ProfilePages.word(it)) }, { wholeBooks.onReread(it) }, { wholeBooks.onOpen(it) },
                    )
                }
                finished?.let { FinishedBookPage(it, data.today, contentPadding, close, use) }
                return@ProfileScreen
            }
            val key = ProfilePages.wordKey(open)
            val wordActions = remember(records, saved) {
                WordActions({ pages.open(ProfilePages.word(it)) }, { book, word -> openPassage(book, word) }, saved::sentences, records::coverFile, records::ratios)
            }
            if (key == null) {
                if (words.words.isNotEmpty() || state.vocabulary.isEmpty()) WordsPage(words, close, wordActions)
                return@ProfileScreen
            }
            // A deleted word stays on its page until the reader closes it, so it can come back. Another tab or a passage does not close it.
            val visit = pages.visitOf(open)
            val deleted = words.word(key) == null
            val shown = if (deleted) saved.held(visit) else words
            val word = shown?.word(key)
            if (word == null) {
                val gone = remember(vocabulary, key) { progress != null && WordCounts.entries(vocabulary).none { it.key == key } }
                if (gone) LaunchedEffect(Unit) { close() }
                return@ProfileScreen
            }
            val delete = {
                saved.hold(visit, shown)
                profile.deleteWord(word)
            }
            OneWordPage(word, shown, deleted, contentPadding, close, { delete() }, { profile.restoreWord(word) }, wordActions)
        }
    }
}

private inline fun <T> List<T>.nextTo(step: Int, isThis: (T) -> Boolean): T? =
    indexOfFirst(isThis).takeIf { it >= 0 }?.let { getOrNull(it + step) }
