package dev.readonmob.reader.lookup

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.saveable.SaverScope
import dev.readonmob.reader.AndroidHostTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class AskAiQuestionJvmTest {
    private val context = RuntimeEnvironment.getApplication()
    private val preferences = context.getSharedPreferences("ask-ai-question-test", Context.MODE_PRIVATE)
    private val askAi = AskAiHandoff(context, preferences)
    private val missing = AiTarget.InstalledApp("invented.gone", "invented.gone.Share", "Gone")
    private val present = AiTarget.InstalledApp("invented.notes", "invented.notes.Share", "Notes")

    @Before
    fun setUp() {
        preferences.edit().clear().commit()
        val component = ComponentName(present.packageName, present.activityName)
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(component)
            addIntentFilterForActivity(
                component,
                IntentFilter(Intent.ACTION_SEND).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataType("text/plain")
                },
            )
        }
    }

    @After
    fun tearDown() {
        preferences.edit().clear().commit()
    }

    @Test
    fun anAppThatDoesNotOpenKeepsTheQuestion() {
        val question = AskAiQuestion(askAi)
        question.ask("What is a lantern?")

        question.choose(missing)

        assertEquals("What is a lantern?", question.text)
        assertTrue(question.unavailable)
        assertNull(question.savedTarget)
        assertNull(askAi.savedTarget())
    }

    @Test
    fun anAppThatOpensClosesTheQuestionAndIsSaved() {
        val question = AskAiQuestion(askAi)
        question.ask("What is a lantern?")

        question.choose(present)

        assertNull(question.text)
        assertFalse(question.unavailable)
        assertEquals(present, question.savedTarget)
        assertEquals(present, askAi.savedTarget())
        assertEquals("What is a lantern?", shadowOf(context).nextStartedActivity.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun aSavedAppThatIsGoneAsksAgain() {
        askAi.saveTarget(missing)
        val question = AskAiQuestion(askAi)

        question.ask("What is a lantern?")

        assertEquals("What is a lantern?", question.text)
        assertTrue(question.unavailable)
        assertEquals(missing, askAi.savedTarget())
    }

    @Test
    fun aTurnKeepsTheQuestion() {
        askAi.saveTarget(missing)
        val question = AskAiQuestion(askAi)
        question.ask("What is a lantern?")
        val saver = AskAiQuestion.saver(askAi)

        val saved = with(saver) { SaverScope { true }.save(question) }
        val restored = saver.restore(checkNotNull(saved))!!

        assertEquals("What is a lantern?", restored.text)
        assertTrue(restored.unavailable)
        assertEquals(missing, restored.savedTarget)
    }
}
