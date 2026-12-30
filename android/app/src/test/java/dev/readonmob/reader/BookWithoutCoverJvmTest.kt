package dev.readonmob.reader

import android.app.Application
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookWithoutCoverJvmTest {
    /** Android writes an error for each file that it cannot open. */
    @Test
    fun aBookWithoutACoverIsDrawnWithoutOpeningAFile() = runBlocking {
        val request = BookCoverRequest(File("no-such-book/cover.png"), "no-cover", "Invented", null, widthPx = 60, heightPx = 90)

        assertNotNull(BookCoverCache.load(RuntimeEnvironment.getApplication(), request))

        assertEquals(emptyList<String>(), ShadowLog.getLogs().filter { it.tag == "BitmapFactory" }.map { it.msg })
    }
}
