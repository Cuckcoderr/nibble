package dev.readonmob.reader.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.readerColorScheme
import org.junit.Rule

internal abstract class NoteSlipFixture {
    @get:Rule
    val compose = createComposeRule()

    protected fun show(theme: AppTheme = AppTheme.LIGHT, content: @Composable () -> Unit) = compose.setContent {
        MaterialTheme(colorScheme = readerColorScheme(theme)) {
            Box(Modifier.testTag("page").background(MaterialTheme.colorScheme.background).width(234.dp)) { content() }
        }
    }
}
