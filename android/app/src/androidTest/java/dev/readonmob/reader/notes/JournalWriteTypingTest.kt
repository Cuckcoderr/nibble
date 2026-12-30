package dev.readonmob.reader.notes

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.WritingDraftKind
import dev.readonmob.reader.data.WritingDraftPayload
import dev.readonmob.reader.data.createJournalBook
import dev.readonmob.reader.readerColorScheme
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val JOURNAL_SENTENCE = "I waited like this for the sea once."

/**
 * Real key-event verification for Screen 3 (JournalWriteScreen + JournalViewModel).
 * Proves no typed letter is lost on Save, Back (Keep draft), phone rotation, or app stop.
 */
@RunWith(AndroidJUnit4::class)
class JournalWriteTypingTest : RealKeysTest() {
    private val readerApp get() = application as ReaderApplication
    private val fieldLabel = application.getString(R.string.journal_entry_hint)
    private lateinit var sectionId: String

    @Before
    fun setUp() = runBlocking {
        sectionId = readerApp.database.createJournalBook("Days").id
    }

    @After
    fun tearDown() = runBlocking {
        readerApp.annotationStore.observeDrafts(WritingDraftKind.JOURNAL_ENTRY).first()
            .filter { (it.payload as WritingDraftPayload.JournalDraft).sectionId == sectionId }
            .forEach { readerApp.annotationStore.discardDraft(it.id) }
        readerApp.database.readerDao().deleteJournalSection(sectionId)
    }

    @Test
    fun typingAndSavingKeepsEveryLetterWithoutLoss() = editing {
        val typed = "$JOURNAL_SENTENCE We drove all night."
        type(fieldLabel, typed)
        assertField(fieldLabel, typed)

        tap(R.string.look_up_save)
        assertSoon(typed) {
            runBlocking { readerApp.database.readerDao().journalEntries(sectionId) }.singleOrNull()?.reflection
        }
        assertNull(currentDraft())
    }

    @Test
    fun turningThePhoneAndLeavingTheAppKeepEveryTypedLetterInDraft() = editing {
        type(fieldLabel, JOURNAL_SENTENCE)
        assertField(fieldLabel, JOURNAL_SENTENCE)

        // Activity recreate simulates phone turn while keeping ViewModel + TextFieldState intact.
        turn()
        assertField(fieldLabel, JOURNAL_SENTENCE)

        val extra = " And the asking was the good part."
        type(fieldLabel, extra)
        assertField(fieldLabel, JOURNAL_SENTENCE + extra)

        // Backgrounding/stopping the activity must flush every letter immediately.
        leave()
        assertSoon(JOURNAL_SENTENCE + extra) {
            (currentDraft()?.payload as? WritingDraftPayload.JournalDraft)?.reflection
        }
        comeBack()
    }

    @Test
    fun closingKeepsTheDraftWithoutAQuestion() = editing {
        val typed = "Kept after pressing Close."
        type(fieldLabel, typed)
        assertField(fieldLabel, typed)

        tap(R.string.journal_close_editor)
        assertSoon(typed) {
            (currentDraft()?.payload as? WritingDraftPayload.JournalDraft)?.reflection
        }
    }

    private fun editing(steps: Session.() -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            Session(scenario).apply {
                show(startFresh = true)
                steps()
            }
        }
    }

    private inner class Session(private val scenario: ActivityScenario<ComponentActivity>) {
        fun show(startFresh: Boolean) {
            val section = runBlocking { readerApp.database.readerDao().journalSections().first { it.id == sectionId } }
            val state = JournalUiState(listOf(JournalSectionGroup(section, emptyList())))
            scenario.onActivity { activity ->
                val vm = ViewModelProvider(activity)[JournalViewModel::class.java]
                val slips = ViewModelProvider(activity)[NotesViewModel::class.java]
                if (startFresh && vm.editor == null) vm.start(sectionId)
                activity.setContent {
                    MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                        JournalOverlays(vm, state, NotesUiState(), slips, BookArt({ File("/nonexistent") }, emptyMap())) {}
                    }
                }
            }
            eventually("Journal write screen did not open") { field(fieldLabel) }
        }

        fun turn() {
            scenario.recreate()
            show(startFresh = false)
        }

        fun leave() {
            scenario.moveToState(Lifecycle.State.CREATED)
        }

        fun comeBack() {
            scenario.moveToState(Lifecycle.State.RESUMED)
        }
    }

    private fun currentDraft() = runBlocking {
        readerApp.annotationStore.observeDrafts(WritingDraftKind.JOURNAL_ENTRY).first()
            .firstOrNull { (it.payload as WritingDraftPayload.JournalDraft).sectionId == sectionId }
    }
}
