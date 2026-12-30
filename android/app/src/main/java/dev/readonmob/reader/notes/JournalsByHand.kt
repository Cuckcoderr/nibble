package dev.readonmob.reader.notes

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.data.JournalPlace
import dev.readonmob.reader.rememberReaderHaptics

/**
 * The journals where the reader put them. A held book follows the finger, and two fingers size it. A hold
 * without a move opens the look of the book, which [book] says to TalkBack too. A tap opens it. Until a hold or a second finger,
 * a drag scrolls the shelf or changes the tab. [onPlace] gets the places of all books, so the others stay where they are seen.
 *
 * Under the finger a book is the picture that was there before. Only its layer moves and grows. The shelf is built with the new
 * place, and the book drawn at its new size, once the finger has left.
 */
@Composable
internal fun JournalsByHand(
    books: List<JournalBookCard>,
    width: Float,
    onPlace: (Map<String, JournalPlace>) -> Unit,
    onDress: (JournalBookCard) -> Unit = {},
    book: @Composable (JournalBookCard, Hardcover.Fit, Modifier) -> Unit,
) {
    val stored = remember(books, width) { JournalPlaces.of(books, width) }
    // Until the store has the new places, the shelf shows them from here.
    var moved by remember(books) { mutableStateOf<Pair<String, JournalPlace>?>(null) }
    // The book under the finger. Its place is read only while drawing.
    val hand = remember { HeldJournal() }
    val places = moved?.let { (id, place) -> stored + (id to place) } ?: stored
    val now by rememberUpdatedState(places)
    val place by rememberUpdatedState(onPlace)
    val dress by rememberUpdatedState(onDress)
    val haptics = rememberReaderHaptics()
    val height = books.maxOfOrNull { JournalPlaces.bottom(it, places.getValue(it.sectionId), width) } ?: 0f
    Box(Modifier.fillMaxWidth().height(height.dp)) {
        books.forEach { card ->
            key(card.sectionId) {
                val at = places.getValue(card.sectionId)
                val fit = remember(card, at.width, width) { JournalPlaces.fit(card, at, width) }
                val latest by rememberUpdatedState(card)
                val touch = Modifier.pointerInput(card.sectionId, width) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
                        var travelled = Offset.Zero
                        // The hold: still long enough with one finger, or a second finger comes.
                        val second = try {
                            withTimeout(viewConfiguration.longPressTimeoutMillis) {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.count { it.pressed } > 1) return@withTimeout true
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeout false
                                }
                                @Suppress("UNREACHABLE_CODE") false
                            }
                        } catch (_: PointerEventTimeoutCancellationException) {
                            null
                        }
                        if (second == false) return@awaitEachGesture
                        haptics.pickedUp()
                        val top = (now.values.maxOfOrNull { it.layer } ?: 0) + 1
                        var held = now.getValue(latest.sectionId)
                        var changes = second == true
                        val whole = held.width
                        hand.place = held
                        hand.id = latest.sectionId
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                // The finger is measured on the picture, which may be larger or smaller than the book on the shelf.
                                val pan = event.calculatePan() * (held.width / whole)
                                travelled += pan
                                if (travelled.getDistance() > viewConfiguration.touchSlop || event.changes.count { it.pressed } > 1) changes = true
                                if (changes) {
                                    held = JournalPlaces.changed(latest, held, width, pan.x.toDp().value, pan.y.toDp().value, event.calculateZoom()).copy(layer = top)
                                    hand.place = held
                                }
                                event.changes.forEach { it.consume() }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            // Both in one frame, so the book does not jump back for a moment.
                            if (changes) moved = latest.sectionId to held
                            hand.id = null
                        }
                        if (changes) place(now + (latest.sectionId to held)) else dress(latest)
                    }
                }
                Box(
                    Modifier
                        .layout { measurable, constraints ->
                            val drawn = measurable.measure(constraints)
                            layout(drawn.width, drawn.height) {
                                val top = if (hand.id == card.sectionId) Float.MAX_VALUE else at.layer.toFloat()
                                drawn.placeWithLayer((at.x * width).dp.roundToPx(), (at.y * width).dp.roundToPx(), top) {
                                    if (hand.id != card.sectionId) return@placeWithLayer
                                    val held = hand.place ?: return@placeWithLayer
                                    transformOrigin = TransformOrigin(0f, 0f)
                                    translationX = ((held.x - at.x) * width).dp.toPx()
                                    translationY = ((held.y - at.y) * width).dp.toPx()
                                    scaleX = held.width / at.width
                                    scaleY = scaleX
                                }
                            }
                        },
                ) { book(card, fit, touch) }
            }
        }
    }
}

/** The journal that a finger holds, and where it is now. */
@Stable
private class HeldJournal {
    var id by mutableStateOf<String?>(null)
    var place by mutableStateOf<JournalPlace?>(null)
}
