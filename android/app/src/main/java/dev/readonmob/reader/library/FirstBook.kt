package dev.readonmob.reader.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.BlankBook
import dev.readonmob.reader.EdgeAction
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines

/** Reading before any book was added. The blank book and the button both open the file picker. */
@Composable
internal fun FirstBook(onChoose: () -> Unit, enabled: Boolean, bottom: Dp) {
    val leftHanded = LocalLeftHanded.current
    val add = stringResource(R.string.books_add)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 42.dp, bottom = 16.dp + bottom)) {
        BlankBook(
            coverWidth = 196.dp,
            modifier = Modifier
                .padding(start = 28.dp)
                .clickable(enabled = enabled, interactionSource = null, indication = null, role = Role.Button, onClick = onChoose)
                .semantics { contentDescription = add },
            plus = true,
        )
        Text(
            text = stringResource(R.string.books_first_title),
            modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 34.dp).semantics { heading() },
            style = ReaderType.title(fontSize = 28.sp, lineHeight = 35.sp).copy(letterSpacing = (-0.5).sp).fullLines(),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.books_first_body),
            modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 8.dp).widthIn(max = 308.dp * LocalDensity.current.fontScale),
            style = ReaderType.ui(fontSize = 17.sp, lineHeight = 26.sp).fullLines(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        EdgeAction(
            label = stringResource(R.string.books_choose_file),
            onClick = onChoose,
            modifier = Modifier
                .padding(top = 35.dp)
                .align(if (leftHanded) AbsoluteAlignment.Left else AbsoluteAlignment.Right)
                .widthIn(min = 206.dp),
            leftHanded = leftHanded,
            enabled = enabled,
        )
    }
}
