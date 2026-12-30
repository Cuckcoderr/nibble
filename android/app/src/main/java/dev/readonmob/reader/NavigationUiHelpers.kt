package dev.readonmob.reader

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged

internal object LibraryViewPreference {
    internal const val KEY_LIBRARY_GRID_VIEW = "library_grid_view"

    fun isGridView(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(KEY_LIBRARY_GRID_VIEW, true)

    fun setGridView(preferences: SharedPreferences, gridView: Boolean) {
        preferences.edit().putBoolean(KEY_LIBRARY_GRID_VIEW, gridView).apply()
    }
}

internal val NavigationStateSaver: Saver<NavigationState, String> = Saver(
    save = { NavigationStateCodec.encode(it) },
    restore = { NavigationStateCodec.decode(it) },
)

@Composable
internal fun rememberAnchoredLazyListState(
    anchor: ListScrollAnchor,
    hasContent: Boolean,
    onAnchorChange: (ListScrollAnchor) -> Unit,
    resetKey: Any? = null,
): LazyListState {
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = anchor.index.coerceAtLeast(0),
        initialFirstVisibleItemScrollOffset = anchor.offset.coerceAtLeast(0),
    )
    val latestOnAnchorChange by rememberUpdatedState(onAnchorChange)
    val latestAnchor by rememberUpdatedState(anchor)
    var appliedInitialAnchor by remember { mutableStateOf(anchor.index == 0 && anchor.offset == 0) }
    var lastResetKey by remember { mutableStateOf(resetKey) }

    LaunchedEffect(hasContent) {
        if (hasContent && !appliedInitialAnchor) {
            appliedInitialAnchor = true
            val total = listState.layoutInfo.totalItemsCount
            val targetIndex = if (total > 0) latestAnchor.index.coerceIn(0, total - 1) else latestAnchor.index.coerceAtLeast(0)
            listState.scrollToItem(targetIndex, latestAnchor.offset.coerceAtLeast(0))
        }
    }

    LaunchedEffect(resetKey) {
        if (resetKey != lastResetKey) {
            lastResetKey = resetKey
            appliedInitialAnchor = true
            listState.scrollToItem(0, 0)
        }
    }

    LaunchedEffect(listState, hasContent) {
        if (!hasContent) return@LaunchedEffect
        snapshotFlow {
            ListScrollAnchor(
                index = listState.firstVisibleItemIndex,
                offset = listState.firstVisibleItemScrollOffset,
            )
        }
            .distinctUntilChanged()
            .collect { current -> latestOnAnchorChange(current) }
    }

    return listState
}

@Composable
internal fun ReturnOriginBar(
    backLabel: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ReaderTokens.Spacing.minTouchTarget),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = ReaderTokens.Spacing.minTouchTarget)
                .clip(RoundedCornerShape(ReaderTokens.Spacing.controlRadius))
                .clickable(role = Role.Button, onClick = onBack)
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ReaderIconMark(ReaderIcon.BACK, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = backLabel,
                style = ReaderType.ui(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun StatusNoticeBanner(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(ReaderTokens.Spacing.panelRadius)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainer, shape)
            .border(1.dp, colors.outlineVariant, shape)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = message,
            style = ReaderType.ui(fontSize = 14.sp, lineHeight = 20.sp),
            color = colors.onSurface,
        )
        if (actionLabel != null && onAction != null) {
            ActionTextButton(label = actionLabel, onClick = onAction)
        }
    }
}

@Composable
internal fun FocusedItemSurface(
    focused: Boolean,
    label: String? = null,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    if (!focused) {
        content()
        return
    }
    val shape = RoundedCornerShape(ReaderTokens.Spacing.panelRadius)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainer, shape)
            .border(1.dp, colors.primary, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = ReaderType.ui(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
                color = colors.primary,
            )
        }
        content()
    }
}

@Composable
internal fun missingSearchResultText(kind: SearchResultKind): String = when (kind) {
    SearchResultKind.BOOK -> stringResource(R.string.search_missing_book_result)
    SearchResultKind.NOTE -> stringResource(R.string.search_missing_note_result)
    SearchResultKind.JOURNAL -> stringResource(R.string.search_missing_journal_result)
}
