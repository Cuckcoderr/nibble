package dev.readonmob.reader.lookup

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class DictionaryImportTurnTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun anImportGoesOnWhenThePhoneTurns() {
        val pack = DictionaryPackInfo("de", "German", 50, builtIn = false, editionId = "de-v1")
        val gate = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val state = DictionarySettingsState(
            context = context,
            scope = scope,
            loadPacks = { listOf(pack) },
            previewUri = { error("unused") },
            importUri = { gate.await(); pack },
            removeEdition = { error("unused") },
            repairBuiltInEdition = { error("unused") },
        )
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                fun show() = scenario.onActivity { activity ->
                    activity.setContent { rememberDictionarySettingsState(activity, state, visible = true) }
                }
                show()
                scenario.onActivity { state.confirmImportUri(Uri.parse("file:///waiting.sqlite")) }
                instrumentation.waitForIdleSync()

                scenario.recreate()
                show()
                instrumentation.waitForIdleSync()
                scenario.onActivity { assertTrue(state.importing) }

                gate.complete(Unit)
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    assertEquals(context.getString(R.string.settings_dict_imported, "German", "50 entries"), state.statusMessage)
                    assertFalse(state.importing)
                }

                scenario.moveToState(Lifecycle.State.DESTROYED)
                instrumentation.runOnMainSync { assertNull(state.statusMessage) }
            }
        } finally {
            scope.cancel()
        }
    }
}
