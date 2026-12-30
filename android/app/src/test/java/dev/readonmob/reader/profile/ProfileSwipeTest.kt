package dev.readonmob.reader.profile

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.readerColorScheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class ProfileSwipeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aSwipeOnAWordsPageGoesToTheNextWordAndBackToThePageUnderIt() {
        val pages = ProfilePages()
        val words = listOf("lamp", "quay", "tide")
        pages.open(ProfilePages.WORDS)
        pages.open(ProfilePages.word("lamp"))
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                ProfileScreen(ProfileUiState(), pages, PaddingValues(), null, ActivityActions({}, {}, { File("/nonexistent") }, { emptyMap() }), {}, {}, {},
                    beside = { page, step -> words.getOrNull(words.indexOf(ProfilePages.wordKey(page)) + step)?.let(ProfilePages::word) },
                ) { page, _ -> androidx.compose.material3.Text("Page of $page", androidx.compose.ui.Modifier.fillMaxSize()) }
            }
        }
        fun swipe(left: Boolean) {
            composeRule.onNodeWithText("Page of ${pages.top}").performTouchInput { if (left) swipeLeft() else swipeRight() }
            composeRule.waitForIdle()
        }
        swipe(left = true)
        assertEquals("quay", ProfilePages.wordKey(pages.top!!))
        swipe(left = true)
        swipe(left = true)
        assertEquals("The last one stays", "tide", ProfilePages.wordKey(pages.top!!))
        swipe(left = false)
        assertEquals("quay", ProfilePages.wordKey(pages.top!!))
        composeRule.runOnIdle { pages.back() }
        assertEquals(ProfilePages.WORDS, pages.top)
    }
}
