package dev.readonmob.reader.profile

/** Sizes and lines of the page of words, in dp at ordinary text. The picture comes from a browser, and this follows its rules. */
internal object WordWall {
    /** From one word to the next. */
    const val GAP = 11.8f

    /** Added after each letter. */
    const val SPACING = -0.4f

    /** Added after each letter of the open word. */
    const val OPEN_SPACING = -0.8f

    /** Literata comes in a cut for 12 sp and one for 40 sp. A word takes the nearer one. */
    fun large(size: Float): Boolean = size >= 26f

    /** From the top of a line to its baseline, for the largest word in it. [line] is 62, and 54 beside an open word. */
    fun above(line: Float, size: Float): Float = line / 2 + HALF * size

    fun below(line: Float): Float = line / 2 - HALF * SMALL

    /** The words of each line, as places in [widths]. A line takes words while they fit in [room]. */
    fun lines(widths: List<Float>, room: Float): List<IntRange> = buildList {
        var start = 0
        var used = 0f
        widths.forEachIndexed { i, width ->
            if (i > start && used + GAP + width > room) {
                add(start until i)
                start = i
                used = width
            } else {
                used += if (i == start) width else GAP + width
            }
        }
        if (widths.isNotEmpty()) add(start..widths.lastIndex)
    }

    /** Half of Literata's height above the baseline less its depth, as a part of the size. */
    private const val HALF = 0.4345f

    /** The spaces between the words are this large, and they set how far a line goes below its baseline. */
    private const val SMALL = 16f
}
