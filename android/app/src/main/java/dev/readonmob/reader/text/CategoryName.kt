package dev.readonmob.reader.text

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.HighlightMarker
import kotlinx.coroutines.CancellationException

/** The open name panel. [category] is the one being renamed, or null for a new one in [color]. */
@Stable
internal class CategoryNaming(val category: BookCategory?, val color: HighlightMarker, words: String = category?.name.orEmpty()) {
    val field = TextFieldState(words, if (category == null) TextRange(words.length) else TextRange(0, words.length))
    var saving by mutableStateOf(false)
        private set
    @get:StringRes
    var problem by mutableStateOf<Int?>(null)
        private set

    /** Calls [onDone] with the stored category. A refused name keeps its words and says why. */
    suspend fun save(add: suspend (String) -> CategoryChange, rename: suspend (String, String) -> CategoryChange, onDone: (BookCategory) -> Unit) {
        if (saving) return
        saving = true
        problem = null
        val name = field.text.toString()
        val change = try {
            if (category == null) add(name) else rename(category.id, name)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            saving = false
        }
        problem = when (change) {
            is CategoryChange.Done -> null
            CategoryChange.NameEmpty -> R.string.fan_name_empty
            CategoryChange.NameTooLong -> R.string.fan_name_long
            CategoryChange.NameTaken -> R.string.fan_name_taken
            CategoryChange.NoColorLeft -> R.string.fan_full
            CategoryChange.Missing, null -> R.string.fan_name_failed
        }
        if (change is CategoryChange.Done) onDone(change.category)
    }

    companion object {
        val Saver: Saver<CategoryNaming?, Any> = listSaver<CategoryNaming?, String?>(
            save = { naming -> if (naming == null) emptyList() else listOf(naming.category?.id, naming.category?.name, naming.color.id, naming.field.text.toString()) },
            restore = { (id, name, color, words) ->
                HighlightMarker.fromId(color)?.let { CategoryNaming(id?.let { id -> BookCategory(id, name.orEmpty(), it) }, it, words.orEmpty()) }
            },
        )
    }
}

/** Saves the name. It stands on the keyboard while that is open. */
@Composable
internal fun NameCorner(label: String, onClick: () -> Unit, leftHanded: Boolean, enabled: Boolean) {
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    GlassButton(
        icon = ReaderIcon.CHECK,
        label = label,
        onClick = onClick,
        modifier = Modifier.imePadding(),
        leftHanded = leftHanded,
        enabled = enabled,
        insets = if (keyboard) WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal) else WindowInsets.navigationBars,
    )
}

/** The name field in the fan's panel. In a low window the keyboard leaves one row, so the field ends beside [NameCorner]. */
@Composable
internal fun NameBesideCorner(naming: CategoryNaming, dark: Boolean, leftHanded: Boolean, onDone: () -> Unit) {
    val low = LocalConfiguration.current.screenHeightDp < LOW_WINDOW
    val beside = if (low) 72.dp else 0.dp
    Column(Modifier.absolutePadding(left = if (leftHanded) beside else 0.dp, right = if (leftHanded) 0.dp else beside)) {
        CategoryNameField(naming, dark, onDone, low)
    }
}

/**
 * The name of a category, written on its own color. The corner beside it saves the name, and [under] keeps the field clear
 * of it. A [low] panel leaves the title out. In a panel that scrolls, a refused name brings its reason into view.
 */
@Composable
internal fun CategoryNameField(naming: CategoryNaming, dark: Boolean, onDone: () -> Unit, low: Boolean = false, under: Dp = 72.dp) {
    val colors = ReaderTokens.slip(naming.color, dark)
    val label = stringResource(R.string.fan_name)
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(naming) {
        focus.requestFocus()
        keyboard?.show()
    }
    val reason = remember { BringIntoViewRequester() }
    LaunchedEffect(naming.problem) {
        if (naming.problem != null) {
            // The sentence has its size one frame later.
            withFrameNanos { }
            reason.bringIntoView()
        }
    }
    if (!low) {
        Text(
            text = stringResource(if (naming.category == null) R.string.fan_new_title else R.string.fan_rename_title),
            modifier = Modifier.semantics { heading() },
            style = ReaderType.title(fontSize = 20.sp, lineHeight = 26.sp),
        )
    }
    BasicTextField(
        state = naming.field,
        modifier = Modifier
            .padding(top = if (low) 0.dp else 14.dp)
            .fillMaxWidth()
            .focusRequester(focus)
            .semantics { if (naming.field.text.isEmpty()) contentDescription = label },
        readOnly = naming.saving,
        textStyle = ReaderType.book(fontSize = 20.sp, lineHeight = 28.sp, color = colors.text),
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        onKeyboardAction = { onDone() },
        cursorBrush = SolidColor(colors.text),
        decorator = { words ->
            Box(
                Modifier
                    .clip(RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                    .background(colors.fill)
                    .drawBehind { drawRect(colors.line, Offset(0f, size.height - 3.dp.toPx()), Size(size.width, 3.dp.toPx())) }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (naming.field.text.isEmpty()) Text(label, Modifier.clearAndSetSemantics { }, colors.text.copy(alpha = 0.6f), style = ReaderType.book(fontSize = 20.sp, lineHeight = 28.sp))
                words()
            }
        },
    )
    // The corner stands beside this room.
    Text(
        text = naming.problem?.let { stringResource(it) }.orEmpty(),
        modifier = Modifier.bringIntoViewRequester(reason).padding(top = if (low) 4.dp else 10.dp, bottom = if (low) 0.dp else under).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp),
    )
}
