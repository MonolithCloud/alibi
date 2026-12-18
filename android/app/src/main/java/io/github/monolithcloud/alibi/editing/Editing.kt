package io.github.monolithcloud.alibi.editing

import java.text.Collator

/**
 * Alibi's writing helpers, ported from the desktop's src/AlibiEditing.js and
 * held to the same answers by tests/vectors/editing.json (EditingTest). A
 * change here belongs there too, and the other way round.
 */
object Editing {
    private val todoPattern = Regex("""^(\s*)([-+*]|\d+[.)])(\s+)\[([ xX])\](?=\s|$)(.*)$""")
    private val itemPattern = Regex("""^(\s*)([-+*]|\d+[.)])(\s+)(.*)$""")
    private val listPattern = Regex("""^(\s*)([-+*]|\d+[.)]|>+)\s+(.*)$""")
    private val headingPattern = Regex("""^( {0,3})(#{1,6})(?=\s|$)\s*(.*)$""")
    private val listItemPattern = Regex("""^(\s*)([-+*]|\d+[.)])\s""")

    private fun nextMarker(marker: String) =
        if (marker[0].isDigit()) "${marker.dropLast(1).toInt() + 1}${marker.last()}" else marker

    /** What Enter starts after a todo: an open box, "" to end the list, null for no todo. */
    fun todoContinuation(line: String): String? {
        val m = todoPattern.find(line) ?: return null
        val g = m.groupValues
        if (g[5].isBlank()) return ""
        return g[1] + nextMarker(g[2]) + g[3] + "[ ] "
    }

    /** What Enter starts after a list item or quote: its marker, "" to end the list, null otherwise. */
    fun listContinuation(line: String): String? {
        val m = listPattern.find(line) ?: return null
        val g = m.groupValues
        if (g[3].isEmpty()) return ""
        return g[1] + nextMarker(g[2]) + " "
    }

    /** A todo is ticked or unticked, a list item gets a box, any other line becomes a todo. */
    fun toggleTodo(line: String): String {
        todoPattern.find(line)?.groupValues?.let { g ->
            return g[1] + g[2] + g[3] + "[" + (if (g[4] == " ") "x" else " ") + "]" + g[5]
        }
        itemPattern.find(line)?.groupValues?.let { g -> return g[1] + g[2] + g[3] + "[ ] " + g[4] }
        val indent = line.takeWhile { it.isWhitespace() }
        return indent + "- [ ] " + line.substring(indent.length)
    }

    /** The line as a heading of [level], or back to a paragraph at its own level or 0. */
    fun setHeading(line: String, level: Int): String {
        val m = headingPattern.find(line)
        val body = m?.groupValues?.get(3) ?: line.trimStart()
        val current = m?.groupValues?.get(2)?.length ?: 0
        if (level == 0 || level == current) return body
        return "#".repeat(level) + " " + body
    }

    data class Replacement(val start: Int, val end: Int, val text: String, val anchor: Int, val caret: Int)

    /** The lines the selection touches swap with the line above (-1) or below (1); null at an end. */
    fun moveLines(text: String, anchor: Int, caret: Int, direction: Int): Replacement? {
        val first = minOf(anchor, caret)
        var last = maxOf(anchor, caret)
        if (last > first && text[last - 1] == '\n') --last
        val start = lastIndexOf(text, '\n', first - 1) + 1
        var end = text.indexOf('\n', maxOf(start, last))
        if (end < 0) end = text.length
        val block = text.substring(start, end)
        val from: Int
        var to: Int
        val replacement: String
        val blockAt: Int
        if (direction < 0) {
            if (start == 0) return null
            from = lastIndexOf(text, '\n', start - 2) + 1
            to = end
            replacement = block + "\n" + text.substring(from, start - 1)
            blockAt = from
        } else {
            if (end == text.length) return null
            from = start
            to = text.indexOf('\n', end + 1)
            if (to < 0) to = text.length
            val next = text.substring(end + 1, to)
            replacement = next + "\n" + block
            blockAt = start + next.length + 1
        }
        val blockEnd = blockAt + block.length
        val newlineAfter = blockEnd < from + replacement.length || to < text.length
        fun place(position: Int) =
            if (position <= end) blockAt + position - start else blockEnd + (if (newlineAfter) 1 else 0)
        return Replacement(from, to, replacement, place(anchor), place(caret))
    }

    // JS lastIndexOf clamps a negative start to 0 (and so still finds a match there).
    private fun lastIndexOf(text: String, c: Char, from: Int) =
        if (from < 0) (if (text.startsWith(c)) 0 else -1) else text.lastIndexOf(c, from)

    private val pairs = mapOf("[" to "]", "(" to ")", "`" to "`")

    fun closingFor(character: String): String = pairs[character] ?: ""

    fun isClosing(character: String) = character == "]" || character == ")" || character == "`"

    /** Whether an opening character typed between [previous] and [next] gets its partner. */
    fun shouldPair(character: String, previous: String, next: String): Boolean {
        if (closingFor(character).isEmpty()) return false
        if (character == "`" && previous == "`") return false
        if (character == "`" && Regex("""\w""").containsMatchIn(previous)) return false
        return next.isEmpty() || Regex("""\s""").containsMatchIn(next) || Regex("""[\]).,;:!?`]""").containsMatchIn(next)
    }

    /** "[ ] " when "[" is typed just after a list item's marker, else "". */
    fun todoBoxFor(character: String, before: String): String =
        if (character == "[" && Regex("""^\s*([-+*]|\d+[.)])\s+$""").matches(before)) "[ ] " else ""

    /** Whether a typed " " or "]" only repeats a box just filled in at the end of a line. */
    fun repeatsTodoBox(character: String, before: String, after: String): Boolean =
        (character == " " || character == "]") && after.isEmpty() &&
            Regex("""^\s*([-+*]|\d+[.)])\s+\[ ] $""").matches(before)

    /** Whether Backspace between [previous] and [next] takes both: an empty pair. */
    fun isEmptyPair(previous: String, next: String): Boolean =
        previous.isNotEmpty() && closingFor(previous).isNotEmpty() && closingFor(previous) == next

    private fun indentOf(line: String) =
        line.takeWhile { it.isWhitespace() }.replace("\t", "    ").length

    private fun todoState(line: String): String {
        val g = todoPattern.find(line)?.groupValues ?: return ""
        return if (g[4] == " ") "open" else "done"
    }

    data class Settled(val lines: List<String>, val newIndex: List<Int>)

    /**
     * Ticked todos go to the bottom of their list, unticked ones up to the end
     * of the open ones, with what's nested under them. [lineIndexes] are the
     * lines just ticked or unticked.
     */
    fun settleTodos(original: List<String>, lineIndexes: List<Int>): Settled {
        val lines = original.toMutableList()
        val place = original.indices.toMutableList()
        for (id in lineIndexes.sorted()) {
            val at = place.indexOf(id)
            if (at < 0) continue
            val state = todoState(lines[at])
            if (state.isEmpty()) continue
            val indent = indentOf(lines[at])
            fun isSibling(line: String) = listItemPattern.containsMatchIn(line) && indentOf(line) == indent
            fun isInside(line: String) = line.isNotBlank() && (indentOf(line) > indent || isSibling(line))
            var first = at
            while (first > 0 && isInside(lines[first - 1])) --first
            var last = at
            while (last + 1 < lines.size && isInside(lines[last + 1])) ++last
            var blockEnd = at
            while (blockEnd + 1 <= last && !isSibling(lines[blockEnd + 1])) ++blockEnd
            val size = blockEnd - at + 1

            val rest = lines.subList(first, at) + lines.subList(blockEnd + 1, last + 1)
            var target = rest.size
            if (state == "open") {
                target = 0
                for (j in rest.indices) {
                    if (isSibling(rest[j]) && todoState(rest[j]) != "done") {
                        target = j + 1
                        while (target < rest.size && !isSibling(rest[target])) ++target
                    }
                }
            }
            if (first + target == at) continue
            val blockLines = lines.subList(at, at + size).toList()
            val blockPlaces = place.subList(at, at + size).toList()
            repeat(size) { lines.removeAt(at); place.removeAt(at) }
            lines.addAll(first + target, blockLines)
            place.addAll(first + target, blockPlaces)
        }
        val newIndex = MutableList(place.size) { 0 }
        place.forEachIndexed { n, old -> newIndex[old] = n }
        return Settled(lines, newIndex)
    }

    data class WikiTyped(val start: Int, val name: String, val heading: String?)

    /** The wiki link being typed at [caret] (after "[[" on its line), or null. */
    fun wikiLinkTyped(text: String, caret: Int): WikiTyped? {
        val lineStart = lastIndexOf(text, '\n', caret - 1) + 1
        val before = text.substring(lineStart, caret)
        val open = before.lastIndexOf("[[")
        if (open < 0) return null
        val typed = before.substring(open + 2)
        if ("]]" in typed || "|" in typed || "[" in typed) return null
        val hash = typed.indexOf('#')
        return WikiTyped(
            lineStart + open + 2,
            if (hash < 0) typed else typed.substring(0, hash),
            if (hash < 0) null else typed.substring(hash + 1),
        )
    }

    /** Names that fit [typed], best first; with nothing typed, all as they came. */
    fun <T> rankByName(entries: List<T>, typed: String, limit: Int, name: (T) -> String): List<T> {
        val query = typed.trim().lowercase()
        if (query.isEmpty()) return entries.take(limit)
        val wordStart = Regex("""[\s/_\-.(]""" + Regex.escape(query))
        val collator = Collator.getInstance()
        return entries.mapNotNull { entry ->
            val n = name(entry).lowercase()
            val rank = when {
                n.startsWith(query) -> 0
                wordStart.containsMatchIn(n) -> 1
                query in n -> 2
                else -> return@mapNotNull null
            }
            rank to entry
        }.sortedWith(compareBy<Pair<Int, T>> { it.first }.thenComparator { a, b -> collator.compare(name(a.second), name(b.second)) })
            .take(limit).map { it.second }
    }

    /** A line taken apart, as the desktop's lineParts does it for its right-click menu. */
    data class LineParts(
        val indent: String, val quote: String, val heading: Int, val inner: String,
        val marker: String, val box: String, val body: String,
    )

    private val quotedPattern = Regex("""^(\s*)((?:>[ \t]?)*)(.*)$""")

    fun lineParts(line: String): LineParts {
        val m = quotedPattern.find(line)!!.groupValues
        var body = m[3]
        var heading = 0
        headingPattern.find(body)?.groupValues?.let { heading = it[2].length; body = it[3] }
        var inner = ""
        var marker = ""
        var box = ""
        val todo = todoPattern.find(body)?.groupValues
        val item = itemPattern.find(body)?.groupValues
        if (todo != null) {
            inner = todo[1]; marker = todo[2]; box = todo[4]; body = todo[5].replaceFirst(Regex("""^[ \t]"""), "")
        } else if (item != null) {
            inner = item[1]; marker = item[2]; body = item[4]
        }
        return LineParts(m[1], m[2], heading, inner, marker, box, body)
    }

    private fun listKind(p: LineParts) = when {
        p.box.isNotEmpty() -> "todo"
        p.marker.isEmpty() -> ""
        p.marker[0].isDigit() -> "numbered"
        else -> "bullet"
    }

    data class LineKind(val heading: Int, val list: String, val quote: Boolean)

    /** What the menu ticks for a line: heading level, list kind ("bullet", "numbered", "todo", ""), quoted. */
    fun lineKind(line: String): LineKind = lineParts(line).let { LineKind(it.heading, listKind(it), it.quote.isNotEmpty()) }

    /**
     * The lines become [kind] ("paragraph", "bullet", "numbered", "todo",
     * "quote"), or lose it when they all are that already: see the desktop's
     * turnLines.
     */
    fun turnLines(lines: List<String>, kind: String): List<String> {
        val parts = lines.map(::lineParts)
        val filled = parts.filterIndexed { i, _ -> lines[i].isNotBlank() }
        val undo = kind != "paragraph" && filled.isNotEmpty() && filled.all {
            if (kind == "quote") it.quote.isNotEmpty() else listKind(it) == kind
        }
        val numbers = mutableMapOf<String, Int>()
        val styled = filled.firstOrNull { listKind(it) != "bullet" && it.marker.firstOrNull()?.isDigit() == true }
        val close = styled?.marker?.takeLast(1) ?: "."
        return lines.mapIndexed { i, line ->
            val p = parts[i]
            val lead = p.indent + p.quote + p.inner
            when {
                line.isBlank() && filled.isNotEmpty() -> line
                kind == "paragraph" -> p.body
                kind == "quote" -> when {
                    undo -> line.replaceFirst(Regex("""^(\s*)>[ \t]?"""), "$1")
                    p.quote.isNotEmpty() -> line
                    else -> "> $line"
                }
                undo -> if (kind == "todo") lead + p.marker + " " + p.body else lead + p.body
                kind == "bullet" -> lead + (if (p.marker in setOf("-", "+", "*")) p.marker else "-") + " " + p.body
                kind == "numbered" -> {
                    val n = (numbers[lead] ?: 0) + 1
                    numbers[lead] = n
                    "$lead$n$close ${p.body}"
                }
                else -> lead + p.marker.ifEmpty { "-" } + " [" + p.box.ifEmpty { " " } + "] " + p.body
            }
        }
    }

    data class Fence(val open: Int, val close: Int)

    private val fencePattern = Regex("""^ {0,3}(`{3,}|~{3,})""")

    /** The fenced code block line [index] is part of, fences included; close is lines.size when unclosed. */
    fun fenceAround(lines: List<String>, index: Int): Fence? {
        var open = -1
        var marker = ""
        for ((i, line) in lines.withIndex()) {
            val fence = fencePattern.find(line)
            if (open < 0) {
                if (i > index || (fence == null && i == index)) return null
                if (fence != null) {
                    val run = fence.groupValues[1]
                    if (!(run[0] == '`' && line.indexOf('`', fence.value.length) >= 0)) {
                        open = i
                        marker = run
                    }
                }
            } else if (fence != null) {
                val run = fence.groupValues[1]
                if (run[0] == marker[0] && run.length >= marker.length && line.substring(fence.value.length).isBlank()) {
                    if (index <= i) return Fence(open, i)
                    open = -1
                }
            }
        }
        return if (open >= 0) Fence(open, lines.size) else null
    }

    data class CodeBlock(val lines: List<String>, val first: Int, val last: Int)

    /** Lines [first] to [last] go into a fenced block, or out of the one they are in. */
    fun toggleCodeBlock(lines: List<String>, first: Int, last: Int): CodeBlock {
        val fence = fenceAround(lines, first)
        if (fence != null) {
            val inside = lines.subList(fence.open + 1, fence.close)
            val after = lines.subList(0, fence.open) + inside + lines.subList(minOf(lines.size, fence.close + 1), lines.size)
            val at = maxOf(0, minOf(fence.open, after.size - 1))
            return CodeBlock(after, at, at + maxOf(0, inside.size - 1))
        }
        return CodeBlock(
            lines.subList(0, first) + "```" + lines.subList(first, last + 1) + "```" + lines.subList(last + 1, lines.size),
            first + 1, last + 1,
        )
    }

    /** The `code` span the caret ([column]) is in or against, as the toggles take a span; null for none. */
    fun codeSpanAt(line: String, column: Int): Format.Span? {
        fun runAt(i: Int): Int { var n = 0; while (line.getOrNull(i + n) == '`') ++n; return n }
        var at = line.indexOf('`')
        while (at >= 0) {
            val size = runAt(at)
            var close = -1
            var next = line.indexOf('`', at + size)
            while (next >= 0) {
                val run = runAt(next)
                if (run == size) { close = next; break }
                next = line.indexOf('`', next + run)
            }
            if (close < 0) { at = line.indexOf('`', at + size); continue }
            if (column >= at && column <= close + size) return Format.Span(at, close + size, at + size, close, close)
            at = line.indexOf('`', close + size)
        }
        return null
    }
}
