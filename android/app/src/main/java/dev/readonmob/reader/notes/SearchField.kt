package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderIconMark
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.SearchedLettersOnly
import dev.readonmob.reader.solidRoundEnd

/**
 * The search field at the bottom of the screen. The words stay in [field], and the cross clears them. For the left hand
 * the field is turned around, so its round end and the cross are on the left. The words keep their own direction.
 */
@Composable
internal fun SearchField(field: TextFieldState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val hint = stringResource(R.string.search_hint)
    val leftHanded = LocalLeftHanded.current
    val reading = LocalLayoutDirection.current
    val order = when {
        !leftHanded -> reading
        reading == LayoutDirection.Ltr -> LayoutDirection.Rtl
        else -> LayoutDirection.Ltr
    }
    val style = ReaderType.title(fontSize = 18.sp, lineHeight = 24.sp)
    BasicTextField(
        state = field,
        inputTransformation = SearchedLettersOnly,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = hint },
        textStyle = style.copy(color = colors.onSurface),
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { keyboard?.hide() },
        cursorBrush = SolidColor(colors.primary),
        decorator = { words ->
            CompositionLocalProvider(LocalLayoutDirection provides order) {
                Row(
                    Modifier.solidRoundEnd(colors.surfaceContainer).heightIn(min = 50.dp).padding(start = 14.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReaderIconMark(ReaderIcon.SEARCH, color = colors.onSurface, size = 24.dp)
                    CompositionLocalProvider(LocalLayoutDirection provides reading) {
                        Box(Modifier.weight(1f).padding(start = if (leftHanded) 0.dp else 12.dp, end = if (leftHanded) 12.dp else 0.dp)) {
                            if (field.text.isEmpty()) Text(hint, style = style, color = colors.onSurfaceVariant, maxLines = 1)
                            words()
                        }
                    }
                    if (field.text.isNotEmpty()) {
                        ReaderIconButton(ReaderIcon.CROSS, stringResource(R.string.search_clear), { field.clearText() }, tint = colors.onSurface, iconSize = 22.dp)
                    } else if (leftHanded) {
                        // The words begin in the same place before and after the first letter.
                        Spacer(Modifier.size(48.dp))
                    }
                }
            }
        },
    )
}
