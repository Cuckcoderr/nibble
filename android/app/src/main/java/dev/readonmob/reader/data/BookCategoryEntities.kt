package dev.readonmob.reader.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/** One category in one book. Old categories keep their ID in every book that used them, so the book is part of the key. */
@Entity(
    tableName = "book_categories",
    primaryKeys = ["bookId", "id"],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class BookCategoryEntity(
    val bookId: String,
    val id: String,
    val name: String,
    /** A [HighlightMarker] ID. An unknown value is kept as it is and drawn as Stone. */
    val colorId: String,
    val position: Int,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

/** A category that every book starts with. The table stays empty until the reader has names of their own. */
@Entity(tableName = "usual_categories")
data class UsualCategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val colorId: String,
    val position: Int,
    val updatedAtMillis: Long,
)
