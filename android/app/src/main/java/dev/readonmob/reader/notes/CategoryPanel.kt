package dev.readonmob.reader.notes

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.CategoryRules
import dev.readonmob.reader.library.Quiet
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** The changes one list of categories allows. [onDelete] and [onAdd] are null for the names of new books. */
internal class CategoryEdits(
    val onRename: suspend (id: String, name: String) -> CategoryChange,
    val onAdd: (suspend (name: String) -> CategoryChange)? = null,
    val onDelete: ((id: String, moveTo: String?) -> Unit)? = null,
    val usedBefore: suspend () -> List<String> = { emptyList() },
    val onUsual: (() -> Unit)? = null,
)

private const val ADDING = "add"

/**
 * One row for each category, with its name on its color. Only one row is open at a time. [marks] says how many slips a category
 * has, because deleting such a category asks where they should go.
 */
@Composable
internal fun CategoryPanel(title: String, categories: List<BookCategory>, marks: (String) -> Int, edits: CategoryEdits) {
    val colors = MaterialTheme.colorScheme
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    fun open(rename: String? = null, delete: String? = null) { renaming = rename; deleting = delete }
    WidePanel {
        Column(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 20.dp)) {
            Text(
                text = title,
                modifier = Modifier.padding(end = 46.dp, bottom = 10.dp).semantics { heading() },
                style = ReaderType.title(fontSize = 19.sp, lineHeight = 26.sp).fullLines(),
                color = colors.onSurface,
            )
            for (category in categories) key(category.id) {
                when {
                    renaming == category.id -> NameField(category.name, onSave = { edits.onRename(category.id, it) }, onClose = { open() })
                    deleting == category.id -> MoveMarks(category, categories - category, onMove = { edits.onDelete?.invoke(category.id, it); open() }, onCancel = { open() })
                    else -> FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Box(Modifier.heightIn(min = 48.dp).padding(end = 16.dp), contentAlignment = Alignment.CenterStart) { CategoryLabel(category) }
                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            val rename = stringResource(R.string.category_rename_named, category.name)
                            val delete = stringResource(R.string.category_delete_named, category.name)
                            WordButton(stringResource(R.string.category_rename), { open(rename = category.id) }, Modifier.semantics { contentDescription = rename })
                            if (edits.onDelete != null && categories.size > 1) {
                                WordButton(
                                    stringResource(R.string.notes_delete),
                                    { if (marks(category.id) == 0) { open(); edits.onDelete.invoke(category.id, null) } else open(delete = category.id) },
                                    Modifier.semantics { contentDescription = delete },
                                    colors.error,
                                )
                            }
                        }
                    }
                }
            }
            if (edits.onAdd != null) {
                val full = categories.size >= CategoryRules.MAX_CATEGORIES
                if (renaming == ADDING && !full) {
                    val before by produceState(emptyList<String>(), categories) {
                        value = edits.usedBefore().filter { name -> categories.none { it.name.equals(name, ignoreCase = true) } }
                    }
                    NameField("", onSave = edits.onAdd, onClose = { open() }, suggestions = before)
                } else {
                    WordButton(stringResource(R.string.category_add), { open(rename = ADDING) }, color = colors.primary, enabled = !full)
                    if (full) Quiet(stringResource(R.string.category_full), 15, 22)
                }
            }
            edits.onUsual?.let { WordButton(stringResource(R.string.category_usual), it, Modifier.padding(top = 8.dp)) }
        }
    }
}

/** The field keeps its own words, so fast letters cannot get lost. It closes when the name is stored. */
@Composable
private fun NameField(name: String, onSave: suspend (String) -> CategoryChange, onClose: () -> Unit, suggestions: List<String> = emptyList()) {
    val colors = MaterialTheme.colorScheme
    val field: TextFieldState = rememberTextFieldState(name)
    var problem by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    fun save() {
        if (saving) return
        saving = true
        // The change starts at once, so closing the panel in the same moment cannot stop it.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            problem = onSave(field.text.toString()).problem()
            saving = false
            if (problem == null) onClose()
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.drop(1).collect { problem = null } }
    val label = stringResource(R.string.notes_category_name_hint)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        BasicTextField(
            state = field,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
            textStyle = ReaderType.book(fontSize = 17.sp, lineHeight = 25.sp, color = colors.onSurface),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            onKeyboardAction = { save() },
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(colors.primary),
            decorator = { words ->
                Box(
                    Modifier.fillMaxWidth().border(2.dp, if (problem == null) colors.primary else colors.error, RoundedCornerShape(4.dp))
                        .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (field.text.isEmpty()) Quiet(label, 17, 25)
                    words()
                }
            },
        )
        problem?.let {
            Text(
                stringResource(it), Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = ReaderType.ui(fontSize = 15.sp, lineHeight = 22.sp), color = colors.error,
            )
        }
        if (suggestions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                suggestions.take(6).forEach { WordButton(it, { field.setTextAndPlaceCursorAtEnd(it) }, color = colors.primary) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            WordButton(stringResource(R.string.notes_save), ::save, enabled = field.text.isNotBlank() && !saving)
            WordButton(stringResource(R.string.reader_cancel), onClose)
        }
    }
}

@Composable
private fun MoveMarks(category: BookCategory, others: List<BookCategory>, onMove: (String) -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            stringResource(R.string.category_move_marks, category.name),
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp), color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            others.forEach { CategoryLabel(it, onChoose = { onMove(it.id) }) }
        }
        WordButton(stringResource(R.string.reader_cancel), onCancel)
    }
}

private fun CategoryChange.problem(): Int? = when (this) {
    is CategoryChange.Done -> null
    CategoryChange.NameEmpty -> R.string.category_name_empty
    CategoryChange.NameTooLong -> R.string.category_name_long
    CategoryChange.NameTaken -> R.string.category_name_taken
    CategoryChange.NoColorLeft -> R.string.category_full
    CategoryChange.Missing -> R.string.category_missing
}
