package dev.readonmob.reader

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.lookup.DictionaryPackInfo
import dev.readonmob.reader.lookup.DictionaryRemoveConfirmDialog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers

/** Before Android 12, another app could draw over a question and borrow the tap that answers it. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class OverlayGuardTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val phone = Build.VERSION.SDK_INT

    @After
    fun putTheVersionBack() = pretend(phone)

    @Test
    fun aPageIsGuardedOnlyWhileItShowsAndOnlyBeforeAndroid12() {
        var shown by mutableStateOf(true)
        val page = composeRule.activity.window.decorView
        pretend(Build.VERSION_CODES.R)
        composeRule.setContent { if (shown) IgnoreTouchesUnderOtherApps() }
        composeRule.runOnIdle { assertTrue(page.filterTouchesWhenObscured) }
        shown = false
        composeRule.runOnIdle { assertFalse("A screen dimmer must not stop the reader", page.filterTouchesWhenObscured) }
        pretend(Build.VERSION_CODES.S)
        shown = true
        composeRule.runOnIdle { assertFalse(page.filterTouchesWhenObscured) }
    }

    @Test
    fun theWindowOfADictionaryQuestionIsGuarded() {
        pretend(Build.VERSION_CODES.R)
        composeRule.setContent { DictionaryRemoveConfirmDialog(DictionaryPackInfo("de", "German", 50, builtIn = false, editionId = "de-v1"), {}, {}) }
        composeRule.runOnIdle {
            assertEquals(true, ShadowDialog.getLatestDialog().window?.decorView?.filterTouchesWhenObscured)
            assertFalse(composeRule.activity.window.decorView.filterTouchesWhenObscured)
        }
    }

    private fun pretend(version: Int) = ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", version)
}
