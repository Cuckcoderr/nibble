package dev.readonmob.reader.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.SearchedLettersOnly

/** The field at the foot of the page of words, in the look of the approved Search. It takes the focus when it opens. */
@Composable
internal fun FindField(field: TextFieldState, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.words_find_field)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(
        Modifier.navigationBarsPadding().padding(horizontal = 22.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 50.dp)
            .drawBehind { roundEnd(colors.surfaceContainer, Offset.Zero, size, square = 4.dp.toPx(), round = 25.dp.toPx()) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.padding(start = 17.dp).size(18.dp)) {
            val line = 1.8.dp.toPx()
            val radius = 7.dp.toPx()
            val middle = Offset(radius + line / 2, radius + line / 2)
            drawCircle(colors.onSurface, radius, middle, style = Stroke(line))
            val edge = middle + Offset(radius, radius) * 0.72f
            drawLine(colors.onSurface, edge, Offset(size.width - line / 2, size.height - line / 2), line, StrokeCap.Round)
        }
        val style = ReaderType.ui(18.sp, 26.sp, color = colors.onSurface)
        BasicTextField(
            state = field,
            inputTransformation = SearchedLettersOnly,
            modifier = Modifier.weight(1f).padding(start = 15.dp).focusRequester(focus).semantics { contentDescription = label },
            textStyle = style,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(colors.primary),
            decorator = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (field.text.isEmpty()) Text(label, color = colors.onSurfaceVariant, style = style, maxLines = 1)
                    inner()
                }
            },
        )
        ReaderIconButton(ReaderIcon.CLOSE, stringResource(R.string.words_find_close), onClose, tint = colors.onSurface, iconSize = 18.dp)
    }
}
