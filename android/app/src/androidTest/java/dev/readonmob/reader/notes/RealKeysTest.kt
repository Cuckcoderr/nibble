package dev.readonmob.reader.notes

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals

private const val WAIT_MS = 6_000L
private const val QUIET_MS = 400L

/**
 * Sends real key events to a real activity. The Compose test clock would hold back frames, and letters are lost between
 * frames.
 */
abstract class RealKeysTest {
    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val application = instrumentation.targetContext.applicationContext as Application

    protected fun type(label: String, text: String) {
        eventually("No field $label") { field(label) }.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        eventually("$label has no focus") { field(label)?.takeIf { it.isFocused } }
        // Android starts the keyboard twice when a field first gets focus, and drops a physical key sent in between. A plain
        // Compose field without any of our code loses it too. So these letters wait until the keyboard is there.
        instrumentation.uiAutomation.waitForIdle(QUIET_MS, WAIT_MS)
        instrumentation.sendStringSync(text)
    }

    protected fun tap(text: Int) = tap(application.getString(text))

    protected fun tap(label: String) {
        eventually("No button $label") {
            generateSequence(node(label)) { it.parent }.firstOrNull { it.isClickable }?.takeIf { it.isEnabled }
                ?.takeIf { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        }
    }

    protected fun assertField(label: String, expected: String) {
        eventually("No field $label") { field(label) }
        assertSoon(expected) { field(label)?.fieldText() }
    }

    /** Waits for [expected] and then checks that it stays. */
    protected fun <T> assertSoon(expected: T, value: () -> T?) {
        val end = SystemClock.uptimeMillis() + WAIT_MS
        while (value() != expected && SystemClock.uptimeMillis() < end) SystemClock.sleep(50)
        SystemClock.sleep(150)
        assertEquals(expected, value())
    }

    protected fun <T : Any> eventually(message: String, find: () -> T?): T {
        val end = SystemClock.uptimeMillis() + WAIT_MS
        while (SystemClock.uptimeMillis() < end) find()?.let { return it } ?: SystemClock.sleep(50)
        throw AssertionError("$message. The screen shows ${labels()}")
    }

    protected fun AccessibilityNodeInfo.fieldText() = if (isShowingHintText) "" else text?.toString().orEmpty()

    /** Compose hands a field's label to a child, so this climbs from the label to the field that holds the words. */
    protected fun field(label: String) =
        nodes(label).firstNotNullOfOrNull { named -> generateSequence(named) { it.parent }.firstOrNull { it.isEditable } }
            // Filled fields expose their words instead of the empty hint. Require a unique editor.
            ?: if (label == application.getString(dev.readonmob.reader.R.string.fan_name) ||
                label == application.getString(dev.readonmob.reader.R.string.journal_entry_hint)
            ) nodes(null).filter { it.isEditable && it.fieldText().isNotEmpty() }.singleOrNull() else null

    /** Android keeps a copy of the screen for tests, and it can stay old after a tap. Dropping it reads the screen itself. */
    private fun screen(): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) instrumentation.uiAutomation.clearCache()
        return instrumentation.uiAutomation.rootInActiveWindow
    }

    private fun labels(): List<String> {
        val open = ArrayDeque(listOfNotNull(screen()))
        return buildList {
            while (open.isNotEmpty()) {
                val next = open.removeFirst()
                (next.contentDescription ?: next.text)?.let { add(it.toString()) }
                repeat(next.childCount) { index -> next.getChild(index)?.let(open::add) }
            }
        }
    }

    protected fun node(label: String): AccessibilityNodeInfo? = nodes(label).firstOrNull()

    /** A heading may say the same words as the field under it. */
    private fun nodes(label: String?): Sequence<AccessibilityNodeInfo> = sequence {
        val open = ArrayDeque(listOfNotNull(screen()))
        while (open.isNotEmpty()) {
            val next = open.removeFirst()
            if (label == null || next.contentDescription?.toString() == label || next.text?.toString() == label) yield(next)
            repeat(next.childCount) { index -> next.getChild(index)?.let(open::add) }
        }
    }
}
