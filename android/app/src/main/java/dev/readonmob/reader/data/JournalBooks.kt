package dev.readonmob.reader.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** How one journal book looks. The book itself, with its name and place, is the section. */
@Entity(
    tableName = "journal_books",
    foreignKeys = [ForeignKey(entity = JournalSectionEntity::class, parentColumns = ["id"],
        childColumns = ["sectionId"], onDelete = ForeignKey.CASCADE)],
)
data class JournalBookEntity(
    @PrimaryKey val sectionId: String,
    val cloth: String,
    /** The words of the one cover that all sections shared before version 11. */
    val coverTitle: String,
    /** Zero while the app chose the look and the reader has not changed it. */
    val updatedAtMillis: Long,
    /** Where the reader put the book on the shelf. All null while the app places it. */
    @ColumnInfo(defaultValue = "NULL") val placeX: Float? = null,
    @ColumnInfo(defaultValue = "NULL") val placeY: Float? = null,
    @ColumnInfo(defaultValue = "NULL") val placeWidth: Float? = null,
    @ColumnInfo(defaultValue = "NULL") val placeLayer: Int? = null,
) {
    internal fun look() = JournalLook(
        sectionId, cloth, coverTitle, updatedAtMillis,
        if (placeX != null && placeY != null && placeWidth != null) JournalPlace(placeX, placeY, placeWidth, placeLayer ?: 0) else null,
    )
}

/**
 * Where a journal stands on the shelf. [x] and [y] are the top left corner of its cover and [width] is the width of the cover,
 * all as shares of the width of the screen, so a turned or another phone keeps the arrangement. A higher [layer] is in front.
 */
internal data class JournalPlace(val x: Float, val y: Float, val width: Float, val layer: Int = 0) {
    val isValid: Boolean get() = x in 0f..1f && y in 0f..MOST_DOWN && width in LEAST..MOST && layer >= 0

    companion object {
        const val LEAST = .14f
        const val MOST = .9f
        private const val MOST_DOWN = 200f
    }
}

internal data class JournalLook(
    val sectionId: String,
    val cloth: String,
    val coverTitle: String = "",
    val updatedAtMillis: Long = JournalLooks.UNTOUCHED,
    val place: JournalPlace? = null,
) {
    fun validate() {
        require(AnnotationIds.isValidUuid(sectionId) && updatedAtMillis >= 0 && coverTitle.length <= 512)
        require(AnnotationIds.isValidOptionId(cloth))
        require(place == null || place.isValid)
    }

    /** The place on the shelf is no part of the look. */
    fun sameAs(other: JournalLook) = copy(updatedAtMillis = 0, place = null) == other.copy(updatedAtMillis = 0, place = null)
}

/** The one cover that all journals of version 9 and 10 shared. Only an old copy still has one. */
internal data class OldJournalCover(val color: String, val title: String)

/** The looks the app gives on its own. The migration, a new book and a restored book use the same rules. */
internal object JournalLooks {
    const val UNTOUCHED = 0L
    /** The old cover has no date, so its book gets the earliest one that still says the reader chose it. */
    const val FROM_OLD_COVER = 1L
    const val FIRST_CLOTH = "chestnut"

    /** Blue, rust, straw, green, plum and charcoal, in the order of the wheel. The IDs are those of the old leathers. */
    val cloths = listOf("navy", "chestnut", "sand", "forest", "oxblood", "charcoal")

    /** The cloth that the other books use least, so neighbors differ. */
    fun start(sectionId: String, others: Collection<JournalLook>) = JournalLook(
        sectionId,
        cloth = cloths.minBy { id -> others.count { it.cloth == id } },
    )

    /** Keeps the color and the words of the old cover. */
    fun fromCover(sectionId: String, cover: OldJournalCover) = JournalLook(sectionId, cover.color, cover.title, FROM_OLD_COVER)
}

@Dao
abstract class JournalBookDao {
    @Query("SELECT b.* FROM journal_books b JOIN journal_sections s ON s.id = b.sectionId ORDER BY s.position, s.createdAtMillis, s.id")
    abstract fun observeRows(): Flow<List<JournalBookEntity>>

    @Query("SELECT b.* FROM journal_books b JOIN journal_sections s ON s.id = b.sectionId ORDER BY s.position, s.createdAtMillis, s.id")
    protected abstract suspend fun rows(): List<JournalBookEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun replace(book: JournalBookEntity)

    internal suspend fun looks(): List<JournalLook> = rows().map { it.look() }

    internal suspend fun put(look: JournalLook) {
        look.validate()
        with(look) { replace(JournalBookEntity(sectionId, cloth, coverTitle, updatedAtMillis, place?.x, place?.y, place?.width, place?.layer)) }
    }
}

/** One book on the Journal's shelf. */
internal data class JournalBook(val section: JournalSectionEntity, val look: JournalLook)

/** Every journal book with its look, in the reader's order. */
internal fun ReaderDatabase.observeJournalBooks(): Flow<List<JournalBook>> =
    combine(readerDao().observeJournalSections(), journalBookDao().observeRows()) { sections, rows ->
        val looks = rows.map { it.look() }
        // The two tables arrive one after the other, so a new book can be here before its look.
        sections.map { section -> JournalBook(section, looks.find { it.sectionId == section.id } ?: JournalLooks.start(section.id, looks)) }
    }.distinctUntilChanged()

internal suspend fun ReaderDatabase.createJournalBook(title: String, now: Long = System.currentTimeMillis()): JournalSectionEntity =
    withTransaction { readerDao().createJournalSection(title, createdAtMillis = now).also { completeJournalBooks() } }

/** Changes the look of one book and nothing else. Null when the book was deleted. */
internal suspend fun ReaderDatabase.changeJournalLook(
    sectionId: String,
    now: Long = System.currentTimeMillis(),
    change: (JournalLook) -> JournalLook,
): JournalLook? = withTransaction {
    completeJournalBooks()
    journalBookDao().looks().find { it.sectionId == sectionId }?.let { old ->
        change(old).copy(sectionId = sectionId, updatedAtMillis = now).also { journalBookDao().put(it) }
    }
}

/** Puts journals on their places. It is no change of their looks, so a look that the app chose stays the app's. */
internal suspend fun ReaderDatabase.placeJournals(places: Map<String, JournalPlace>): Unit = withTransaction {
    completeJournalBooks()
    for (look in journalBookDao().looks()) places[look.sectionId]?.let { journalBookDao().put(look.copy(place = it)) }
}

/** Gives a look to every journal book without one. */
internal suspend fun ReaderDatabase.completeJournalBooks() = withTransaction {
    val looks = journalBookDao().looks().toMutableList()
    for (section in readerDao().journalSections()) {
        if (looks.none { it.sectionId == section.id }) looks += JournalLooks.start(section.id, looks).also { journalBookDao().put(it) }
    }
}
