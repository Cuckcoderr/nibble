package dev.readonmob.reader.appearance

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalWheelMode
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderSystemBars
import dev.readonmob.reader.ReaderTheme
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ThumbWheel
import dev.readonmob.reader.WheelChoice
import dev.readonmob.reader.WheelColors
import dev.readonmob.reader.WheelGeometry
import dev.readonmob.reader.WheelOuter
import dev.readonmob.reader.WheelSetting
import dev.readonmob.reader.prefersList
import dev.readonmob.reader.text.PageTitle
import dev.readonmob.reader.text.Passage
import dev.readonmob.reader.text.PassageAnchorResolver
import dev.readonmob.reader.text.PassageLook
import dev.readonmob.reader.text.TextAlignment
import dev.readonmob.reader.text.TextSlide
import dev.readonmob.reader.text.besideSideBars
import dev.readonmob.reader.text.pageBar
import dev.readonmob.reader.text.textAlign
import dev.readonmob.reader.tokens
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.filterNotNull

/** The passage on the page and the one after it. [fromWord] is the first word in view after the reader scrolled. */
internal data class SettingsPage(val current: TextSlide, val next: TextSlide?, val fromWord: Int? = null)

private const val HAND = "hand"

/** The page keeps this much room above the wheel's middle. */
private val WHEEL_ROOM = 330.dp

/**
 * The reader's own page above the thumb wheel. Every change shows at once and nothing is saved before Apply. The cross and
 * Back restore the old page. [pageOf] builds the page for another passage length, from the same sentence.
 */
@Composable
internal fun ReadingSettingsScreen(
    initial: AppearanceStyle,
    page: SettingsPage,
    onClose: () -> Unit,
    onApply: (AppearanceStyle) -> Unit,
    pageOf: suspend (wordLimit: Int) -> SettingsPage? = { null },
) {
    var draft by rememberSaveable(stateSaver = AppearanceStyleSaver) { mutableStateOf(initial) }
    var open by rememberSaveable { mutableStateOf("size") }
    var showNotices by rememberSaveable { mutableStateOf(false) }
    var shown by remember { mutableStateOf(page) }
    LaunchedEffect(draft.wordLimit) {
        shown = if (draft.wordLimit == initial.wordLimit) page else pageOf(draft.wordLimit) ?: shown
    }
    BackHandler(onBack = onClose)
    ReaderSystemBars(draft.theme)
    val mode = draft.theme.tokens()
    ReaderTheme(draft.theme) {
        CompositionLocalProvider(LocalWheelMode provides mode, LocalContentColor provides mode.ink) {
            val name = stringResource(R.string.reader_settings)
            val settings = wheelSettings(draft, onNotices = { showNotices = true }) { draft = it }
            val asList = prefersList()
            val low = LocalConfiguration.current.screenHeightDp < 480
            Box(
                Modifier
                    .fillMaxSize()
                    .background(mode.background)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = name },
            ) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.pageBar(below = 13.dp)) {
                        ReaderIconButton(
                            icon = ReaderIcon.CROSS,
                            contentDescription = stringResource(R.string.reader_close),
                            onClick = onClose,
                            modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
                            tint = mode.ink,
                            iconSize = 26.dp,
                        )
                        PageTitle(name, Modifier.align(Alignment.Center))
                    }
                    val wheel = @Composable { modifier: Modifier ->
                        ThumbWheel(
                            settings = settings,
                            openId = open,
                            onOpen = { open = it },
                            action = stringResource(R.string.reader_apply),
                            onAction = { onApply(draft.sanitized()) },
                            leftHanded = draft.leftHanded,
                            asList = asList,
                            modifier = modifier,
                        )
                    }
                    val preview = @Composable { modifier: Modifier -> StyledPage(shown, draft, mode, showTapSides = !asList && open == HAND, modifier) }
                    if (low) {
                        Row(Modifier.weight(1f)) {
                            if (draft.leftHanded) wheel(Modifier.weight(1f))
                            // A phone bar at the outer side must not cover words of the page.
                            preview(Modifier.weight(1f).besideSideBars(if (draft.leftHanded) WindowInsetsSides.Right else WindowInsetsSides.Left))
                            if (!draft.leftHanded) wheel(Modifier.weight(1f))
                        }
                    } else if (asList) {
                        preview(Modifier.weight(2f))
                        wheel(Modifier.weight(3f))
                    } else {
                        preview(Modifier.weight(1f))
                        val density = LocalDensity.current
                        val lift = WheelGeometry.lift(WindowInsets.navigationBars.getBottom(density) / density.density)
                        wheel(Modifier.fillMaxWidth().height(WHEEL_ROOM + lift.dp))
                    }
                }
            }
            if (showNotices) FontNoticesDialog(onDismiss = { showNotices = false })
        }
    }
}

/** The passage in the chosen style. It fades towards the wheel and scrolls when it is taller than its space. */
@Composable
private fun StyledPage(page: SettingsPage, style: AppearanceStyle, mode: ReaderTokens.Mode, showTapSides: Boolean, modifier: Modifier) {
    val look = PassageLook(
        fontSize = style.fontSizeSp,
        fontFamily = ReadingFonts.fontFamily(style.font),
        lineHeight = style.lineHeight.multiplier,
        textAlign = style.alignment.textAlign(),
        gutter = style.margin.horizontalDp.dp,
        ink = mode.ink,
        letterScale = ReadingFonts.letterScale(style.font),
    )
    val scroll = rememberScrollState()
    val place = remember(page) { page.fromWord?.let { PassageAnchorResolver.locateAnchor(page.current, it) } }
    var placeLayout by remember(page) { mutableStateOf<TextLayoutResult?>(null) }
    var placeTop by remember(page) { mutableStateOf<Float?>(null) }
    // The passage stays hidden for the frame before it stands at the reader's line.
    var ready by remember(page) { mutableStateOf(place == null) }
    LaunchedEffect(page) {
        if (place == null) scroll.scrollTo(0)
        snapshotFlow {
            val layout = placeLayout
            val top = placeTop
            if (place == null || layout == null || top == null) null else (top + layout.getLineTop(layout.getLineForOffset(place.localCharOffset))).roundToInt()
        }.filterNotNull().collect {
            scroll.scrollTo(it)
            ready = true
        }
    }
    Box(
        modifier
            .fillMaxWidth()
            .clipToBounds()
            .drawWithContent {
                if (ready) drawContent()
                val fade = size.height * 0.2f
                val top = size.height - fade
                drawRect(Brush.verticalGradient(listOf(mode.background.copy(alpha = 0f), mode.background), top, size.height), Offset(0f, top))
            },
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Passage(
                slide = page.current,
                look = look,
                onParagraphLayout = { index, layout -> if (index == place?.paragraphIndex) placeLayout = layout },
                onParagraphPositioned = { index, coords -> if (index == place?.paragraphIndex) placeTop = coords.positionInParent().y },
            )
            page.next?.let {
                Passage(it, look.neighbor(mode.quiet), Modifier.padding(top = 24.dp, bottom = 48.dp).clearAndSetSemantics { })
            }
        }
        if (showTapSides) TapSides(style.leftHanded, mode)
    }
}

/** The two parts of the page that turn passages, shown while the reader chooses a hand. */
@Composable
private fun TapSides(leftHanded: Boolean, mode: ReaderTokens.Mode) {
    Box(Modifier.fillMaxSize(), contentAlignment = if (leftHanded) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight) {
        Column(
            Modifier.fillMaxHeight().fillMaxWidth(ReaderTokens.Spacing.tapZoneFraction).padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (label in listOf(R.string.appearance_tap_previous, R.string.appearance_tap_next)) {
                Box(
                    Modifier.weight(1f).fillMaxWidth().border(2.dp, mode.blue, RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(label),
                        modifier = Modifier.background(mode.background, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                        color = mode.blue,
                        style = ReaderType.title(fontSize = 16.sp, lineHeight = 22.sp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun wheelSettings(style: AppearanceStyle, onNotices: () -> Unit, change: (AppearanceStyle) -> Unit): List<WheelSetting> {
    @Composable
    fun <T : Enum<T>> choices(id: String, name: Int, items: List<T>, chosen: T, choice: @Composable (T) -> WheelChoice, choose: (T) -> Unit): WheelSetting {
        val shown = items.map { choice(it) }
        return WheelSetting(
            id = id,
            name = stringResource(name),
            value = shown[items.indexOf(chosen)].name,
            outer = WheelOuter.Choices(shown, chosen.name) { picked -> choose(items.first { it.name == picked }) },
        )
    }
    val hands = Hand.entries
    return listOf(
        choices("color", R.string.wheel_color, AppTheme.entries, style.theme, {
            WheelChoice(it.name, stringResource(it.labelRes()), colors = it.tokens().let { mode -> WheelColors(mode.background, mode.ink) })
        }) { change(style.withTheme(it)) },
        choices("font", R.string.wheel_font, FONT_ORDER, style.font, {
            WheelChoice(it.name, stringResource(it.labelRes()), font = ReadingFonts.fontFamily(it))
        }) { change(style.withFont(it)) },
        WheelSetting(
            id = "size",
            name = stringResource(R.string.wheel_size),
            value = style.fontSizeSp.toString(),
            outer = WheelOuter.Slider(
                value = style.fontSizeSp,
                range = AppearanceStyle.MIN_FONT_SIZE..AppearanceStyle.MAX_FONT_SIZE,
                step = 1,
                low = "A",
                high = "A",
                lowSize = 14,
                highSize = 26,
            ) { change(style.withFontSize(it)) },
        ),
        choices("lines", R.string.wheel_lines, ReadingLineHeight.entries, style.lineHeight, { WheelChoice(it.name, stringResource(it.labelRes())) }) {
            change(style.withLineHeight(it))
        },
        choices("margins", R.string.wheel_margins, ReadingMargin.entries, style.margin, { WheelChoice(it.name, stringResource(it.labelRes())) }) {
            change(style.withMargin(it))
        },
        WheelSetting(
            id = "words",
            name = stringResource(R.string.wheel_words),
            value = stringResource(R.string.wheel_words_value, style.wordLimit),
            outer = WheelOuter.Slider(
                value = style.wordLimit,
                range = AppearanceStyle.MIN_WORD_LIMIT..AppearanceStyle.MAX_WORD_LIMIT,
                step = 5,
                low = AppearanceStyle.MIN_WORD_LIMIT.toString(),
                high = AppearanceStyle.MAX_WORD_LIMIT.toString(),
            ) { change(style.withWordLimit(it)) },
        ),
        choices("align", R.string.wheel_align, ALIGN_ORDER, style.alignment, { WheelChoice(it.name, stringResource(it.labelRes())) }) {
            change(style.withAlignment(it))
        },
        choices(HAND, R.string.wheel_hand, hands, if (style.leftHanded) Hand.LEFT else Hand.RIGHT, { WheelChoice(it.name, stringResource(it.label)) }) {
            change(style.withLeftHanded(it == Hand.LEFT))
        },
        WheelSetting("reset", stringResource(R.string.wheel_reset), stringResource(R.string.appearance_edit_reading_style), WheelOuter.Action(stringResource(R.string.appearance_reset_reading_style)) {
            change(style.resetReadingStyle())
        }),
        WheelSetting("notices", stringResource(R.string.wheel_notices), stringResource(R.string.appearance_font_notices), WheelOuter.Action(stringResource(R.string.wheel_open_notices), onNotices)),
    )
}

private enum class Hand(val label: Int) { RIGHT(R.string.reader_align_right), LEFT(R.string.reader_align_left) }

private val FONT_ORDER = listOf(ReadingFont.LITERATA, ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT, ReadingFont.SYSTEM_SERIF, ReadingFont.SYSTEM_SANS)

private val ALIGN_ORDER = listOf(TextAlignment.LEFT, TextAlignment.JUSTIFY, TextAlignment.RIGHT)

private fun TextAlignment.labelRes(): Int = when (this) {
    TextAlignment.LEFT -> R.string.reader_align_left
    TextAlignment.JUSTIFY -> R.string.reader_align_justify
    TextAlignment.RIGHT -> R.string.reader_align_right
}

private val AppearanceStyleSaver = listSaver<AppearanceStyle, Any?>(
    save = { s ->
        listOf(
            s.theme.id,
            s.font.id,
            s.fontSizeSp,
            s.lineHeight.id,
            s.margin.id,
            s.wordLimit,
            s.alignment.name,
            s.leftHanded,
            s.preservedThemeId,
            s.preservedFontId,
            s.preservedLineHeightId,
            s.preservedMarginId,
        )
    },
    restore = { list ->
        AppearanceStyle(
            theme = AppTheme.fromId(list[0] as? String) ?: AppTheme.LIGHT,
            font = ReadingFont.fromId(list[1] as? String) ?: ReadingFont.DEFAULT,
            fontSizeSp = (list[2] as? Int) ?: AppearanceStyle.DEFAULT_FONT_SIZE,
            lineHeight = ReadingLineHeight.fromId(list[3] as? String) ?: ReadingLineHeight.DEFAULT,
            margin = ReadingMargin.fromId(list[4] as? String) ?: ReadingMargin.DEFAULT,
            wordLimit = (list[5] as? Int) ?: AppearanceStyle.DEFAULT_WORD_LIMIT,
            alignment = (list[6] as? String)?.let { n -> TextAlignment.entries.firstOrNull { it.name == n } }
                ?: TextAlignment.LEFT,
            leftHanded = (list[7] as? Boolean) ?: false,
            preservedThemeId = list[8] as? String,
            preservedFontId = list[9] as? String,
            preservedLineHeightId = list[10] as? String,
            preservedMarginId = list[11] as? String,
        ).sanitized()
    },
)
