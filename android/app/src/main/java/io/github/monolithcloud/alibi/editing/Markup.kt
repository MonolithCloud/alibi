package io.github.monolithcloud.alibi.editing

/**
 * Inline Markdown on one line, ported from the desktop's
 * MarkdownHighlighter::inlineMarkup and codeSpans (src/markdownhighlighter.cpp)
 * and held to its answers by tests/vectors/markup.json (MarkupTest).
 */
object Markup {
    data class Span(val start: Int, val length: Int) {
        val end get() = start + length
        fun overlaps(other: Span) = start < other.end && other.start < end
    }

    enum class Kind { Bold, Italic, Strikethrough, Link, WikiLink }

    data class Item(
        val kind: Kind,
        val content: Span,
        val opening: Span,
        val closing: Span,
        val destination: Span = Span(0, 0),
    ) {
        /** A link whose syntax hides away from the caret: [[wiki]] or [text](url), not a bare address. */
        val isLink get() = kind == Kind.WikiLink || (kind == Kind.Link && opening.length > 0)

        fun showsSyntax(caret: Int) = caret >= opening.start && caret <= closing.end
    }

    private const val CLAIMED = '￼'
    private val markdownLink = Regex("""\[([^\]]+)\]\(((?:\\.|\([^()]*\)|[^()])+)\)""")
    private val wikiLink = Regex("""\[\[([^\[\]\n]+)\]\]""")
    // A word character as the desktop's Unicode-aware \w has it. Spelled out,
    // since Android's ICU engine refuses (?U) and the JVM's \w is ASCII.
    private const val W = """\p{L}\p{N}_"""
    private val url = Regex("""(?<![$W@/.:-])(?:https?://|www\.)[^\s<>\[\]]+""")
    private val boldItalic = Regex("""(?<!\*)\*\*\*(?![\s*])(.*?[^\s*])\*\*\*(?!\*)""")
    private val bold = Regex("""\*\*(.+?)\*\*|(?<![$W])__(.+?)__(?![$W])""")
    private val italic = Regex("""(?<!\*)\*(?![\s*])([^*\n]*[^\s*])\*(?!\*)|(?<![$W])_([^_\n]+)_(?![$W])""")
    private val strike = Regex("""(?<!~)~~(?![\s~])(.*?[^\s~])~~(?!~)""")
    private val thematicBreak = Regex("""^\s{0,3}([-*_])(?:\s*\1){2,}\s*$""")
    private val scheme = Regex("""^[a-z][a-z0-9+.-]*:""", RegexOption.IGNORE_CASE)

    fun isThematicBreak(text: String) = thematicBreak.containsMatchIn(text)

    /** A destination that opens in the browser rather than in Alibi. */
    fun isWebAddress(destination: String): Boolean {
        val t = destination.trim()
        return t.startsWith("www.", ignoreCase = true) ||
            (scheme.containsMatchIn(t) && !t.startsWith("file:", ignoreCase = true))
    }

    private fun escaped(text: String, position: Int): Boolean {
        var backslashes = 0
        var i = position - 1
        while (i >= 0 && text[i] == '\\') { ++backslashes; --i }
        return backslashes % 2 != 0
    }

    /** Inline code spans, backticks included. */
    fun codeSpans(text: String): List<Span> {
        val spans = mutableListOf<Span>()
        var from = text.indexOf('`')
        while (from >= 0) {
            if (escaped(text, from)) { from = text.indexOf('`', from + 1); continue }
            val close = text.indexOf('`', from + 1)
            if (close < 0) break
            if (close == from + 1) { from = text.indexOf('`', from + 1); continue }
            spans += Span(from, close - from + 1)
            from = text.indexOf('`', close + 1)
        }
        return spans
    }

    private fun MatchResult.span(group: Int): Span {
        val range = groups[group]?.range ?: return Span(-1, 0)
        return Span(range.first, range.last - range.first + 1)
    }

    fun inlineMarkup(text: String, code: List<Span> = codeSpans(text)): List<Item> {
        val markup = mutableListOf<Item>()
        val hasStar = '*' in text
        val hasUnderscore = '_' in text
        val hasBracket = '[' in text
        val hasTilde = '~' in text
        val hasUrl = "://" in text || "www." in text
        if (!hasStar && !hasUnderscore && !hasBracket && !hasTilde && !hasUrl) return markup
        if (isThematicBreak(text)) return markup

        fun append(item: Item): Boolean {
            for (marker in listOf(item.opening, item.closing)) {
                if (escaped(text, marker.start)) return false
                if (code.any { marker.overlaps(it) }) return false
            }
            markup += item
            return true
        }

        var unclaimed: CharArray? = null
        if (hasUrl) {
            val taken = code.toMutableList()
            if (hasBracket) for (re in listOf(markdownLink, wikiLink))
                re.findAll(text).forEach { taken += it.span(0) }
            for (match in url.findAll(text)) {
                val start = match.range.first
                var length = match.value.length
                while (true) {
                    val last = text[start + length - 1]
                    val inside = text.substring(start, start + length)
                    if (last in ".,;:!?'\"*_~" ||
                        (last == ')' && inside.count { it == '(' } < inside.count { it == ')' })
                    ) --length else break
                }
                val prefix = if (text[start] == 'w') 4 else text.indexOf("//", start) + 2 - start
                if (length <= prefix) continue
                val whole = Span(start, length)
                if (taken.any { whole.overlaps(it) }) continue
                markup += Item(Kind.Link, whole, Span(start, 0), Span(start + length, 0), whole)
                val claim = unclaimed ?: text.toCharArray().also { unclaimed = it }
                for (i in start until start + length) claim[i] = CLAIMED
            }
        }

        if (hasStar && "***" in text) {
            for (match in boldItalic.findAll(unclaimed?.let { String(it) } ?: text)) {
                val whole = match.span(0)
                val end = whole.end
                if (!append(Item(Kind.Bold, Span(whole.start + 2, whole.length - 4), Span(whole.start, 2), Span(end - 2, 2))))
                    continue
                markup += Item(Kind.Italic, match.span(1), Span(whole.start + 2, 1), Span(end - 3, 1))
                val claim = unclaimed ?: text.toCharArray().also { unclaimed = it }
                for (i in listOf(whole.start, whole.start + 1, whole.start + 2, end - 3, end - 2, end - 1)) claim[i] = CLAIMED
            }
        }
        val remaining = unclaimed?.let { String(it) } ?: text

        if ((hasStar && "**" in remaining) || (hasUnderscore && "__" in remaining)) {
            for (match in bold.findAll(remaining)) {
                val whole = match.span(0)
                val content = if (match.groups[1] != null) match.span(1) else match.span(2)
                append(Item(Kind.Bold, content, Span(whole.start, 2), Span(whole.end - 2, 2)))
            }
        }
        if (hasStar || hasUnderscore) {
            for (match in italic.findAll(remaining)) {
                val whole = match.span(0)
                val content = if (match.groups[1] != null) match.span(1) else match.span(2)
                append(Item(Kind.Italic, content, Span(whole.start, 1), Span(whole.end - 1, 1)))
            }
        }
        if (hasTilde && "~~" in remaining) {
            for (match in strike.findAll(remaining)) {
                val whole = match.span(0)
                append(Item(Kind.Strikethrough, match.span(1), Span(whole.start, 2), Span(whole.end - 2, 2)))
            }
        }
        if (hasBracket && "](" in remaining) {
            for (match in markdownLink.findAll(remaining)) {
                val whole = match.span(0)
                val content = match.span(1)
                append(Item(Kind.Link, content, Span(whole.start, 1), Span(content.end, whole.end - content.end), match.span(2)))
            }
        }
        if (hasBracket && "[[" in remaining) {
            for (match in wikiLink.findAll(remaining)) {
                val whole = match.span(0)
                val inner = match.span(1)
                val bar = match.groupValues[1].indexOf('|')
                val target = Span(inner.start, if (bar < 0) inner.length else bar)
                if (match.groupValues[1].take(target.length).isBlank()) continue
                append(Item(Kind.WikiLink, inner, Span(whole.start, 2), Span(inner.end, 2), target))
            }
        }
        return markup
    }

    /** A mark drawn over a hidden link's syntax: ↗ for a web link, › between a note and its heading. */
    data class Mark(val position: Int, val glyph: String)

    fun marks(text: String, caret: Int, markup: List<Item> = inlineMarkup(text)): List<Mark> {
        val marks = mutableListOf<Mark>()
        for (item in markup) {
            if (!item.isLink || item.showsSyntax(caret)) continue
            val destination = text.substring(item.destination.start, item.destination.end)
            if (item.kind == Kind.Link && isWebAddress(destination)) {
                marks += Mark(item.closing.start, "↗")
            } else if (item.kind == Kind.WikiLink && item.destination.length == item.content.length) {
                val hash = destination.indexOf('#')
                if (hash > 0 && hash < destination.length - 1) marks += Mark(item.destination.start + hash, "›")
            }
        }
        return marks
    }

    /** The length of a fence opening ``` or ~~~ on this line, or 0. */
    fun openingFenceLength(text: String): Int {
        val m = Regex("""^ {0,3}(?:(`{3,})[^`]*|(~{3,}).*)$""").find(text) ?: return 0
        return maxOf(m.groups[1]?.value?.length ?: 0, m.groups[2]?.value?.length ?: 0)
    }

    fun closesFence(text: String, openingLength: Int, marker: Char): Boolean {
        val m = Regex("""^ {0,3}(`{3,}|~{3,})\s*$""").find(text) ?: return false
        return m.groupValues[1].length >= openingLength && m.groupValues[1][0] == marker
    }
}
