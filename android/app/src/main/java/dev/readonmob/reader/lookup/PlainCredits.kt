package dev.readonmob.reader.lookup

private val heading = Regex("^#{1,6}\\s+")
private val listItem = Regex("^(\\s*)[-*]\\s+")

/** The credits without their Markdown signs. Every word, number, address and line stays. */
internal fun plainCredits(markdown: String): String = markdown.lines().joinToString("\n") { line ->
    line.replace(heading, "").replace(listItem, "$1").replace("**", "").replace("`", "")
}
