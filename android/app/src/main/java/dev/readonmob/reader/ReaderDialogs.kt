package dev.readonmob.reader

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlin.math.max
import kotlin.math.min

/** The space a small window keeps to each edge. */
private const val EDGE = 24f
private const val WIDEST = 320f
/** Material never makes a dialog narrower than this. */
private const val NARROWEST = 280f
/** A title, a text field and the buttons. */
private const val SHORTEST = 240f

/** The most a dialog may be wide, in dp. A phone too narrow for both edges keeps the width it had without this rule. */
internal fun dialogWidth(screen: Float): Float = if (screen - 2 * EDGE < NARROWEST) WIDEST else min(screen - 2 * EDGE, WIDEST)

/** The most a dialog may be high in the [room] its window has, in dp. The edges give way before the buttons do. */
internal fun dialogHeight(room: Float): Float = max(room - 2 * EDGE, min(room, SHORTEST))

/**
 * Every AlertDialog takes this. A phone's own dialog window can leave almost no edge at the sides, as on Samsung phones, and
 * none at the top and bottom. The room comes from the window, so it follows the bars, a turn and the keyboard.
 */
internal fun Modifier.dialogRoom(): Modifier = this then DialogRoom

private object DialogRoom : ModifierNodeElement<DialogRoomNode>() {
    override fun create() = DialogRoomNode()
    override fun update(node: DialogRoomNode) = Unit
    override fun InspectorInfo.inspectableProperties() {
        name = "dialogRoom"
    }
    override fun hashCode() = javaClass.hashCode()
    override fun equals(other: Any?) = other === this
}

private class DialogRoomNode : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val screen = currentValueOf(LocalConfiguration).screenWidthDp.toFloat()
        val width = min(constraints.maxWidth, dialogWidth(screen).dp.roundToPx())
        val height = if (constraints.hasBoundedHeight) dialogHeight(constraints.maxHeight.toDp().value).dp.roundToPx() else constraints.maxHeight
        val placed = measurable.measure(
            constraints.copy(minWidth = min(constraints.minWidth, width), maxWidth = width, minHeight = min(constraints.minHeight, height), maxHeight = height),
        )
        return layout(placed.width, placed.height) { placed.place(0, 0) }
    }
}

@Composable
internal fun ReaderAlertDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    dismissLabel: String? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val left = LocalLeftHanded.current
    val colors = MaterialTheme.colorScheme
    val dialogShape = AbsoluteRoundedCornerShape(
        topLeft = if (left) 46.dp else 5.dp,
        topRight = if (left) 5.dp else 46.dp,
        bottomLeft = 5.dp,
        bottomRight = 5.dp,
    )
    val buttonShape = AbsoluteRoundedCornerShape(
        topLeft = if (left) 24.dp else 4.dp,
        bottomLeft = if (left) 24.dp else 4.dp,
        topRight = if (left) 4.dp else 24.dp,
        bottomRight = if (left) 4.dp else 24.dp,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.dialogRoom().fillMaxWidth(),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        shape = dialogShape,
        containerColor = colors.surfaceContainer,
        title = { Text(title, style = ReaderType.title(20.sp, 26.sp).copy(lineBreak = LineBreak.Heading)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { content() } },
        confirmButton = {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            DisposableEffect(window) {
                window?.setDimAmount(PANEL_SCRIM_ALPHA)
                onDispose {}
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, if (left) Alignment.Start else Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val cancel: @Composable () -> Unit = {
                    if (dismissLabel != null) {
                        WordButton(dismissLabel, onDismiss, contentAlignment = Alignment.Center)
                    }
                }
                if (!left) cancel()
                if (destructive) {
                    WordButton(
                        confirmLabel, onConfirm,
                        color = if (enabled) colors.error else colors.onSurfaceVariant,
                        enabled = enabled,
                        contentAlignment = Alignment.Center,
                    )
                } else {
                    MainButton(
                        onClick = onConfirm,
                        modifier = Modifier.heightIn(min = 48.dp),
                        enabled = enabled,
                        shape = buttonShape,
                    ) { Text(confirmLabel) }
                }
                if (left) cancel()
            }
        },
    )
}

/**
 * For a question that changes saved data. Before Android 12, another app could draw over this window and borrow a tap.
 * It is not for the whole app, because a screen dimmer also draws over everything.
 */
@Composable
internal fun IgnoreTouchesUnderOtherApps() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window?.decorView ?: view.rootView
        val before = window.filterTouchesWhenObscured
        window.filterTouchesWhenObscured = true
        onDispose { window.filterTouchesWhenObscured = before }
    }
}

@Composable
internal fun TextPromptDialog(
    title: String,
    label: String,
    initialValue: String = "",
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    state: TextFieldState = rememberTextFieldState(initialValue, TextRange(0, initialValue.length)),
    nameIsUsed: (String) -> Boolean = { false },
) {
    var saved by remember { mutableStateOf(false) }
    var attemptedSave by remember { mutableStateOf(false) }
    fun save() {
        if (saved) return
        attemptedSave = true
        val name = state.text.toString().trim()
        if (nameError(name, nameIsUsed) != null) return
        saved = true
        onSave(name)
    }
    ReaderAlertDialog(
        title = title,
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.notes_save),
        dismissLabel = stringResource(R.string.reader_cancel),
        enabled = !saved,
        onConfirm = ::save,
    ) {
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(focus) {
            focus.requestFocus()
            keyboard?.show()
        }
        val error = if (attemptedSave) nameError(state.text.toString().trim(), nameIsUsed) else null
        OutlinedTextField(
            state = state,
            enabled = !saved,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            onKeyboardAction = KeyboardActionHandler { save() },
            label = { Text(label) },
            isError = error != null,
            supportingText = error?.let { { Text(stringResource(it)) } },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

private fun nameError(name: String, nameIsUsed: (String) -> Boolean): Int? = when {
    name.isEmpty() -> R.string.category_name_empty
    name.codePointCount(0, name.length) > 24 -> R.string.name_prompt_too_long
    nameIsUsed(name) -> R.string.name_prompt_taken
    else -> null
}
