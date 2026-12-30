package dev.readonmob.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.epub.CoverShapes
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import org.junit.Assume.assumeTrue

private const val WINDOW = 0f

/** Waits until the newest screen has been drawn. A busy phone can still show the screen before it when the app is idle. */
internal fun AndroidComposeTestRule<*, out ComponentActivity>.waitForShownFrame() {
    waitForIdle()
    val shown = CountDownLatch(1)
    runOnUiThread {
        val window = activity.window.decorView
        window.viewTreeObserver.registerFrameCommitCallback(shown::countDown)
        window.invalidate()
    }
    check(shown.await(20, TimeUnit.SECONDS)) { "The phone did not draw the screen" }
}

/**
 * Saves screens under the names of docs/design/identity/approved, to compare them. It runs only with -e [run] true, on a phone
 * that is 390 by 844 dp, and saves into a folder with that name. The drawn covers come from [COVERS], because the invented library has other pictures for some books.
 */
internal class ApprovedPictures(private val ui: AndroidComposeTestRule<*, out ComponentActivity>, private val run: String = "all51") {
    /** How far a screen that is taller than the phone has moved up, in pixels. */
    private var shift by mutableIntStateOf(0)
    private var tall by mutableFloatStateOf(WINDOW)

    fun start() {
        assumeTrue(InstrumentationRegistry.getArguments().getString(run) == "true")
        check(cover("emma").isFile) { "The drawn covers are not in $COVERS" }
        ui.activity.runOnUiThread {
            ui.activity.enableEdgeToEdge()
            // As in the manifest of the app. Without it, Android pushes a screen up under the clock when the keyboard opens.
            @Suppress("DEPRECATION") ui.activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    /** The app's own colors, without motion. A screen taller than the phone is laid out whole and moves up for each part. */
    @Composable
    fun Screen(theme: AppTheme = AppTheme.LIGHT, content: @Composable () -> Unit) = ReaderTheme(theme) {
        ReaderSystemBars(theme)
        CompositionLocalProvider(LocalReaderMotionScale provides 0f, LocalCoverLooks provides LOOKS) {
            Box(Modifier.fillMaxSize()) {
                val whole = if (tall == WINDOW) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier.offset { IntOffset(0, -shift) }.wrapContentHeight(Alignment.Top, unbounded = true).fillMaxWidth().height(tall.dp)
                }
                Box(whole) { content() }
            }
        }
    }

    /** A page of a main tab. Without [selected] the bar at the bottom is covered, as on a page over the tabs. */
    @Composable
    fun Tab(selected: AppDestination?, content: @Composable (PaddingValues) -> Unit) = Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = { if (selected != null) ReaderBottomNav(AppDestination.entries.map { it.navTab() }, selected, {}) },
        content = content,
    )

    /** [height] is the height of the drawn phone in dp when the picture shows a whole page. */
    fun save(name: String, height: Float = WINDOW) {
        ui.runOnIdle { tall = height; shift = 0 }
        settle(1_100)
        val picture = if (height == WINDOW) screenshot() else whole((height * ui.density.density).roundToInt())
        val folder = File(checkNotNull(ui.activity.getExternalFilesDir(null)), run).apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Takes the middle of the window for each part, because the phone's own bars stand at the top and the bottom. */
    private fun whole(pixels: Int): Bitmap {
        val first = screenshot()
        val out = Bitmap.createBitmap(first.width, pixels, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val margin = (80 * ui.density.density).roundToInt()
        val end = first.height - margin
        canvas.drawBitmap(first, Rect(0, 0, first.width, end), Rect(0, 0, first.width, end), null)
        var done = end
        while (done < pixels) {
            val top = done
            ui.runOnIdle { shift = top - margin }
            settle(500)
            val part = screenshot()
            canvas.drawBitmap(part, Rect(0, margin, part.width, end), Rect(0, top, part.width, top + end - margin), null)
            done += end - margin
        }
        return out
    }

    /** Covers are painted beside the main thread, and one that arrived just now still needs a frame. */
    private fun settle(millis: Long) {
        ui.waitForIdle()
        Thread.sleep(millis)
        ui.waitForShownFrame()
        Thread.sleep(200)
    }

    private fun screenshot(): Bitmap =
        checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()).copy(Bitmap.Config.ARGB_8888, false)

    companion object {
        private const val COVERS = "/data/local/tmp/all51-covers"

        /** The thousands of words and the saved place that the boards give each book. Without a place the book is read. */
        private val BOOKS = mapOf(
            "to-the-lighthouse" to (70 to 0.44f), "emma" to (160 to 0.72f), "moby-dick" to (209 to 0.31f), "walden" to (114 to 1f),
            "pride-and-prejudice" to (122 to 1f), "anna-karenina" to (350 to 1f), "the-great-gatsby" to (48 to 1f),
            "the-age-of-innocence" to (101 to 1f), "persuasion" to (83 to 1f), "jane-eyre" to (186 to 1f),
            "the-call-of-the-wild" to (32 to 1f), "middlemarch" to (317 to 1f),
        )
        val LOOKS: Map<String, CoverLook> = BOOKS.mapValues { (_, book) -> CoverLook(book.first * 1_000, book.second) }
        private val shapes = CoverShapes(::cover)

        fun cover(book: String): File = File(COVERS, "$book.jpg")
        fun words(book: String): Int = LOOKS.getValue(book).words
        suspend fun ratios(books: List<String>): Map<String, Float> = shapes.of(books)
    }
}
