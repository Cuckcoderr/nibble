package dev.readonmob.reader.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.data.GoalTypeIds
import dev.readonmob.reader.rememberReaderHaptics
import java.io.File
import kotlinx.coroutines.delay

/** The goal in words with its two buttons. A null [lower] or [raise] has nowhere to go, and its button is pale. */
@Composable
internal fun GoalSentence(sentence: AnnotatedString, lower: String?, raise: String?, onLower: () -> Unit, onRaise: () -> Unit) {
    val left = LocalLeftHanded.current
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            sentence, modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.onSurface,
            style = ReaderType.title(24.sp, 32.sp).copy(letterSpacing = (-0.3).sp).fullLines(),
        )
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier, Arrangement.spacedBy(8.dp)) {
            StepButton(plus = false, lower, onLower)
            StepButton(plus = true, raise, onRaise)
        }
    }
    val frame = Modifier.fillMaxWidth().padding(bottom = 12.dp)
    if (LocalDensity.current.fontScale >= 1.3f) {
        Column(frame) {
            words(Modifier)
            controls(Modifier.align(if (left) Alignment.Start else Alignment.End).offset(x = if (left) -14.dp else 14.dp))
        }
    } else {
        Row(frame, verticalAlignment = Alignment.CenterVertically) {
            words(Modifier.weight(1f))
            controls(Modifier.offset(x = 14.dp))
        }
    }
}

/** One step for a tap. Holding it goes on stepping. */
@Composable
private fun StepButton(plus: Boolean, name: String?, onStep: () -> Unit) {
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    val haptics = rememberReaderHaptics()
    val step by rememberUpdatedState { haptics.slide(); onStep() }
    val more by rememberUpdatedState(name != null)
    var held by remember { mutableStateOf(false) }
    // A pale button has no number to say, and TalkBack still needs a name for it.
    val pale = stringResource(if (plus) R.string.activity_more else R.string.activity_less)
    LaunchedEffect(pressed) {
        if (!pressed) return@LaunchedEffect
        held = false
        delay(HOLD_MS)
        while (more) {
            held = true
            step()
            delay(REPEAT_MS)
        }
    }
    val ink = MaterialTheme.colorScheme.onSurface.let { if (name == null) it.copy(alpha = ReaderTokens.Spacing.disabledAlpha) else it }
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .clickable(presses, ripple(), enabled = name != null, role = Role.Button) { if (held) held = false else step() }
            .semantics { contentDescription = name ?: pale },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(20.dp)) {
            val line = 2.2.dp.toPx()
            drawLine(ink, Offset(0f, center.y), Offset(size.width, center.y), line, StrokeCap.Round)
            if (plus) drawLine(ink, Offset(center.x, 0f), Offset(center.x, size.height), line, StrokeCap.Round)
        }
    }
}

private const val HOLD_MS = 450L
private const val REPEAT_MS = 110L

/** How far each goal is: a bar for minutes, a part for each day, and a cover for each book. */
@Composable
internal fun GoalPicture(data: Progress, view: GoalView, coverFile: (String) -> File, ratios: suspend (List<String>) -> Map<String, Float>) {
    val target = view.target ?: 0
    when {
        view.type == GoalTypeIds.WEEKLY_DAYS && target > 0 -> DayParts(view.amount.toInt(), target)
        view.type == GoalTypeIds.ANNUAL_BOOKS && target <= GoalSentences.MOST_COVERS -> {
            val books = remember(data, view.countsRereads, view.start) { GoalSentences.yearBooks(data, view) }
            if (books.size > GoalSentences.MOST_COVERS || (target == 0 && books.isEmpty())) ShareBar(view.amount, target) else GoalCovers(books, target, coverFile, ratios)
        }
        else -> ShareBar(view.amount, target)
    }
}

@Composable
private fun ShareBar(amount: Long, target: Int) =
    ProgressBar(if (target == 0) 0f else amount / target.toFloat(), 22.dp, round = 11.dp, square = 3.dp, Modifier.padding(top = 0.dp))

@Composable
private fun DayParts(done: Int, target: Int) {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxWidth().height(22.dp)) {
        val gap = 6.dp.toPx()
        val part = Size((size.width - gap * (target - 1)) / target, size.height)
        repeat(target) { i ->
            roundEnd(if (i < done) colors.primary else colors.mode.unfilled, Offset(i * (part.width + gap), 0f), part, 3.dp.toPx(), 11.dp.toPx())
        }
    }
}

private const val COVER = 25f
private const val COVER_GAP = 6f
private const val IN_A_ROW = 10
private const val COMING = 22f

/** Ten in a row: a cover for each finished book, then an outline for each one to come. A row that is too wide shrinks. */
@Composable
private fun GoalCovers(books: List<ClassifiedFinish>, target: Int, coverFile: (String) -> File, ratios: suspend (List<String>) -> Map<String, Float>) {
    val shapes by produceState(emptyMap<String, Float>(), books) { value = ratios(books.map { it.run.bookId }) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.5.dp)) {
        val room = maxWidth.value.coerceAtMost(400f)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            (0 until maxOf(books.size, target)).chunked(IN_A_ROW).forEach { row ->
                val spans = row.map { i -> books.getOrNull(i)?.run?.let { Hardcover.standing(COVER, it.wordCount, shapes[it.bookId] ?: Hardcover.ORDINARY_RATIO).span } ?: COMING }
                val scale = ((room - COVER_GAP * (row.size - 1)) / spans.sum()).coerceAtMost(1f)
                val height = COVER * Hardcover.ORDINARY_RATIO * scale
                Row(Modifier.height(height.dp), Arrangement.spacedBy(COVER_GAP.dp), Alignment.Bottom) {
                    row.forEach { i ->
                        val book = books.getOrNull(i)?.run
                        if (book != null) {
                            SmallBook(book.bookId, book.title, book.author, book.wordCount, height, shapes[book.bookId], coverFile)
                        } else {
                            Box(Modifier.size((COMING * scale).dp, height.dp).border(1.3.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)))
                        }
                    }
                }
            }
        }
    }
}
