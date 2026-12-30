package dev.readonmob.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.text.ReaderSettings
import dev.readonmob.reader.text.TextParagraph
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextSlide
import java.io.File
import org.junit.Rule

internal abstract class ClosingCoverFixture {
    @get:Rule val rule = createComposeRule()

    protected val ready = TextReaderState.Ready(
        bookId = "b1", bookTitle = "Harbor Nights", chapters = emptyList(), chapterIndex = 0, previous = null,
        current = TextSlide(listOf(TextParagraph("The lantern lit the stone pier.")), 0, 6), next = null,
        canGoBack = false, canGoForward = false, settings = ReaderSettings(), isPreview = false,
    )
    protected var state by mutableStateOf<TextReaderState>(ready)
    protected var closed = 0
    protected var pageBuilt = 0
    protected var onShelf = true
    protected lateinit var cover: ClosingCover
    protected lateinit var open: ClosingCover

    protected fun show(speed: Float = 1f) {
        rule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides speed) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    BookOpenTransitionHost(
                        textState = state, openingBook = null, openRequestToken = 0, settledOpenToken = 0, onOpenSettled = {},
                        coverFileFor = { File("/nonexistent") }, onCloseReader = { closed++; state = TextReaderState.Closed },
                        onPauseTimer = {}, onResumeTimer = {},
                        closedContent = {
                            cover = requireNotNull(LocalClosingCover.current)
                            Box(Modifier.fillMaxSize()) {
                                Text("The shelf", Modifier.align(Alignment.BottomCenter))
                                if (onShelf) {
                                    val fit = Hardcover.standing(120f, 60_000, 1.5f)
                                    StandingBook(null, "b1", "Harbor Nights", null, CoverLook(60_000, 1f), fit, Modifier.padding(start = 40.dp, top = 90.dp).testTag("book"))
                                }
                            }
                        },
                        readyContent = { page, _, _ ->
                            val cover = requireNotNull(LocalClosingCover.current)
                            SideEffect { pageBuilt++; cover.enabled = true }
                            open = cover
                            Box(Modifier.dragToShut(cover)) {
                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { Text(page.current.paragraphs.first().text) }
                            }
                        },
                    )
                }
            }
        }
        // The cover is drawn some time after the page.
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
    }

    protected fun finger(what: TouchInjectionScope.() -> Unit) = rule.onRoot().performTouchInput(what)

    protected fun swipe(right: Boolean) {
        finger { if (right) swipe(Offset(width * 0.3f, centerY), Offset(width * 0.9f, centerY), 200) else swipe(Offset(width * 0.9f, centerY), Offset(width * 0.3f, centerY), 200) }
        rule.waitForIdle()
    }
}
