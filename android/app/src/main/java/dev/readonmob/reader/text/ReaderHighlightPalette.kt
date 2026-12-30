package dev.readonmob.reader.text

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.HighlightMutationPlan
import dev.readonmob.reader.data.HighlightUndoToken
import dev.readonmob.reader.data.MovedMarks

/** What Undo puts back: one change to marks, or a note that moved with its marks. */
internal sealed interface HighlightUndo {
    data class Mark(val token: HighlightUndoToken) : HighlightUndo
    data class Move(val moved: MovedMarks) : HighlightUndo
}

/** A null [category] means that the mark was removed. */
internal data class HighlightUndoBanner(
    val category: BookCategory?,
    val undo: HighlightUndo,
    val isUndoing: Boolean = false,
    @param:StringRes val errorMessageRes: Int? = null,
)

internal data class PendingOverlapConfirmation(
    val plan: HighlightMutationPlan,
    val category: BookCategory,
    val selection: ExactTextSelection,
)

internal data class HighlightSaveFailure(
    @param:StringRes val messageRes: Int,
    val category: BookCategory,
    val selection: ExactTextSelection,
)

internal data class ReaderHighlightUiState(
    val highlights: List<HighlightEntity> = emptyList(),
    val categories: List<BookCategory> = emptyList(),
    val isSaving: Boolean = false,
    val saveFailure: HighlightSaveFailure? = null,
    val pendingOverlap: PendingOverlapConfirmation? = null,
    val undoBanner: HighlightUndoBanner? = null,
    /** The mark the reader tapped. The fan stands under it. */
    val chosenMarkId: String? = null,
    @param:StringRes val markErrorRes: Int? = null,
    val recentlyAppliedIds: Set<String> = emptySet(),
    val inkAnimationToken: Long = 0L,
    val clearSelectionToken: Long = 0L,
) {
    val chosenMark: HighlightEntity?
        get() = chosenMarkId?.let { id -> highlights.firstOrNull { it.id == id } }
}

internal data class HighlightMarkerVisual(
    val marker: HighlightMarker,
    @param:StringRes val labelRes: Int,
    val fill: Color,
    val swatch: Color,
    val underline: Color,
)

internal object ReaderHighlightPalette {
    @StringRes
    fun labelRes(marker: HighlightMarker): Int = when (marker) {
        HighlightMarker.HONEY -> R.string.highlight_marker_honey
        HighlightMarker.SAGE -> R.string.highlight_marker_sage
        HighlightMarker.SKY -> R.string.highlight_marker_sky
        HighlightMarker.ROSE -> R.string.highlight_marker_rose
        HighlightMarker.LILAC -> R.string.highlight_marker_lilac
        HighlightMarker.TEAL -> R.string.highlight_marker_teal
        HighlightMarker.PEACH -> R.string.highlight_marker_peach
        HighlightMarker.STONE -> R.string.highlight_marker_stone
    }

    fun visualFor(marker: HighlightMarker, darkTheme: Boolean): HighlightMarkerVisual = when (marker) {
        HighlightMarker.HONEY -> HighlightMarkerVisual(
            marker = marker,
            labelRes = R.string.highlight_marker_honey,
            fill = if (darkTheme) ReaderTokens.Highlights.honeyDarkFill else ReaderTokens.Highlights.honeyLightFill,
            swatch = if (darkTheme) ReaderTokens.Highlights.honeyDarkSwatch else ReaderTokens.Highlights.honeyLightSwatch,
            underline = if (darkTheme) ReaderTokens.Highlights.honeyDarkUnderline else ReaderTokens.Highlights.honeyLightUnderline,
        )
        HighlightMarker.SAGE -> HighlightMarkerVisual(
            marker = marker,
            labelRes = R.string.highlight_marker_sage,
            fill = if (darkTheme) ReaderTokens.Highlights.sageDarkFill else ReaderTokens.Highlights.sageLightFill,
            swatch = if (darkTheme) ReaderTokens.Highlights.sageDarkSwatch else ReaderTokens.Highlights.sageLightSwatch,
            underline = if (darkTheme) ReaderTokens.Highlights.sageDarkUnderline else ReaderTokens.Highlights.sageLightUnderline,
        )
        HighlightMarker.SKY -> HighlightMarkerVisual(
            marker = marker,
            labelRes = R.string.highlight_marker_sky,
            fill = if (darkTheme) ReaderTokens.Highlights.skyDarkFill else ReaderTokens.Highlights.skyLightFill,
            swatch = if (darkTheme) ReaderTokens.Highlights.skyDarkSwatch else ReaderTokens.Highlights.skyLightSwatch,
            underline = if (darkTheme) ReaderTokens.Highlights.skyDarkUnderline else ReaderTokens.Highlights.skyLightUnderline,
        )
        HighlightMarker.ROSE -> HighlightMarkerVisual(
            marker = marker,
            labelRes = R.string.highlight_marker_rose,
            fill = if (darkTheme) ReaderTokens.Highlights.roseDarkFill else ReaderTokens.Highlights.roseLightFill,
            swatch = if (darkTheme) ReaderTokens.Highlights.roseDarkSwatch else ReaderTokens.Highlights.roseLightSwatch,
            underline = if (darkTheme) ReaderTokens.Highlights.roseDarkUnderline else ReaderTokens.Highlights.roseLightUnderline,
        )
        HighlightMarker.LILAC -> HighlightMarkerVisual(
            marker = marker,
            labelRes = R.string.highlight_marker_lilac,
            fill = if (darkTheme) ReaderTokens.Highlights.lilacDarkFill else ReaderTokens.Highlights.lilacLightFill,
            swatch = if (darkTheme) ReaderTokens.Highlights.lilacDarkSwatch else ReaderTokens.Highlights.lilacLightSwatch,
            underline = if (darkTheme) ReaderTokens.Highlights.lilacDarkUnderline else ReaderTokens.Highlights.lilacLightUnderline,
        )
        HighlightMarker.TEAL -> HighlightMarkerVisual(
            marker = marker,
            labelRes = R.string.highlight_marker_teal,
            fill = if (darkTheme) ReaderTokens.Highlights.tealDarkFill else ReaderTokens.Highlights.tealLightFill,
            swatch = if (darkTheme) ReaderTokens.Highlights.tealDarkSwatch else ReaderTokens.Highlights.tealLightSwatch,
            underline = if (darkTheme) ReaderTokens.Highlights.tealDarkUnderline else ReaderTokens.Highlights.tealLightUnderline,
        )
        HighlightMarker.PEACH -> HighlightMarkerVisual(
            marker = marker,
            labelRes = R.string.highlight_marker_peach,
            fill = if (darkTheme) ReaderTokens.Highlights.peachDarkFill else ReaderTokens.Highlights.peachLightFill,
            swatch = if (darkTheme) ReaderTokens.Highlights.peachDarkSwatch else ReaderTokens.Highlights.peachLightSwatch,
            underline = if (darkTheme) ReaderTokens.Highlights.peachDarkUnderline else ReaderTokens.Highlights.peachLightUnderline,
        )
        HighlightMarker.STONE -> HighlightMarkerVisual(
            marker = marker,
            labelRes = R.string.highlight_marker_stone,
            fill = if (darkTheme) ReaderTokens.Highlights.stoneDarkFill else ReaderTokens.Highlights.stoneLightFill,
            swatch = if (darkTheme) ReaderTokens.Highlights.stoneDarkSwatch else ReaderTokens.Highlights.stoneLightSwatch,
            underline = if (darkTheme) ReaderTokens.Highlights.stoneDarkUnderline else ReaderTokens.Highlights.stoneLightUnderline,
        )
    }

    fun visualForId(markerId: String?, darkTheme: Boolean): HighlightMarkerVisual? =
        HighlightMarker.fromId(markerId)?.let { visualFor(it, darkTheme) }
}
