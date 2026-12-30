package dev.readonmob.reader

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The sections of a tab stand just above the bottom bar, where the thumb is. TalkBack still reads them before the page. */
internal fun Modifier.sectionRow(): Modifier = semantics { isTraversalGroup = true; traversalIndex = -1f }.padding(top = 6.dp, bottom = 4.dp)

/** The room above a page without a bar at its top. A status bar taller than 40 needs no more. */
@Composable
internal fun RoomAbovePage(statusBar: Dp) = Spacer(Modifier.height((40.dp - statusBar).coerceAtLeast(0.dp)))
