package dev.readonmob.reader.lookup

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.R
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class AskAiQuestionTurnTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theQuestionStaysWhenThePhoneTurns() {
        // A file of its own, so that no app is saved and the reader's settings stay as they are.
        val preferences = context.getSharedPreferences("ask-ai-turn-test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val askAi = AskAiHandoff(context, preferences)
        lateinit var question: AskAiQuestion
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            question = rememberAskAiQuestion(askAi)
            AskAiQuestionDialog(question)
        }
        compose.runOnIdle { question.ask("What is a lantern?") }
        val title = context.getString(R.string.ai_choose_title)
        compose.onNodeWithText(title).assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText(title).assertIsDisplayed()
        compose.runOnIdle { check(question.text == "What is a lantern?") }
    }
}
