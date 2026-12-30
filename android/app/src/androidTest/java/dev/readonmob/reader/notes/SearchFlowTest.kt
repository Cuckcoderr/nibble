package dev.readonmob.reader.notes

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.changeJournalLook
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class SearchFlowTest : SearchFlowFixture() {
    /** Search once showed every journal book in blue. */
    @Test
    fun aJournalBookStandsInItsOwnCloth() {
        fun cloth(): String {
            val picture = compose.onNodeWithContentDescription("Journal, Days").captureToImage().toPixelMap()
            val seen = picture[picture.width * 3 / 10, picture.height * 6 / 10].toArgb()
            fun far(other: Int) = listOf(16, 8, 0).sumOf { shift -> abs((seen shr shift and 0xFF) - (other shr shift and 0xFF)) }
            return ReaderTokens.JournalCloth.cloths.minBy { far(it.value) }.key.takeIf { far(ReaderTokens.JournalCloth.cloths.getValue(it)) < 60 }.orEmpty()
        }
        fun wear(id: String) {
            runBlocking { app.database.changeJournalLook(SECTION) { it.copy(cloth = id) } }
            compose.waitUntil("$id cloth", 15_000) { cloth() == id }
        }
        show()
        waitFor("My own")
        wear("oxblood")
        wear("sand")
    }
}
