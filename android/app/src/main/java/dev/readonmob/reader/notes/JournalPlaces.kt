package dev.readonmob.reader.notes

import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.data.JournalPlace

/** Where the journals stand. Sizes in dp are made from shares of the width of the shelf. It has no Android code. */
internal object JournalPlaces {
    private const val BELOW = 30f

    /**
     * A place for every book. A book that the reader never moved stands in the usual rows, and below the others when they were
     * moved.
     */
    fun of(books: List<JournalBookCard>, width: Float): Map<String, JournalPlace> {
        val placed = books.filter { it.place != null }
        val loose = books.filter { it.place == null }
        var top = placed.maxOfOrNull { bottom(it, requireNotNull(it.place), width) + BELOW } ?: 0f
        val places = placed.associateTo(HashMap()) { it.sectionId to requireNotNull(it.place) }
        for (row in JournalBookRows.layout(loose, width)) {
            var left = JournalBookRows.EDGE
            row.indices.forEachIndexed { i, index ->
                val fit = row.fits[i]
                places[loose[index].sectionId] = JournalPlace(left / width, (top + row.height - fit.height) / width, fit.width / width)
                left += fit.span + JournalBookRows.GAP
            }
            top += row.height + JournalBookRows.ROW_GAP
        }
        return places
    }

    fun fit(book: JournalBookCard, place: JournalPlace, width: Float): Hardcover.Fit =
        Hardcover.standing(place.width * width, JournalBookRows.equivalentWords(book), Hardcover.ORDINARY_RATIO)

    fun bottom(book: JournalBookCard, place: JournalPlace, width: Float): Float = place.y * width + fit(book, place, width).height

    /** Moves by a distance in dp and grows around the middle. The book stays whole between the sides and under the top. */
    fun changed(book: JournalBookCard, place: JournalPlace, width: Float, right: Float = 0f, down: Float = 0f, grown: Float = 1f): JournalPlace {
        val before = fit(book, place, width)
        val sized = place.copy(width = (place.width * grown).coerceIn(JournalPlace.LEAST, JournalPlace.MOST))
        val after = fit(book, sized, width)
        val x = place.x * width + right - (after.span - before.span) / 2
        val y = place.y * width + down - (after.height - before.height) / 2
        return sized.copy(x = (x / width).coerceIn(0f, ((width - after.span) / width).coerceAtLeast(0f)), y = (y / width).coerceAtLeast(0f))
    }
}
