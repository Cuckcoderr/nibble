package dev.readonmob.reader.lookup

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType

/** The app that answers questions. The reader can change it before anything is sent. */
@Immutable
internal class AskAiApps(val chosen: AiTarget?, val all: () -> List<AiTarget>, val choose: (AiTarget) -> Unit)

internal val LocalAskAi = staticCompositionLocalOf<AskAiApps?> { null }

/** The exact words that will leave the phone and the app that gets them. Nothing is sent before Send. */
@Composable
internal fun AskAiStep(words: String) {
    val apps = LocalAskAi.current
    var choosing by rememberSaveable { mutableStateOf(false) }
    Text(
        text = stringResource(R.string.look_up_ask_ai_row, stringResource(R.string.lookup_ask_ai)),
        modifier = Modifier.padding(start = 28.dp, end = 54.dp, bottom = 10.dp).semantics { heading() },
        style = ReaderType.title(fontSize = 20.sp, lineHeight = 26.sp),
    )
    Line(stringResource(R.string.look_up_only_words))
    Text(words, Modifier.padding(start = 28.dp, end = 54.dp, bottom = 14.dp), style = ReaderType.book(fontSize = 23.sp, lineHeight = 35.sp))
    if (apps == null) return
    apps.chosen?.let { Line(stringResource(R.string.look_up_goes_to, it.label)) }
    if (choosing || apps.chosen == null) {
        val all = remember(apps) { apps.all() }
        Line(stringResource(if (all.isEmpty()) R.string.lookup_no_ai_target else R.string.look_up_choose_app))
        all.forEach { target -> LookupRow(target.label, { apps.choose(target); choosing = false }) }
    } else {
        LookupRow(stringResource(R.string.look_up_other_app), { choosing = true })
    }
}
