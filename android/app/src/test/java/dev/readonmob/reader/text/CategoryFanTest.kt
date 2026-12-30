package dev.readonmob.reader.text

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.WheelGeometry
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.readerColorScheme
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

private const val LIFT = 28f

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class CategoryFanTest {
    @get:Rule
    val ui = createComposeRule()

    private val names = listOf("Ideas", "Habits", "People", "Style", "Funny", "Quotes", "Places")
    private val categories = names.mapIndexed { index, name -> BookCategory("c$index", name, HighlightMarker.entries[index]) }
    private val done = mutableListOf<String>()
    private var leftHand by mutableStateOf(false)
    private var shown by mutableStateOf(categories.take(5))

    private fun showPanel(width: Dp) = ui.setContent {
        // The app's own letters, because the width of the words decides where they stand.
        MaterialTheme(colorScheme = readerColorScheme(dark = false), typography = ReaderType.material) {
            Box(Modifier.requiredSize(width, 569.dp).testTag("panel"), contentAlignment = Alignment.BottomCenter) {
                SelectionPanel(
                    categories = shown, currentId = "c0", canMark = true, dark = false, leftHanded = leftHand, asList = false,
                    actions = SelectionActions(
                        onChoose = { done += "choose ${it.name}" }, onRename = {}, onNew = {}, onNote = {}, onLookup = {},
                        onCopy = {}, onMore = {}, onRemove = { done += "remove" },
                    ),
                )
            }
        }
    }

    @Test
    fun aWiderPhoneKeepsTheWordsWhereThePictureHasThem() {
        showPanel(390.dp)
        val panel = ui.onNodeWithTag("panel").getUnclippedBoundsInRoot()
        val word = ui.onNodeWithText("More", useUnmergedTree = true).getUnclippedBoundsInRoot()
        // 28 at the side, the icon of 24 and a gap of 12.
        assertEquals(64f, (word.left - panel.left).value, 1f)
    }

    @Test
    fun aTapChoosesAndAHoldRenamesForBothHands() {
        show()
        for (hand in listOf(false, true)) {
            ui.runOnIdle { leftHand = hand; done.clear() }
            val ring = FanGeometry.ring(6)
            touch { click(at(158f, ring.middle(1))) }
            touch { longClick(at(158f, ring.middle(2)), viewConfiguration.longPressTimeoutMillis + 200L) }
            // The Note corner's own space chooses nothing.
            touch { click(at(60f, 45f)) }
            ui.runOnIdle { assertEquals(listOf("choose Habits", "rename People"), done) }
        }
    }

    @Test
    fun aDragTurnsTheFanAndTheLastSliceIsNew() {
        shown = categories
        show()
        val ring = FanGeometry.ring(8)
        touch { down(at(158f, 85f)); for (angle in 80 downTo 5 step 5) moveTo(at(158f, angle.toFloat())); up() }
        ui.runOnIdle { assertEquals("A turn must not choose", emptyList<String>(), done) }
        touch { click(at(158f, ring.middle(7) - ring.maxTurn)) }
        touch { click(at(158f, ring.middle(6) - ring.maxTurn)) }
        ui.runOnIdle { assertEquals(listOf("new", "choose Places"), done) }
    }

    /** The panel around the fan closes with it. */
    @Test
    fun aDragOutOfTheRingChoosesNothingAndIsLeftToThePanel() {
        show()
        touch { down(at(158f, 85f)); repeat(8) { moveBy(Offset(0f, 12.dp.toPx())) }; up() }
        ui.runOnIdle { assertEquals(emptyList<String>(), done) }
    }

    @Test
    fun removeStandsClearOfTheFanOnANarrowPhone() {
        showPanel(320.dp)
        for (hand in listOf(false, true)) {
            ui.runOnIdle { leftHand = hand; done.clear() }
            val panel = ui.onNodeWithTag("panel").getUnclippedBoundsInRoot()
            val fan = ui.onNodeWithTag("category_fan").getUnclippedBoundsInRoot()
            val word = ui.onNodeWithText("Remove", useUnmergedTree = true).getUnclippedBoundsInRoot()
            // The fan is as high as its reach and the room under its middle.
            val middleY = fan.bottom - (fan.bottom - fan.top - (FanGeometry.OUTER + 12f).dp)
            val across = if (hand) word.left - fan.left else fan.right - word.right
            val distance = hypot(across.value, (middleY - word.bottom).value)
            assertTrue("Remove is $distance from the middle of the fan", distance >= FanGeometry.OUTER)
            // The last letter still belongs to Remove, not to the fan under it.
            ui.onNodeWithTag("panel").performTouchInput {
                click(Offset((word.right - panel.left).toPx() - 2f, ((word.top + word.bottom) / 2 - panel.top).toPx()))
            }
            ui.runOnIdle { assertEquals(listOf("remove"), done) }
        }
    }

    private fun show() = ui.setContent {
        MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
            Box(Modifier.requiredSize(300.dp)) {
                CategoryFan(
                    categories = shown, currentId = null, newColor = HighlightMarker.STONE, dark = false, leftHanded = leftHand, lift = LIFT,
                    onChoose = { done += "choose ${it.name}" }, onRename = { done += "rename ${it.name}" }, onNew = { done += "new" },
                )
            }
        }
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) = ui.onNodeWithTag("category_fan").performTouchInput(block)

    private fun TouchInjectionScope.at(radius: Float, angle: Float): Offset {
        val (x, y) = WheelGeometry.point(radius, angle, leftHand)
        return Offset((if (leftHand) 0f else width.toFloat()) + x.dp.toPx(), height - LIFT.dp.toPx() + y.dp.toPx())
    }
}
