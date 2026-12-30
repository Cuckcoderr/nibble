package dev.readonmob.reader.notes

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import dev.readonmob.reader.ReaderTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.ReadingSettingsScreen
import dev.readonmob.reader.appearance.SettingsPage
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.text.TextParagraph
import dev.readonmob.reader.text.TextSlide
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Run with -e dressingPictures all, or a comma list of names, on a phone at 390 by 844 dp (wm size 1080x2337, wm density
 * 443). It saves the cover page and the wheel of Reading settings for a comparison with docs/design/identity/approved.
 */
class JournalDressingPicturesTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    private class Shot(
        val book: JournalBookCard = days,
        val theme: AppTheme = AppTheme.LIGHT,
        val left: Boolean = false,
        val reading: Boolean = false,
        /** The height of the bar at the bottom edge in dp. The small phone has none of its own. */
        val bar: Int = 0,
    )

    private val green = days.copy(cloth = "forest")
    private val shots: Map<String, Shot> = buildMap {
        put("color", Shot(green))
        put("any-color", Shot(days.copy(cloth = "#C0508A")))
        for ((mode, theme) in listOf("dark" to AppTheme.DARK, "cream" to AppTheme.CREAM)) {
            put("color-$mode", Shot(green, theme = theme))
        }
        // See 21-reading-settings-size.jpg.
        put("reading", Shot(reading = true))
        put("reading-left", Shot(reading = true, left = true))
        put("color-bar", Shot(green, bar = 24))
        put("color-buttons", Shot(green, bar = 48))
        put("name-long", Shot(days.copy(name = LONG)))
    }

    @Test
    fun savePictures() {
        val asked = InstrumentationRegistry.getArguments().getString("dressingPictures")
        assumeTrue(asked != null)
        val names = if (asked == "all") shots.keys.toList() else asked.orEmpty().split(',')
        val prefix = InstrumentationRegistry.getArguments().getString("prefix").orEmpty()
        var name by mutableStateOf(names.first())
        ui.activity.runOnUiThread { ui.activity.enableEdgeToEdge() }
        ui.setContent {
            val shot = shots.getValue(name)
            ReaderTheme(readerColorScheme(shot.theme)) {
                CompositionLocalProvider(LocalLeftHanded provides shot.left, LocalReaderMotionScale provides 0f) {
                    key(name) {
                        if (shot.reading) {
                            val page = SettingsPage(TextSlide(listOf(TextParagraph(PAGE)), 0, 60), null)
                            ReadingSettingsScreen(AppearanceStyle(leftHanded = shot.left), page, {}, {})
                        } else {
                            val bars = WindowInsetsCompat.Builder()
                                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (shot.bar * LocalDensity.current.density).toInt())).build()
                            val page = @Composable { JournalCoverScreen(shot.book, failed = false, {}, {}, {}, {}) }
                            if (shot.bar == 0) page() else DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars), page)
                        }
                    }
                }
            }
        }
        val folder = File(ui.activity.getExternalFilesDir(null), "dressing").apply { mkdirs() }
        for (next in names) {
            name = next
            // Work that ends in the background reaches the screen only while the rule waits, so it waits often.
            fun pass(times: Int) = repeat(times) {
                ui.waitForIdle()
                Thread.sleep(100)
            }
            val began = SystemClock.uptimeMillis()
            pass(1)
            var picture = take()
            while (!shots.getValue(next).reading && !hasBook(picture) && SystemClock.uptimeMillis() - began < 15_000) {
                pass(1)
                picture = take()
            }
            Log.i("DressingPictures", "$next after ${SystemClock.uptimeMillis() - began} ms")
            pass(12)
            picture = take()
            File(folder, "$prefix$next.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            picture.recycle()
        }
    }

    private fun take(): Bitmap = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()).copy(Bitmap.Config.ARGB_8888, false)

    /** The cloth has more than one color along a short line. The empty page has one. */
    private fun hasBook(picture: Bitmap): Boolean {
        val y = if (picture.width > picture.height) picture.height / 2 else picture.height / 4
        val from = if (picture.width > picture.height) picture.width / 8 else picture.width / 5
        return (0 until 200).map { picture.getPixel(from + it, y) }.distinct().size > 3
    }

    private companion object {
        const val PAGE = "The wind crossed the harbor before dawn. Nobody on the quay had slept, and the first boats were already out beyond the wall, their lamps small and steady."
        const val LONG = "Notes on long winter walks along the northern coast with my sister"
        val days = JournalBookCard("days", "Days", "navy", thicknessWords = 120_000)
    }
}
