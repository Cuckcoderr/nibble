package dev.readonmob.reader

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.lookup.DictionaryCreditsDialog
import dev.readonmob.reader.lookup.DictionaryCreditsText
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The shape of the app's small windows, on a real dialog window. */
@RunWith(AndroidJUnit4::class)
class ReaderDialogTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun longCreditsOnAPhoneOnItsSideKeepAnEdgeAboveAndBelow() {
        compose.activityRule.scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        compose.waitUntil(5_000) { compose.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
        val long = "An invented line of credits.\n".repeat(80)
        compose.setContent {
            ReaderTheme(AppTheme.LIGHT) {
                DictionaryCreditsDialog("Invented dictionary", DictionaryCreditsText("en-test", long, long), provenance = null, onDismiss = {})
            }
        }

        val screen = compose.activity.resources.configuration.screenHeightDp
        val window = compose.onNode(isDialog()).getUnclippedBoundsInRoot()
        assertTrue("The window is ${window.height} on a screen $screen dp high", window.height.value <= screen - 47f)
        compose.onNodeWithText("Close").assertIsDisplayed()
    }
}
