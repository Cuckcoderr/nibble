package dev.readonmob.reader.backup

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTheme
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.FontNoticesDialog
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FontNoticesDialogTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun text(id: Int) = context.getString(id)

    /** A dialog has its own window, so only a real turn of the phone makes it low. */
    @Test
    fun fontNoticesOnAPhoneOnItsSideGiveTheTextTheWholeDialog() {
        ui.activityRule.scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        ui.waitUntil(5_000) { ui.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
        ui.setContent { ReaderTheme(AppTheme.LIGHT) { FontNoticesDialog(onDismiss = {}) } }

        val scrolls = ui.onNode(hasScrollAction() and hasAnyAncestor(isDialog()))
        // The chips scroll away with the text, so the text is not left with a line or two under them.
        scrolls.assert(hasAnyDescendant(hasText(text(R.string.appearance_font_notices_tab_literata))))
        val height = scrolls.getUnclippedBoundsInRoot().height
        assertTrue("The words have $height", height.value >= 100f)
    }
}
