package dev.readonmob.reader.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.RoomAbovePage
import dev.readonmob.reader.RoundEndTabs
import dev.readonmob.reader.SwipeViews
import dev.readonmob.reader.TappedViews
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.beside
import dev.readonmob.reader.sectionRow
import kotlinx.coroutines.delay

internal enum class ProfileHalf { ACTIVITY, KEPT }

/**
 * Profile's two halves, and the pages opened from them. [activity] is null until the first numbers are ready. [page] draws a
 * page that stands on top, and [kept] draws the second half. Each page and half keeps its scroll place and what is open in it
 * until it closes. A page closes only with the function it gets, so the arrow, Back and Save all forget the same things.
 */
@Composable
internal fun ProfileScreen(
    state: ProfileUiState,
    pages: ProfilePages,
    contentPadding: PaddingValues,
    activity: ActivityPage?,
    actions: ActivityActions,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
    kept: @Composable (LazyListState) -> Unit,
    beside: (page: String, step: Int) -> String? = { _, _ -> null },
    page: @Composable (String, () -> Unit) -> Unit,
) {
    var half by rememberSaveable { mutableStateOf(ProfileHalf.ACTIVITY) }
    val holder = rememberSaveableStateHolder()
    val top = pages.top
    val key = pages.key
    val close = remember(pages, holder, key) {
        {
            // A second tap before the page is gone must not close the page under it.
            if (key != null && pages.key == key) {
                pages.back()
                holder.removeState(key.substringBefore(' '))
            }
        }
    }
    BackHandler(top != null, close)
    if (top != null && key != null) {
        holder.SaveableStateProvider(pages.number.orEmpty()) {
            if (ProfilePages.wordKey(top) == null && ProfilePages.bookId(top) == null) {
                page(top, close)
            } else {
                val before = stringResource(R.string.profile_page_before)
                val after = stringResource(R.string.profile_page_after)
                val turns = Modifier.semantics {
                    customActions = listOf(before to -1, after to 1).mapNotNull { (label, step) ->
                        beside(top, step)?.let { next -> CustomAccessibilityAction(label) { pages.turnTo(next); true } }
                    }
                }
                SwipeViews(top, beside, pages::turnTo, turns, outermost = true) { view, _ -> page(view, close) }
            }
        }
        return
    }
    holder.SaveableStateProvider("home") {
        val activityList = rememberLazyListState()
        val keptList = rememberLazyListState()
        val halves = rememberSaveableStateHolder()
        Column(Modifier.fillMaxSize().padding(contentPadding)) {
            RoomAbovePage(contentPadding.calculateTopPadding())
            if (state.error) RefreshFailed(onRetry)
            TappedViews(half, Modifier.weight(1f)) { view, _ ->
                val progress = state.progress
                halves.SaveableStateProvider(view.name) {
                    when {
                        view == ProfileHalf.KEPT -> kept(keptList)
                        activity != null && progress != null -> ActivityTab(activity, progress.today, activityList, actions)
                        !state.error -> SlowMessage()
                    }
                }
            }
            ProfileHeader(half, { half = it }, onOpenSettings)
        }
    }
}

/**
 * The tabs stand just above the bottom bar, as in Books. Settings stands beside the tabs while both are
 * whole with 8 dp between them, and else under them. Above 1.5 times text it always stands under them.
 */
@Composable
private fun ProfileHeader(half: ProfileHalf, onSelect: (ProfileHalf) -> Unit, onOpenSettings: () -> Unit) {
    val left = LocalLeftHanded.current
    Layout(
        content = {
            Halves(half, onSelect, Modifier)
            SettingsWord(onOpenSettings, Modifier)
        },
        modifier = Modifier.fillMaxWidth().sectionRow().padding(start = if (left) 28.dp else 22.dp, end = if (left) 22.dp else 28.dp),
    ) { (halves, settings), constraints ->
        val width = constraints.maxWidth
        val word = settings.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val beside = fontScale <= 1.5f && halves.maxIntrinsicWidth(constraints.maxHeight) + 8.dp.roundToPx() + word.width <= width
        val tabsWidth = if (beside) width - word.width else 0
        val tabs = halves.measure(constraints.copy(minWidth = 0, maxWidth = if (beside) tabsWidth else width, minHeight = 0))
        val height = if (beside) maxOf(tabs.height, word.height) else tabs.height + word.height
        layout(width, height) {
            if (beside) {
                tabs.placeRelative(if (left) width - tabs.width else 0, Alignment.CenterVertically.align(tabs.height, height))
                word.placeRelative(if (left) 0 else tabsWidth, Alignment.CenterVertically.align(word.height, height))
            } else {
                tabs.placeRelative(if (left) width - tabs.width else 0, 0)
                word.placeRelative(if (left) width - word.width - 6.dp.roundToPx() else 6.dp.roundToPx(), tabs.height)
            }
        }
    }
}

@Composable
private fun Halves(half: ProfileHalf, onSelect: (ProfileHalf) -> Unit, modifier: Modifier) = RoundEndTabs(
    tabs = listOf(
        ProfileHalf.ACTIVITY to stringResource(R.string.profile_tab_activity),
        ProfileHalf.KEPT to stringResource(R.string.profile_tab_kept),
    ),
    selected = half,
    onSelect = onSelect,
    modifier = modifier,
    small = true,
)

@Composable
private fun SettingsWord(onOpen: () -> Unit, modifier: Modifier) = WordButton(
    label = stringResource(R.string.settings_title),
    onClick = onOpen,
    modifier = modifier,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = ReaderType.title(16.sp, 24.sp),
    contentAlignment = Alignment.CenterEnd,
)

@Composable
private fun RefreshFailed(onRetry: () -> Unit) {
    Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 12.dp)) {
        ProfileMessage(stringResource(R.string.profile_refresh_failed))
        WordButton(stringResource(R.string.profile_retry), onRetry, color = MaterialTheme.colorScheme.primary)
    }
}

/** Says that the page is loading only when it takes longer than half a second. */
@Composable
private fun SlowMessage() {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(500)
        late = true
    }
    if (late) ProfileMessage(stringResource(R.string.profile_loading), Modifier.padding(horizontal = 28.dp, vertical = 24.dp))
}
