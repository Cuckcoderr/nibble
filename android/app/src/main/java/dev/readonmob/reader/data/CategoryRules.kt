package dev.readonmob.reader.data

/** One category in one book. */
internal data class BookCategory(val id: String, val name: String, val color: HighlightMarker)

/**
 * The category a mark belongs to. A note's own category comes first, then the highlight's own category, then the book's first
 * category in the highlight's color. Null when the mark has only a color, and then the caller draws that color without a name.
 */
internal fun List<BookCategory>.of(note: NoteEntity?, highlight: HighlightEntity?): BookCategory? {
    val named = listOfNotNull(note?.categoryId, highlight?.categoryId).firstNotNullOfOrNull { id -> firstOrNull { it.id == id } }
    if (named != null) return named
    val color = HighlightMarker.fromId(highlight?.markerId) ?: return null
    return firstOrNull { it.color == color }
}

/** The color that add would give, or null when the book has eight or more categories. */
internal fun List<BookCategory>.nextColor(): HighlightMarker? =
    if (size >= CategoryRules.MAX_CATEGORIES) null else HighlightMarker.entries.firstOrNull { marker -> none { it.color == marker } }

/**
 * Turns the old shared categories into the categories of each book. The upgrade to version 10 and the restore of an old archive
 * both use it, so the same records always give the same rows. For that reason nothing here may change after a release.
 */
internal object CategoryRules {
    const val MAX_NAME_LENGTH = 24
    const val MAX_CATEGORIES = 8

    /** What a book starts with until the reader has names of their own. The IDs are the same on every phone. */
    val starting: List<UsualCategoryEntity> =
        listOf("Ideas", "Habits", "People", "Style", "Funny").mapIndexed { index, name ->
            UsualCategoryEntity("6f1c2a52-0c1f-4b0e-9a51-1d5f3c7e0a0${index + 1}", name, HighlightMarker.entries[index].id, index, 0L)
        }

    private val offered = mapOf(
        0xB85D3B to HighlightMarker.PEACH,
        0x4E7A5B to HighlightMarker.SAGE,
        0x3E6B89 to HighlightMarker.SKY,
        0xC28E2C to HighlightMarker.HONEY,
        0x83557A to HighlightMarker.LILAC,
        0x6B5B4D to HighlightMarker.STONE,
    )

    /** The line colors at the time of version 10. They are copied here so a later color change cannot change an old archive. */
    private val lines = mapOf(
        HighlightMarker.HONEY to 0xA67C00,
        HighlightMarker.SAGE to 0x2F6F4E,
        HighlightMarker.SKY to 0x26628A,
        HighlightMarker.ROSE to 0xA2454B,
        HighlightMarker.LILAC to 0x6B4A96,
        HighlightMarker.TEAL to 0x1F6F6B,
        HighlightMarker.PEACH to 0xB0602A,
        HighlightMarker.STONE to 0x6A675C,
    )

    fun markerFor(colorArgb: Long): HighlightMarker {
        val rgb = (colorArgb and 0xFFFFFF).toInt()
        return offered[rgb] ?: lines.minBy { (_, line) ->
            listOf(16, 8, 0).sumOf { shift -> (((rgb shr shift) and 0xFF) - ((line shr shift) and 0xFF)).let { it * it } }
        }.key
    }

    /** The reader's own categories, oldest first and one for each color, then the starting names for the colors left. */
    fun usualFrom(old: List<NoteCategoryEntity>): List<UsualCategoryEntity> {
        if (old.isEmpty()) return emptyList()
        val own = old.sortedWith(oldestFirst).distinctBy { markerFor(it.colorArgb) }.map {
            UsualCategoryEntity(it.id, it.name, markerFor(it.colorArgb).id, 0, it.createdAtMillis)
        }
        val names = own.map { it.name }.toMutableList()
        val rest = starting.filter { start -> own.none { it.colorId == start.colorId } }.map { it.copy(name = freeName(it.name, it.colorId, names)) }
        return (own + rest).mapIndexed { index, row -> row.copy(position = index) }
    }

    /** Every category the book used, then the usual names whose color the book does not use yet. */
    fun rowsFor(bookId: String, used: List<NoteCategoryEntity>, usual: List<UsualCategoryEntity>): List<BookCategoryEntity> {
        val own = used.sortedWith(oldestFirst).mapIndexed { index, category -> rowOf(bookId, category, index) }
        val names = own.map { it.name }.toMutableList()
        val rest = usual.filter { row -> own.none { it.colorId == row.colorId || it.id == row.id } }.mapIndexed { index, row ->
            BookCategoryEntity(
                bookId, row.id, freeName(row.name, row.colorId, names), row.colorId, own.size + index, row.updatedAtMillis, row.updatedAtMillis,
            )
        }
        return own + rest
    }

    fun rowOf(bookId: String, category: NoteCategoryEntity, position: Int) = BookCategoryEntity(
        bookId, category.id, category.name, markerFor(category.colorArgb).id, position, category.createdAtMillis, category.createdAtMillis,
    )

    /** A usual name gives way to a name the reader already uses. It is then called by its color. */
    private fun freeName(name: String, colorId: String, names: MutableList<String>): String {
        val word = colorId.replaceFirstChar { it.uppercase() }
        val free = (sequenceOf(name, word) + generateSequence(2) { it + 1 }.map { "$word $it" }).first { it.isFreeIn(names) }
        names += free
        return free
    }

    private fun String.isFreeIn(names: List<String>) = names.none { it.trim().equals(this, ignoreCase = true) }

    private val oldestFirst = compareBy<NoteCategoryEntity>({ it.createdAtMillis }, { it.id })
}

internal fun BookCategoryEntity.asCategory() = BookCategory(id, name, HighlightMarker.fromId(colorId) ?: HighlightMarker.STONE)

internal fun UsualCategoryEntity.asCategory() = BookCategory(id, name, HighlightMarker.fromId(colorId) ?: HighlightMarker.STONE)
