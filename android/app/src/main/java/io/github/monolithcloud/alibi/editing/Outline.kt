package io.github.monolithcloud.alibi.editing

/** A note's headings, as the desktop's Outline::headings (src/outline.cpp) finds them. */
object Outline {
    data class Heading(val level: Int, val title: String, val position: Int, val textStart: Int)

    private val atx = Regex("""^ {0,3}(#{1,6})[ \t]+(.*?)(?:[ \t]+#+)?[ \t]*$""")
    private val fence = Regex("""^ {0,3}(`{3,}|~{3,})""")
    // Emphasis and code markers say how a title looks, not what it says.
    private val markup = Regex("""(\*\*|__|~~|`|(?<![\w*])\*|\*(?![\w*])|(?<!\w)_|_(?!\w))""")

    fun headings(text: String): List<Heading> {
        val found = mutableListOf<Heading>()
        var openFence = ""
        var position = 0
        for (line in text.split('\n')) {
            val lineStart = position
            position += line.length + 1
            val fenceMatch = fence.find(line)
            if (openFence.isNotEmpty()) {
                if (fenceMatch != null && fenceMatch.groupValues[1][0] == openFence[0] &&
                    fenceMatch.groupValues[1].length >= openFence.length &&
                    line.substring(fenceMatch.range.last + 1).isBlank()
                ) openFence = ""
                continue
            }
            if (fenceMatch != null) { openFence = fenceMatch.groupValues[1]; continue }
            val heading = atx.find(line) ?: continue
            val title = heading.groupValues[2].replace(markup, "").trim()
            if (title.isEmpty()) continue
            found += Heading(heading.groupValues[1].length, title, lineStart, lineStart + heading.groups[2]!!.range.first)
        }
        return found
    }
}
