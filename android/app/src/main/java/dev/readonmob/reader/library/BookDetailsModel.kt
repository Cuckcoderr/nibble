package dev.readonmob.reader.library

import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfEntity

internal enum class PrimaryReadingAction {
    READ,
    RESUME_READING,
}

internal enum class BookReadingStatus {
    READING,
    FINISHED_ONCE,
    FINISHED_MANY,
    FINISHED,
}

internal data class BookDetailsPresentation(
    val primaryAction: PrimaryReadingAction,
    val hasSavedPosition: Boolean,
    val status: BookReadingStatus,
    val showMarkFinishedAction: Boolean,
    val showRereadAction: Boolean,
    val showReadingHistory: Boolean,
    val isRereadInProgress: Boolean,
    val finishedRunCount: Int,
    val firstFinishedAtMillis: Long?,
    val showShelvesSection: Boolean,
)

internal fun resolveBookDetailsPresentation(item: LibraryBookItem): BookDetailsPresentation {
    val resumeWord = item.activeResumeWord
    val hasSavedPosition = !item.isFinished && resumeWord != null && resumeWord >= 0
    val primaryAction = if (hasSavedPosition) PrimaryReadingAction.RESUME_READING else PrimaryReadingAction.READ
    val status = when {
        item.isFinished && item.finishedRunCount == 1 -> BookReadingStatus.FINISHED_ONCE
        item.isFinished && item.finishedRunCount > 1 -> BookReadingStatus.FINISHED_MANY
        item.isFinished -> BookReadingStatus.FINISHED
        else -> BookReadingStatus.READING
    }

    return BookDetailsPresentation(
        primaryAction = primaryAction,
        hasSavedPosition = hasSavedPosition,
        status = status,
        showMarkFinishedAction = !item.isFinished,
        showRereadAction = item.isFinished,
        showReadingHistory = item.finishedRunCount > 0,
        isRereadInProgress = !item.isFinished && item.finishedRunCount > 0,
        finishedRunCount = item.finishedRunCount,
        firstFinishedAtMillis = item.firstFinishedAtMillis,
        showShelvesSection = item.finishedRunCount > 0,
    )
}

internal fun resolveShelfNames(allShelves: List<ShelfEntity>, assignedShelfIds: Set<String>): List<String> =
    allShelves.filter { it.id in assignedShelfIds }.map { it.name }
