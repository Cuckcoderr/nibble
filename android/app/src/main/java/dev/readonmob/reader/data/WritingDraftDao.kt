package dev.readonmob.reader.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
abstract class WritingDraftDao {
    @Query("SELECT * FROM writing_drafts WHERE kind = :kind ORDER BY updatedAtMillis DESC, id")
    abstract fun observeByKind(kind: String): Flow<List<WritingDraftEntity>>

    @Query("SELECT * FROM writing_drafts ORDER BY updatedAtMillis DESC, id")
    abstract suspend fun all(): List<WritingDraftEntity>

    @Query("SELECT * FROM writing_drafts WHERE id = :draftId")
    abstract suspend fun byId(draftId: String): WritingDraftEntity?

    @Query("SELECT * FROM writing_drafts WHERE kind = :kind AND targetId = :targetId")
    abstract suspend fun forTarget(kind: String, targetId: String): List<WritingDraftEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(draft: WritingDraftEntity)

    @Query("DELETE FROM writing_drafts WHERE id = :draftId")
    abstract suspend fun deleteById(draftId: String)

    @Query("DELETE FROM writing_drafts WHERE kind = :kind AND targetId = :targetId")
    abstract suspend fun deleteByTarget(kind: String, targetId: String)
}
