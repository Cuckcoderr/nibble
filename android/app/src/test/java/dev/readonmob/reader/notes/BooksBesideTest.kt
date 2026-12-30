package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class BooksBesideTest {
    @get:Rule
    val compose = createComposeRule()

    /** The books once came a frame after their slips, so a slip stood alone for a moment. */
    @Test
    fun theBooksComeInTheSameFrameAsTheirRows() {
        compose.mainClock.autoAdvance = false
        val rows = List(40) { BesideRow(it / 2, first = it % 2 == 0, last = it % 2 == 1) }
        compose.setContent {
            val list = rememberLazyListState(initialFirstVisibleItemIndex = 20)
            Box(Modifier.size(390.dp, 600.dp)) {
                BooksBeside(list, rows, 0.dp, 0.dp) { Box(Modifier.size(40.dp).testTag("book $it")) }
                LazyColumn(state = list) { items(rows.size) { Box(Modifier.fillMaxWidth().height(150.dp).testTag("row $it")) } }
            }
        }
        compose.onNodeWithTag("row 20").assertIsDisplayed()
        compose.onNodeWithTag("book 10").assertIsDisplayed()
        compose.onNodeWithTag("book 11").assertIsDisplayed()
    }
}
