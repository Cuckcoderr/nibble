package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.CoverLook
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.JournalCoverFace
import dev.readonmob.reader.StandingBook

/** As thick as in the approved picture. */
private const val WORDS = 120_000

/**
 * The book of a Journal section beside its results, in its own cloth with its own stamp and edge. Until the saved look is
 * read the place stays empty, so no book is drawn twice.
 */
@Composable
internal fun JournalResultBook(sectionId: String, title: String, face: JournalCoverFace?, width: Dp, modifier: Modifier = Modifier) {
    val fit = remember(width) { Hardcover.standing(width.value, WORDS, Hardcover.ORDINARY_RATIO) }
    if (face == null) return Box(modifier.size(fit.span.dp, fit.height.dp))
    StandingBook(null, "journal-$sectionId", title, null, remember { CoverLook(WORDS, 1f) }, fit, modifier, journal = true, journalFace = face)
}
