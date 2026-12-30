package dev.readonmob.reader.notes

/**
 * Chooses where the last lines of a passage break when a single short word would stand alone at the end. The approved
 * pictures come from a browser that does the same. The number of lines stays, and the free space at their ends is spread.
 */
internal object PassageLines {
    /** A single last word narrower than this share of the width is too short. */
    const val SHORT = 1f / 3

    /** Only this many lines at the end change. */
    const val LAST = 4

    /**
     * The words that start a new line, without the first one. [start] and [end] are the places of each word on one endless
     * line. Null when there is no better way than the usual breaks.
     */
    fun breaks(start: FloatArray, end: FloatArray, width: Float, lines: Int): List<Int>? {
        val words = start.size
        if (lines < 2 || words <= lines) return null
        // cost[line][word] is the least free space, squared, when a line ends before that word.
        val cost = Array(lines + 1) { FloatArray(words + 1) { Float.MAX_VALUE } }
        val from = Array(lines + 1) { IntArray(words + 1) { -1 } }
        cost[0][0] = 0f
        for (line in 1..lines) for (after in line..words) {
            for (first in after - 1 downTo line - 1) {
                val used = end[after - 1] - start[first]
                if (used > width) break
                if (cost[line - 1][first] == Float.MAX_VALUE) continue
                val last = line == lines
                if (last && (after < words || (first == words - 1 && used < SHORT * width))) continue
                val free = if (last) 0f else width - used
                val total = cost[line - 1][first] + free * free
                if (total < cost[line][after]) {
                    cost[line][after] = total
                    from[line][after] = first
                }
            }
        }
        if (cost[lines][words] == Float.MAX_VALUE) return null
        val breaks = ArrayList<Int>()
        var word = words
        for (line in lines downTo 2) {
            word = from[line][word]
            breaks += word
        }
        return breaks.reversed()
    }
}
