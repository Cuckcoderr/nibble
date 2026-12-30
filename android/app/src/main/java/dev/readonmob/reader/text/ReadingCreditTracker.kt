package dev.readonmob.reader.text

import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

internal data class WordRange(val startWord: Int, val endWordExclusive: Int) {
    val wordCount: Int get() = (endWordExclusive - startWord).coerceAtLeast(0)
}

internal enum class VisitOutcome { NONE, READ, SKIPPED, UNCERTAIN }

internal enum class SlideTransition { FORWARD, STAY, JUMP }

internal data class SettledVisit(
    val outcome: VisitOutcome,
    val creditedRanges: List<WordRange>,
    val activeDeltaMillis: Long,
    val observedWpm: Double,
    val qualifiedCurrentSlide: Boolean,
    val paceUpdated: Boolean = false,
)

internal data class ResizeCarry(
    val settled: SettledVisit?,
    val carriedMillis: Long,
    val previousRange: WordRange?,
)

internal class ReadingCreditTracker(
    initialWpm: Double = DEFAULT_WPM,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var observedWpm: Double = initialWpm.coerceIn(MIN_WPM, MAX_WPM)
        private set

    private var active: ActiveVisit? = null
    private var paused = false
    private val pendingGrace = ArrayDeque<PendingGrace>()

    fun startSlide(
        slide: TextSlide,
        isStructuralChapter: Boolean,
        alreadyCredited: List<WordRange> = emptyList(),
        initialElapsedMillis: Long = 0L,
        carriedFromResize: Boolean = false,
    ) {
        val start = slide.startWord
        val end = slide.endWordExclusive
        if (start == null || end == null || end <= start) {
            active = null
            return
        }
        val structural = isStructuralChapter || slide.paragraphs.all { it.headingLevel != null }
        val overlappingCredited = alreadyCredited.mapNotNull { range ->
            val s = maxOf(range.startWord, start)
            val e = minOf(range.endWordExclusive, end)
            if (e > s) WordRange(s, e) else null
        }
        active = ActiveVisit(
            startWord = start,
            endWordExclusive = end,
            isStructural = structural,
            alreadyCredited = overlappingCredited,
            carriedFromResize = carriedFromResize,
            exposedFraction = 1f,
            accumulatedMillis = initialElapsedMillis.coerceAtLeast(0L),
            resumedAtMillis = if (paused) null else clock(),
        )
    }

    /** Settles an already-qualified slide before repagination, or carries partial reading time forward. */
    fun prepareForResize(): ResizeCarry {
        val visit = active ?: return ResizeCarry(settled = null, carriedMillis = 0L, previousRange = null)
        val elapsedMillis = visit.elapsed(clock())
        val evaluation = evaluate(visit, elapsedMillis)
        return when {
            evaluation.outcome == VisitOutcome.READ -> {
                ResizeCarry(settled = settle(SlideTransition.STAY), carriedMillis = 0L, previousRange = null)
            }
            evaluation.isLongIdle -> {
                active = null
                pendingGrace.clear()
                ResizeCarry(settled = null, carriedMillis = 0L, previousRange = null)
            }
            else -> {
                active = null
                ResizeCarry(
                    settled = null,
                    carriedMillis = elapsedMillis,
                    previousRange = WordRange(visit.startWord, visit.endWordExclusive),
                )
            }
        }
    }

    fun updateExposedFraction(fraction: Float) {
        val current = active ?: return
        val clamped = fraction.coerceIn(0f, 1f)
        if (!current.scrollTracked) {
            current.scrollTracked = true
            current.exposedFraction = clamped
        } else if (clamped > current.exposedFraction) {
            current.exposedFraction = clamped
        }
    }

    fun updateExposedWordRanges(ranges: List<WordRange>) {
        val current = active ?: return
        val clamped = clampAndMergeRanges(ranges, current.startWord, current.endWordExclusive)
        if (clamped.isEmpty()) return
        val merged = mergeRanges((current.exposedWordRanges ?: emptyList()) + clamped)
        current.exposedWordRanges = merged
        current.scrollTracked = true
        val totalWords = (current.endWordExclusive - current.startWord).coerceAtLeast(1)
        val fraction = (merged.sumOf { it.wordCount }.toFloat() / totalWords.toFloat()).coerceIn(0f, 1f)
        if (fraction > current.exposedFraction) {
            current.exposedFraction = fraction
        }
    }

    fun pause() {
        if (paused) return
        val current = active
        val resumedAt = current?.resumedAtMillis
        if (current != null && resumedAt != null) {
            current.accumulatedMillis += (clock() - resumedAt).coerceAtLeast(0L)
            current.resumedAtMillis = null
        }
        paused = true
    }

    fun resume() {
        if (!paused) return
        paused = false
        val current = active
        if (current != null && current.resumedAtMillis == null) {
            current.resumedAtMillis = clock()
        }
    }

    fun reset(wpm: Double = observedWpm) {
        observedWpm = wpm.coerceIn(MIN_WPM, MAX_WPM)
        active = null
        pendingGrace.clear()
    }

    /** Preview a stop without consuming grace or updating the learned pace. */
    fun peek(): SettledVisit? {
        val visit = active ?: return null
        val elapsedMillis = visit.elapsed(clock())
        val eval = evaluate(visit, elapsedMillis)
        val ranges = when {
            eval.outcome == VisitOutcome.READ -> {
                val grace = qualifyingGraceVisit(elapsedMillis, eval.readThresholdMillis)
                if (grace == null) eval.rangesToCredit else eval.rangesToCredit + grace.ranges
            }
            eval.outcome == VisitOutcome.UNCERTAIN && !eval.isLongIdle -> emptyList()
            else -> return null
        }
        return SettledVisit(eval.outcome, ranges, elapsedMillis, observedWpm, qualifiedCurrentSlide = eval.outcome == VisitOutcome.READ)
    }

    fun settle(transition: SlideTransition): SettledVisit {
        val visit = active
        active = null
        if (visit == null) {
            if (transition == SlideTransition.JUMP) pendingGrace.clear()
            return SettledVisit(VisitOutcome.NONE, emptyList(), 0L, observedWpm, qualifiedCurrentSlide = false)
        }

        val elapsedMillis = visit.elapsed(clock())
        val eval = evaluate(visit, elapsedMillis)

        val credited = mutableListOf<WordRange>()
        var activeDelta = 0L
        var paceUpdated = false

        when (eval.outcome) {
            VisitOutcome.READ -> {
                credited.addAll(eval.rangesToCredit)
                activeDelta = elapsedMillis
                confirmOneGraceVisit(elapsedMillis, eval.readThresholdMillis)?.let(credited::addAll)
                if (!visit.isStructural && !visit.carriedFromResize &&
                    eval.evaluatedWords >= SHORT_SLIDE_WORDS && elapsedMillis > 0L
                ) {
                    val sampleWpm = (eval.evaluatedWords * 60_000.0 / elapsedMillis).coerceIn(MIN_WPM, MAX_WPM)
                    observedWpm = (observedWpm * (1.0 - PACE_ALPHA) + sampleWpm * PACE_ALPHA).coerceIn(MIN_WPM, MAX_WPM)
                    paceUpdated = true
                }
            }
            VisitOutcome.SKIPPED -> {
                pendingGrace.clear()
            }
            VisitOutcome.UNCERTAIN -> {
                if (eval.isLongIdle) {
                    pendingGrace.clear()
                } else {
                    activeDelta = elapsedMillis
                    ageGraceWindow()
                    val graceMinimum = (eval.readThresholdMillis * GRACE_MINIMUM_RATIO).toLong()
                    if (transition == SlideTransition.FORWARD && elapsedMillis >= graceMinimum) {
                        pendingGrace.addLast(
                            PendingGrace(
                                ranges = eval.rangesToCredit,
                                elapsedMillis = elapsedMillis,
                                readThresholdMillis = eval.readThresholdMillis,
                                remainingSlides = GRACE_SLIDE_WINDOW,
                            ),
                        )
                    }
                }
            }
            VisitOutcome.NONE -> Unit
        }

        if (transition != SlideTransition.FORWARD) {
            pendingGrace.clear()
        }

        return SettledVisit(
            outcome = eval.outcome,
            creditedRanges = credited,
            activeDeltaMillis = activeDelta,
            observedWpm = observedWpm,
            qualifiedCurrentSlide = eval.outcome == VisitOutcome.READ,
            paceUpdated = paceUpdated,
        )
    }

    private fun evaluate(visit: ActiveVisit, elapsedMillis: Long): VisitEvaluation {
        val totalWords = visit.endWordExclusive - visit.startWord
        val explicitExposed = visit.exposedWordRanges?.takeIf { it.isNotEmpty() }
        val exposedRanges = explicitExposed ?: run {
            val exposedWords = (totalWords * visit.exposedFraction).roundToInt().coerceIn(1, totalWords)
            listOf(WordRange(visit.startWord, visit.startWord + exposedWords))
        }
        val exposedWords = exposedRanges.sumOf { it.wordCount }.coerceIn(1, totalWords)
        val uncreditedExposed = exposedRanges.flatMap { subtractRanges(it, visit.alreadyCredited) }
        val uncreditedWords = uncreditedExposed.sumOf { it.wordCount }
        val evaluatedWords = if (uncreditedWords > 0) uncreditedWords else exposedWords
        val rangesToCredit = if (uncreditedWords > 0) uncreditedExposed else exposedRanges

        val expectedMillis = ((evaluatedWords * 60_000.0) / observedWpm).toLong()
        val floorMillis = when {
            visit.isStructural -> 0L
            evaluatedWords < SHORT_SLIDE_WORDS -> SHORT_FLOOR_MILLIS
            else -> STANDARD_FLOOR_MILLIS
        }
        val readThresholdMillis = maxOf((expectedMillis * READ_THRESHOLD_RATIO).toLong(), floorMillis)
        val skipThresholdMillis = minOf(MAX_SKIP_MILLIS, (expectedMillis * SKIP_THRESHOLD_RATIO).toLong())
        val idleLimitMillis = maxOf(MIN_IDLE_MILLIS, expectedMillis * IDLE_MULTIPLIER)

        val isLongIdle = elapsedMillis > idleLimitMillis
        val outcome = when {
            isLongIdle -> VisitOutcome.UNCERTAIN
            elapsedMillis >= readThresholdMillis -> VisitOutcome.READ
            elapsedMillis < skipThresholdMillis -> VisitOutcome.SKIPPED
            else -> VisitOutcome.UNCERTAIN
        }
        return VisitEvaluation(outcome, isLongIdle, evaluatedWords, readThresholdMillis, rangesToCredit)
    }

    private fun qualifyingGraceVisit(currentElapsed: Long, currentThreshold: Long): PendingGrace? =
        pendingGrace.firstOrNull { it.elapsedMillis + currentElapsed >= it.readThresholdMillis + currentThreshold }

    private fun confirmOneGraceVisit(currentElapsed: Long, currentThreshold: Long): List<WordRange>? {
        val confirmed = qualifyingGraceVisit(currentElapsed, currentThreshold)
        if (confirmed != null) pendingGrace.remove(confirmed)
        ageGraceWindow()
        return confirmed?.ranges
    }

    private fun ageGraceWindow() {
        val iterator = pendingGrace.iterator()
        while (iterator.hasNext()) {
            val candidate = iterator.next()
            candidate.remainingSlides--
            if (candidate.remainingSlides <= 0) iterator.remove()
        }
    }

    private data class VisitEvaluation(
        val outcome: VisitOutcome,
        val isLongIdle: Boolean,
        val evaluatedWords: Int,
        val readThresholdMillis: Long,
        val rangesToCredit: List<WordRange>,
    )

    private class ActiveVisit(
        val startWord: Int,
        val endWordExclusive: Int,
        val isStructural: Boolean,
        val alreadyCredited: List<WordRange>,
        val carriedFromResize: Boolean,
        var exposedFraction: Float,
        var accumulatedMillis: Long,
        var resumedAtMillis: Long?,
        var scrollTracked: Boolean = false,
        var exposedWordRanges: List<WordRange>? = null,
    ) {
        fun elapsed(now: Long): Long {
            val live = resumedAtMillis?.let { (now - it).coerceAtLeast(0L) } ?: 0L
            return accumulatedMillis + live
        }
    }

    private class PendingGrace(
        val ranges: List<WordRange>,
        val elapsedMillis: Long,
        val readThresholdMillis: Long,
        var remainingSlides: Int,
    )

    companion object {
        const val DEFAULT_WPM = 240.0
        const val MIN_WPM = 100.0
        const val MAX_WPM = 500.0
        const val COMPLETION_NUMERATOR = 4L
        const val COMPLETION_DENOMINATOR = 5L

        private const val READ_THRESHOLD_RATIO = 0.55
        private const val SKIP_THRESHOLD_RATIO = 0.25
        private const val GRACE_MINIMUM_RATIO = 0.70
        private const val STANDARD_FLOOR_MILLIS = 1_500L
        private const val SHORT_FLOOR_MILLIS = 1_000L
        private const val SHORT_SLIDE_WORDS = 10
        private const val MAX_SKIP_MILLIS = 2_000L
        private const val MIN_IDLE_MILLIS = 60_000L
        private const val IDLE_MULTIPLIER = 4L
        private const val GRACE_SLIDE_WINDOW = 2
        private const val PACE_ALPHA = 0.05

        fun meetsCompletionThreshold(creditedWords: Int, totalBookWords: Int): Boolean =
            totalBookWords > 0 && creditedWords * COMPLETION_DENOMINATOR >= totalBookWords * COMPLETION_NUMERATOR

        fun subtractRanges(target: WordRange, credited: List<WordRange>): List<WordRange> {
            if (target.wordCount <= 0) return emptyList()
            if (credited.isEmpty()) return listOf(target)
            val remaining = mutableListOf<WordRange>()
            var cursor = target.startWord
            for (block in credited.sortedBy { it.startWord }) {
                if (block.endWordExclusive <= cursor) continue
                if (block.startWord >= target.endWordExclusive) break
                if (block.startWord > cursor) remaining.add(WordRange(cursor, block.startWord))
                cursor = maxOf(cursor, block.endWordExclusive)
                if (cursor >= target.endWordExclusive) break
            }
            if (cursor < target.endWordExclusive) remaining.add(WordRange(cursor, target.endWordExclusive))
            return remaining
        }

        internal fun clampAndMergeRanges(
            ranges: List<WordRange>,
            startWord: Int,
            endWordExclusive: Int,
        ): List<WordRange> {
            if (ranges.isEmpty() || endWordExclusive <= startWord) return emptyList()
            val clamped = ranges.mapNotNull { range ->
                val s = maxOf(range.startWord, startWord)
                val e = minOf(range.endWordExclusive, endWordExclusive)
                if (e > s) WordRange(s, e) else null
            }
            return mergeRanges(clamped)
        }

        internal fun mergeRanges(ranges: List<WordRange>): List<WordRange> {
            val valid = ranges.filter { it.wordCount > 0 }.sortedBy { it.startWord }
            if (valid.size <= 1) return valid
            val merged = mutableListOf(valid.first())
            for (i in 1 until valid.size) {
                val next = valid[i]
                val last = merged.last()
                if (next.startWord <= last.endWordExclusive) {
                    merged[merged.lastIndex] = WordRange(last.startWord, maxOf(last.endWordExclusive, next.endWordExclusive))
                } else {
                    merged.add(next)
                }
            }
            return merged
        }

        fun isStructuralChapter(chapter: TextChapter): Boolean {
            val normalized = chapter.title
                ?.lowercase()
                ?.replace(Regex("[^a-z0-9\\s]"), " ")
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?: return false
            return normalized in structuralTitles || structuralPrefixes.any { normalized.startsWith(it) }
        }

        private val structuralTitles = setOf(
            "contents",
            "table of contents",
            "toc",
            "title",
            "title page",
            "half title",
            "cover",
            "copyright",
            "copyright page",
            "colophon",
            "dedication",
            "epigraph",
            "acknowledgments",
            "acknowledgements",
            "index",
            "bibliography",
            "references",
            "glossary",
            "notes",
            "endnotes",
            "footnotes",
            "about the author",
            "about the publisher",
            "also by",
            "praise",
            "front matter",
            "back matter",
            "list of illustrations",
            "list of figures",
            "list of tables",
        )

        private val structuralPrefixes = listOf(
            "table of contents",
            "praise for ",
            "also by ",
            "books by ",
            "about the author",
            "copyright ",
        )
    }
}
