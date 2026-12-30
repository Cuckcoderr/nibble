package dev.readonmob.reader.notes

import androidx.compose.runtime.saveable.Saver
import dev.readonmob.reader.SavedText

internal const val QUOTE_CARD_CROSSFADE_MS: Int = 140
internal const val QUOTE_EXCERPT_EDITOR_TAG: String = "quote_card_excerpt_editor"

/**
 * Pure state for editing and previewing a single quotation share without ever modifying the saved
 * note or leaking private writing.
 */
internal data class QuoteCardDraftState(
    val originalExcerpt: String,
    val draftExcerpt: String,
    val bookTitle: String,
    val bookAuthor: String?,
    val format: QuoteCardFormat = QuoteCardFormat.PORTRAIT,
    val template: QuoteCardTemplate = QuoteCardTemplate.PAPER,
    val includeBrandCredit: Boolean = false,
    val look: QuoteCardLook = QuoteCardLook.CLOTH,
    val clothSwatch: Int = 0,
    val bookSwatch: Int = 0,
    val markedSwatch: Int = 0,
    val bookId: String? = null,
    val coverFilePath: String? = null,
    val bookWordCount: Int = QuoteCardSpec.DEFAULT_QUOTE_BOOK_WORDS,
) {
    val activeSwatchIndex: Int
        get() = swatchFor(look)

    fun swatchFor(targetLook: QuoteCardLook): Int = when (targetLook) {
        QuoteCardLook.CLOTH -> targetLook.clampSwatch(clothSwatch)
        QuoteCardLook.BOOK -> targetLook.clampSwatch(bookSwatch)
        QuoteCardLook.MARKED -> targetLook.clampSwatch(markedSwatch)
    }

    fun withSwatch(index: Int): QuoteCardDraftState = when (look) {
        QuoteCardLook.CLOTH -> copy(clothSwatch = look.clampSwatch(index))
        QuoteCardLook.BOOK -> copy(bookSwatch = look.clampSwatch(index))
        QuoteCardLook.MARKED -> copy(markedSwatch = look.clampSwatch(index))
    }

    fun withDraftExcerpt(updated: String): QuoteCardDraftState = copy(draftExcerpt = updated)

    fun toSpec(): QuoteCardSpec {
        return QuoteCardSpec(
            excerpt = draftExcerpt,
            bookTitle = bookTitle,
            bookAuthor = bookAuthor,
            format = format,
            template = template,
            includeBrandCredit = includeBrandCredit,
            look = look,
            swatchIndex = activeSwatchIndex,
            bookId = bookId,
            coverFilePath = coverFilePath,
            bookWordCount = bookWordCount,
        )
    }

    companion object {
        fun create(
            excerpt: String,
            bookTitle: String,
            bookAuthor: String?,
            defaultDark: Boolean,
            bookId: String? = null,
            coverFilePath: String? = null,
            bookWordCount: Int = QuoteCardSpec.DEFAULT_QUOTE_BOOK_WORDS,
        ): QuoteCardDraftState {
            val cleanExcerpt = excerpt.trim()
            return QuoteCardDraftState(
                originalExcerpt = cleanExcerpt,
                draftExcerpt = cleanExcerpt,
                bookTitle = bookTitle.trim(),
                bookAuthor = bookAuthor?.trim()?.takeIf { it.isNotEmpty() },
                format = QuoteCardFormat.PORTRAIT,
                template = QuoteCardTemplate.defaultForTheme(defaultDark),
                includeBrandCredit = false,
                look = QuoteCardLook.CLOTH,
                clothSwatch = 0,
                bookSwatch = 0,
                markedSwatch = 0,
                bookId = bookId,
                coverFilePath = coverFilePath,
                bookWordCount = bookWordCount.coerceAtLeast(1),
            )
        }
    }
}

internal data class QuoteCardPreviewStatus(
    val renderedSpec: QuoteCardSpec? = null,
    val layoutResult: QuoteCardLayoutResult? = null,
    val isRendering: Boolean = false,
) {
    fun canShare(currentSpec: QuoteCardSpec): Boolean =
        !isRendering &&
            renderedSpec == currentSpec &&
            layoutResult is QuoteCardLayoutResult.Fitted
}

internal sealed interface QuoteShareOutcome {
    data class ChooserOpened(val plainText: String) : QuoteShareOutcome
    data object NoTargetAvailable : QuoteShareOutcome
    data class Error(val detail: String) : QuoteShareOutcome
}

internal object QuoteCardDraftCodec {
    private const val VERSION = 2

    fun encode(draft: QuoteCardDraftState?): String {
        if (draft == null) return ""
        return buildString {
            append(VERSION).append(';')
            appendToken(draft.originalExcerpt)
            appendToken(draft.draftExcerpt)
            appendToken(draft.bookTitle)
            appendNullableToken(draft.bookAuthor)
            appendToken(draft.format.id)
            appendToken(draft.template.id)
            appendToken("none") // Older versions keep the border of the picture here.
            append(if (draft.includeBrandCredit) 1 else 0).append(';')
            appendToken(draft.look.id)
            append(draft.clothSwatch).append(';')
            append(draft.bookSwatch).append(';')
            append(draft.markedSwatch).append(';')
            appendNullableToken(draft.bookId)
            appendNullableToken(draft.coverFilePath)
            append(draft.bookWordCount).append(';')
        }
    }

    fun decode(raw: String): QuoteCardDraftState? {
        if (raw.isEmpty()) return null
        return runCatching {
            val reader = SavedText(raw)
            val version = reader.readInt()
            if (version != 1 && version != VERSION) return null
            val original = reader.readString()
            val draft = reader.readString()
            val title = reader.readString()
            val author = reader.readNullableString()
            val format = QuoteCardFormat.fromId(reader.readString())
            val template = QuoteCardTemplate.fromId(reader.readString())
            reader.readString() // The border of an older version.
            val brand = reader.readInt() != 0
            if (version == 1) {
                return QuoteCardDraftState(
                    originalExcerpt = original,
                    draftExcerpt = draft,
                    bookTitle = title,
                    bookAuthor = author,
                    format = format,
                    template = template,
                    includeBrandCredit = brand,
                )
            }
            QuoteCardDraftState(
                originalExcerpt = original,
                draftExcerpt = draft,
                bookTitle = title,
                bookAuthor = author,
                format = format,
                template = template,
                includeBrandCredit = brand,
                look = QuoteCardLook.fromId(reader.readString()),
                clothSwatch = reader.readInt(),
                bookSwatch = reader.readInt(),
                markedSwatch = reader.readInt(),
                bookId = reader.readNullableString(),
                coverFilePath = reader.readNullableString(),
                bookWordCount = reader.readInt().coerceAtLeast(1),
            )
        }.getOrNull()
    }

    private fun StringBuilder.appendToken(value: String) {
        append(value.length).append(':').append(value).append(';')
    }

    private fun StringBuilder.appendNullableToken(value: String?) {
        if (value == null) append("-1;") else appendToken(value)
    }
}

internal val QuoteCardDraftSaver: Saver<QuoteCardDraftState?, String> = Saver(
    save = { QuoteCardDraftCodec.encode(it) },
    restore = { QuoteCardDraftCodec.decode(it) },
)
