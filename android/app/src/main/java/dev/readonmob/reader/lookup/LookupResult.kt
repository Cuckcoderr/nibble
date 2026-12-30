package dev.readonmob.reader.lookup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.LocalBookFamily
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.ReaderType.tightLines
import dev.readonmob.reader.WordButton

private val LineText = ReaderType.ui(fontSize = 17.sp, lineHeight = 24.sp).fullLines()
private val SmallText = ReaderType.ui(fontSize = 16.sp, lineHeight = 24.sp).fullLines()
private val RowText = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp).fullLines()
private val MeaningShape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 40.dp, bottomEnd = 40.dp)

@Composable
private fun headwordStyle() = ReaderType.book(fontSize = 30.sp, lineHeight = 38.sp).tightLines()

/** The looked up word and everything the dictionary says about it. The rows that few readers need start below [roomHeight]. */
@Composable
internal fun LookupResult(
    field: TextFieldState,
    typing: Boolean,
    state: DictionaryQueryState,
    answer: LookupAnswer?,
    chosen: LookupMeaning?,
    saves: MeaningSaves,
    words: List<String>,
    canTapAbove: Boolean,
    roomHeight: Dp,
    cornerRoom: Dp,
    leftHanded: Boolean,
    onType: () -> Unit,
    onTyped: () -> Unit,
    onLookUp: (String) -> Unit,
    onChoose: (String) -> Unit,
    onSavedWords: (() -> Unit)?,
    onAskAi: () -> Unit,
    onRetry: () -> Unit,
    onRepair: (() -> Unit)?,
    onCredits: (DictionaryLookupResult) -> Unit,
    onManage: (() -> Unit)?,
) {
    val query = field.text.toString()
    Column(Modifier.fillMaxWidth().heightIn(min = roomHeight)) {
        if (typing) {
            WordField(field, onTyped, stringResource(if (canTapAbove) R.string.look_up_tap_or_type else R.string.lookup_input_hint))
            WordButtons(words, cornerRoom, leftHanded, onLookUp)
        }
        when (state) {
            DictionaryQueryState.Idle -> Unit
            is DictionaryQueryState.Loading -> {
                if (!typing) QueryHeadword(state.rawQuery, onType)
                LoadingLine(state)
            }
            is DictionaryQueryState.Match -> answer?.let { AnswerRows(it, typing, query, chosen, saves, onType, onChoose, onSavedWords) }
            is DictionaryQueryState.Miss -> {
                if (!typing) QueryHeadword(state.rawQuery, onType)
                Line(stringResource(R.string.lookup_miss_title, sentenceWords(state.rawQuery)))
                if (state.phraseWordSuggestions.isNotEmpty()) Line(stringResource(R.string.lookup_phrase_words_heading))
                WordButtons(state.phraseWordSuggestions, cornerRoom, leftHanded, onLookUp)
                if (state.suggestions.isNotEmpty()) Line(stringResource(R.string.lookup_suggestions_heading))
                WordButtons(state.suggestions.map { it.headword }.distinct(), cornerRoom, leftHanded, onLookUp)
            }
            is DictionaryQueryState.Error -> {
                if (!typing) QueryHeadword(state.rawQuery, onType)
                Line(state.error.message, MaterialTheme.colorScheme.error)
                LookupRow(stringResource(R.string.search_retry), onRetry)
                onRepair?.let { LookupRow(stringResource(R.string.dict_repair_action), it) }
            }
        }
        if (state != DictionaryQueryState.Idle && state !is DictionaryQueryState.Loading) AskAiRow(onAskAi)
    }
    if (state is DictionaryQueryState.Match) {
        val dictionaries = state.results.filter { it.editionId.isNotEmpty() }.distinctBy { it.editionId }
        dictionaries.forEach { entry ->
            val label = if (dictionaries.size == 1) {
                stringResource(R.string.lookup_license_attribution)
            } else {
                val name = if (dictionaries.count { it.languageName == entry.languageName } == 1) entry.languageName else entry.editionName
                stringResource(R.string.lookup_edition_credits_link, name)
            }
            LookupRow(label, { onCredits(entry) })
        }
        state.partialErrors.values.firstOrNull()?.let { Line(it.message) }
    }
    onManage?.let { LookupRow(stringResource(R.string.lookup_manage_dictionaries), it) }
}

@Composable
private fun ColumnScope.AnswerRows(
    answer: LookupAnswer,
    typing: Boolean,
    query: String,
    chosen: LookupMeaning?,
    saves: MeaningSaves,
    onType: () -> Unit,
    onChoose: (String) -> Unit,
    onSavedWords: (() -> Unit)?,
) {
    var olderOpen by rememberSaveable(query) { mutableStateOf(false) }
    var originOpen by rememberSaveable(query) { mutableStateOf(false) }
    val meaning = @Composable { item: LookupMeaning -> MeaningRow(item, item.id == chosen?.id, saves, onSavedWords) { onChoose(item.id) } }
    var word: String? = if (typing) query.trim() else null
    answer.groups.forEachIndexed { index, group ->
        if (group.headword != word) {
            Headword(group.headword, group.kind, group.sound, onType, if (index == 0) 0.dp else 14.dp)
        } else {
            KindLine(group.kind, group.sound, Modifier.padding(start = 28.dp, end = 54.dp, top = if (index == 0) 4.dp else 14.dp, bottom = 6.dp))
        }
        word = group.headword
        group.meanings.forEach { meaning(it) }
    }
    Spacer(Modifier.height(10.dp))
    if (answer.older.isNotEmpty()) {
        val numbers = stringArrayResource(R.array.look_up_numbers)
        val count = answer.older.size
        LookupRow(pluralStringResource(R.plurals.look_up_older, count, numbers.getOrNull(count - 1) ?: count.toString()), { olderOpen = !olderOpen }, olderOpen)
        if (olderOpen) answer.older.forEach { meaning(it) }
    }
    if (answer.origins.isNotEmpty()) {
        LookupRow(stringResource(R.string.look_up_origin), { originOpen = !originOpen }, originOpen)
        if (originOpen) answer.origins.forEach { Line(it) }
    }
}

/** The words as the reader sent them. A whole passage stops after three lines, so the single words stay in view. */
@Composable
private fun QueryHeadword(query: String, onType: () -> Unit) = Headword(query.trim(), null, null, onType, maxLines = 3)

/** The word in the book's letters. A tap turns it into a field. */
@Composable
private fun Headword(word: String, kind: String?, sound: String?, onType: () -> Unit, above: Dp = 0.dp, maxLines: Int = Int.MAX_VALUE) {
    FlowRow(Modifier.padding(start = 28.dp, end = 54.dp, top = above, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(19.dp)) {
        Text(
            text = word,
            modifier = Modifier
                .clickable(onClickLabel = stringResource(R.string.lookup_edit_query), onClick = onType)
                .semantics { heading() },
            style = headwordStyle(),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        KindLine(kind, sound, Modifier.padding(top = 11.dp))
    }
}

/** A line such as "verb, /kənˈveɪ/". */
@Composable
private fun KindLine(kind: String?, sound: String?, modifier: Modifier) {
    if (kind == null && sound == null) return
    val book = LocalBookFamily.current
    val text = buildAnnotatedString {
        append(listOfNotNull(kind, sound).joinToString(", "))
        sound?.let { addStyle(SpanStyle(fontFamily = book), length - it.length, length) }
    }
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = SmallText)
}

/** One meaning. A tap chooses it, and a second tap lets it go. The chosen one also shows its synonyms. */
@Composable
private fun MeaningRow(meaning: LookupMeaning, chosen: Boolean, saves: MeaningSaves, onSavedWords: (() -> Unit)?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val saved = saves.isSaved(meaning.key)
    Column(
        modifier = Modifier
            .padding(start = 16.dp, end = 24.dp, bottom = 4.dp)
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clip(MeaningShape)
            .background(if (chosen) colors.primary else Color.Transparent)
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)
            .padding(start = 12.dp, end = 30.dp, top = if (chosen) 10.dp else 5.dp, bottom = if (chosen) 10.dp else 5.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        val ink = if (chosen) colors.onPrimary else colors.onSurface
        Text(
            text = buildAnnotatedString {
                append(meaning.text)
                meaning.usage?.let {
                    append(" ")
                    withStyle(SpanStyle(color = if (chosen) ink else colors.onSurfaceVariant)) { append(it) }
                }
            },
            color = ink,
            style = LineText,
        )
        if (chosen && meaning.synonyms.isNotEmpty()) Text(meaning.synonyms.joinToString(", "), color = ink, style = SmallText)
        val failure = saves.failure(meaning.key)
        val status = when {
            saves.isSaving(meaning.key) -> stringResource(R.string.lookup_saving_state)
            saved -> stringResource(R.string.lookup_saved_state)
            failure != null -> stringResource(R.string.lookup_save_failed, failure)
            else -> null
        }
        if (status != null) {
            Text(
                text = status,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (chosen) ink else if (failure != null) colors.error else colors.onSurfaceVariant,
                style = SmallText.copy(fontWeight = FontWeight.Medium),
            )
        }
    }
    if (chosen && saved && onSavedWords != null) LookupRow(stringResource(R.string.look_up_saved_words), onSavedWords)
}

@Composable
private fun WordField(field: TextFieldState, onDone: () -> Unit, hint: String) {
    val colors = MaterialTheme.colorScheme
    val style = headwordStyle().copy(color = colors.onSurface)
    BasicTextField(
        state = field,
        modifier = Modifier
            .padding(start = 28.dp, end = 28.dp, bottom = 12.dp)
            .fillMaxWidth()
            .semantics { contentDescription = hint },
        textStyle = style,
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { onDone() },
        cursorBrush = SolidColor(colors.primary),
        decorator = { words ->
            Column {
                Box(Modifier.heightIn(min = 38.dp), contentAlignment = Alignment.CenterStart) {
                    if (field.text.isEmpty()) Text(hint, Modifier.clearAndSetSemantics { }, colors.onSurfaceVariant, style = LineText)
                    words()
                }
                HorizontalDivider(thickness = 2.dp, color = colors.primary)
            }
        },
    )
}

/** The words keep [cornerRoom] free on the corner's side, so the corner covers none of them. */
@Composable
private fun WordButtons(words: List<String>, cornerRoom: Dp, leftHanded: Boolean, onLookUp: (String) -> Unit) {
    if (words.isEmpty()) return
    val beside = maxOf(cornerRoom, 28.dp)
    val sides = Modifier.absolutePadding(left = if (leftHanded) beside else 28.dp, right = if (leftHanded) 28.dp else beside)
    FlowRow(sides, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        words.forEach { WordButton(it, { onLookUp(it) }) }
    }
}

@Composable
private fun LoadingLine(state: DictionaryQueryState.Loading) {
    Row(
        modifier = Modifier.padding(horizontal = 28.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text(
            text = if (state.installingBuiltIn) stringResource(R.string.lookup_loading_install) else stringResource(R.string.lookup_loading, sentenceWords(state.rawQuery)),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = SmallText,
        )
    }
}

@Composable
internal fun Line(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, Modifier.padding(start = 28.dp, end = 54.dp, top = 2.dp, bottom = 8.dp), color, style = SmallText)

/** Takes [drawn] on the page, or more for longer words. The row can be touched over at least 48 dp around the same middle. */
private fun Modifier.touchRoom(drawn: Dp) = layout { measurable, constraints ->
    val shown = maxOf(measurable.minIntrinsicHeight(constraints.maxWidth), drawn.roundToPx())
    val row = measurable.measure(constraints.copy(minHeight = maxOf(shown, ReaderTokens.Spacing.minTouchTarget.roundToPx())))
    layout(row.width, shown) { row.placeRelative(0, (shown - row.height) / 2) }
}

/** A row of the panel as plain words. [open] says for TalkBack whether its lines are showing. */
@Composable
internal fun LookupRow(label: String, onClick: () -> Unit, open: Boolean? = null) = LookupRow(AnnotatedString(label), onClick, open)

@Composable
private fun LookupRow(label: AnnotatedString, onClick: () -> Unit, open: Boolean? = null) {
    val state = open?.let { stringResource(if (it) R.string.look_up_open else R.string.look_up_closed) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .touchRoom(46.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { state?.let { stateDescription = it } }
            .padding(horizontal = 28.dp, vertical = 5.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(label, style = RowText) }
}

@Composable
private fun AskAiRow(onClick: () -> Unit) {
    val ask = stringResource(R.string.lookup_ask_ai)
    val whole = stringResource(R.string.look_up_ask_ai_row, ask)
    val quiet = SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Normal, fontSize = 16.sp)
    val label = buildAnnotatedString {
        append(whole)
        val end = whole.indexOf(ask) + ask.length
        addStyle(quiet, end, whole.length)
    }
    LookupRow(label, onClick)
}
