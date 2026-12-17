package io.github.monolithcloud.alibi.editing

import io.github.monolithcloud.alibi.editing.Typing.State

/**
 * What the bar over the keyboard does to the text: the desktop's own
 * formatting where it has one (toggleWrap from src/EditorMutations.js with
 * Backend::emphasisSpanAt, setHeading and toggleTodo from AlibiEditing.js,
 * moveLines, Main.qml's indentListItems), and a few for the phone, where
 * the desktop has keys instead (lists, quotes, links). Each takes the text
 * and selection and gives what they become; null when it doesn't apply.
 */
object Format {
    /** The emphasis of [marker]'s kind around [position], as Backend::emphasisSpanAt finds it. */
    data class Span(val start: Int, val end: Int, val contentStart: Int, val contentEnd: Int, val textEnd: Int)

    fun emphasisSpan(text: String, position: Int, marker: String): Span? {
        val lineStart = text.lastIndexOf('\n', position - 1) + 1
        if (Typing.insideFence(text, lineStart) || Markup.openingFenceLength(lineOf(text, position)) > 0) return null
        val line = lineOf(text, position)
        val kind = when (marker) {
            "**" -> Markup.Kind.Bold
            "~~" -> Markup.Kind.Strikethrough
            else -> Markup.Kind.Italic
        }
        val offset = position - lineStart
        val markup = Markup.inlineMarkup(line)
        for (item in markup) {
            if (item.kind != kind || offset < item.opening.start || offset > item.closing.end) continue
            // The visible text ends before the chain of nested emphasis closing with it.
            var textEnd = item.content.end
            var moved = true
            while (moved) {
                moved = false
                for (nested in markup) {
                    val closing = nested.closing
                    if (closing.start >= item.content.start && closing.length > 0 && closing.end == textEnd) {
                        textEnd = closing.start
                        moved = true
                    }
                }
            }
            return Span(lineStart + item.opening.start, lineStart + item.closing.end,
                lineStart + item.content.start, lineStart + item.content.end, lineStart + textEnd)
        }
        return null
    }

    /**
     * Bold, italic, strikethrough or code: wraps the selection, or unwraps it
     * when the marker is already there. With nothing selected it acts on the
     * span around the caret: at the end of its text the caret steps past the
     * closing marker, anywhere else in it the span comes off.
     */
    fun toggleWrap(s: State, marker: String, span: Span? = if (marker == "`") null else emphasisSpan(s.text, s.start, marker)): State {
        val text = s.text
        val start = s.start
        val end = s.end
        if (start == end && span != null) {
            return when {
                start == span.end -> State(text, span.textEnd)
                start >= span.textEnd -> State(text, span.end)
                else -> {
                    val content = text.substring(span.contentStart, span.contentEnd)
                    val caret = maxOf(0, start - span.contentStart)
                    replace(text, span.start, span.end, content, caret, caret)
                }
            }
        }
        val size = marker.length
        val mark = marker[0]
        fun runFrom(position: Int, step: Int, limit: Int): Int {
            var run = 0
            while (position + run * step != limit && text.getOrNull(position + run * step) == mark) ++run
            return run
        }
        fun holds(run: Int) = run == size || (mark == '*' && run == 3)
        fun hasMarker(part: String) = Regex(Regex.escape(mark.toString()) + "+").findAll(part).any { holds(it.value.length) }
        val selected = text.substring(start, end)
        val inner = if (selected.length >= 2 * size) selected.substring(size, selected.length - size) else ""
        return if (holds(runFrom(start - 1, -1, -1)) && holds(runFrom(end, 1, text.length)) && !hasMarker(selected)) {
            replace(text, start - size, end + size, selected, 0, selected.length)
        } else if (selected.length >= 2 * size && holds(runFrom(start, 1, end)) &&
            holds(runFrom(end - 1, -1, start - 1)) && !hasMarker(inner) &&
            text.getOrNull(start - 1) != mark && text.getOrNull(end) != mark
        ) {
            replace(text, start, end, inner, 0, inner.length)
        } else {
            replace(text, start, end, marker + selected + marker, size, size + selected.length)
        }
    }

    private fun replace(text: String, from: Int, to: Int, with: String, selStart: Int, selEnd: Int) =
        State(text.substring(0, from) + with + text.substring(to), from + selStart, from + selEnd)

    private fun lineOf(text: String, position: Int): String {
        val start = text.lastIndexOf('\n', position - 1) + 1
        val end = text.indexOf('\n', position).let { if (it < 0) text.length else it }
        return text.substring(start, end)
    }

    /** The lines the selection touches: where they start and end, as the desktop counts them. */
    private fun lineRange(s: State): IntRange {
        val start = if (s.start > 0) s.text.lastIndexOf('\n', s.start - 1) + 1 else 0
        // A selection that ends at the very start of a line leaves that line be.
        val last = if (s.end > s.start && s.text.getOrNull(s.end - 1) == '\n') s.end - 1 else s.end
        val end = s.text.indexOf('\n', maxOf(start, last)).let { if (it < 0) s.text.length else it }
        return start until end
    }

    /**
     * Rewrites each line the selection touches with [rewrite], keeping the
     * selection on the same text in its lines (or the caret at a line's end
     * when its text went).
     */
    private fun rewriteLines(s: State, rewrite: (index: Int, line: String) -> String): State {
        val range = lineRange(s)
        val lines = s.text.substring(range.first, range.last + 1).split('\n')
        val rewritten = lines.mapIndexed(rewrite)
        val joined = rewritten.joinToString("\n")
        fun place(position: Int): Int {
            // Which line, and how far from its end: a marker added or taken at
            // the start leaves the caret on the same letter.
            var lineStart = range.first
            for ((i, line) in lines.withIndex()) {
                val lineEnd = lineStart + line.length
                if (position <= lineEnd || i == lines.lastIndex) {
                    val newStart = range.first + rewritten.take(i).sumOf { it.length + 1 }
                    // Inside the part of the line that changed, it lands just after the new part.
                    var same = line.reversed().commonPrefixWith(rewritten[i].reversed()).length
                    // The space after a marker belongs to the marker.
                    while (same > 0 && line[line.length - same].isWhitespace()) --same
                    val fromEnd = (lineEnd - position).coerceIn(0, minOf(line.length, same))
                    return (newStart + rewritten[i].length - fromEnd).coerceAtLeast(newStart)
                }
                lineStart = lineEnd + 1
            }
            return position
        }
        val text = s.text.substring(0, range.first) + joined + s.text.substring(range.last + 1)
        return State(text, place(s.start), place(s.end))
    }

    /** H on the bar: the caret's line steps through heading levels 1 to 6 and back to a paragraph. */
    fun cycleHeading(s: State): State = rewriteLines(State(s.text, s.start)) { _, line ->
        val level = Regex("""^ {0,3}(#{1,6})(?=\s|$)""").find(line)?.groupValues?.get(1)?.length ?: 0
        Editing.setHeading(line, if (level >= 6) 0 else level + 1)
    }

    private val item = Regex("""^(\s*)([-+*]|\d+[.)])(\s+)""")
    private val todo = Regex("""^(\s*)([-+*]|\d+[.)])(\s+)\[([ xX])\](?=\s|$)""")

    /**
     * The lines become a bullet list, or a numbered one when [numbered]
     * (a todo keeps its box); lines that are all that kind of list already
     * become plain text again, boxes and all.
     */
    fun toggleList(s: State, numbered: Boolean): State {
        val range = lineRange(s)
        val lines = s.text.substring(range.first, range.last + 1).split('\n')
        val filled = lines.filter { it.isNotBlank() }
        fun isKind(line: String): Boolean {
            val marker = item.find(line)?.groupValues?.get(2) ?: return false
            return marker[0].isDigit() == numbered
        }
        val remove = filled.isNotEmpty() && filled.all(::isKind)
        var number = 0
        return rewriteLines(s) { _, line ->
            // Blank lines between items stay blank; a new, empty line starts the list.
            if (line.isBlank() && filled.isNotEmpty()) return@rewriteLines line
            val m = item.find(line)
            val indent = m?.groupValues?.get(1) ?: line.takeWhile { it == ' ' || it == '\t' }
            val rest = if (m != null) line.substring(m.range.last + 1) else line.substring(indent.length)
            when {
                remove -> indent + rest.replaceFirst(Regex("""^\[[ xX]\](\s|$)"""), "")
                numbered -> indent + "${++number}. " + rest
                else -> "$indent- $rest"
            }
        }
    }

    /**
     * The todo button: on a todo it ticks or unticks it, and the list settles
     * as on the desktop; any other line becomes a todo.
     */
    fun toggleTodo(s: State): State {
        val range = lineRange(s)
        val firstLine = s.text.substring(0, range.first).count { it == '\n' }
        val wasTodo = mutableListOf<Int>()
        val toggled = rewriteLines(s) { i, line ->
            if (todo.containsMatchIn(line)) wasTodo += firstLine + i
            Editing.toggleTodo(line)
        }
        if (wasTodo.isEmpty()) return toggled
        val lines = toggled.text.split('\n')
        val settled = Editing.settleTodos(lines, wasTodo)
        fun place(position: Int): Int {
            val line = toggled.text.substring(0, position).count { it == '\n' }
            val column = position - (toggled.text.lastIndexOf('\n', position - 1) + 1)
            val newLine = settled.newIndex[line]
            val start = settled.lines.take(newLine).sumOf { it.length + 1 }
            return start + column.coerceAtMost(settled.lines[newLine].length)
        }
        return State(settled.lines.joinToString("\n"), place(toggled.start), place(toggled.end))
    }

    /** The lines become a quote, or plain again when they all are one. */
    fun toggleQuote(s: State): State {
        val range = lineRange(s)
        val lines = s.text.substring(range.first, range.last + 1).split('\n').filter { it.isNotBlank() }
        val remove = lines.isNotEmpty() && lines.all { it.trimStart().startsWith(">") }
        return rewriteLines(s) { _, line ->
            when {
                line.isBlank() && lines.isNotEmpty() -> line
                remove -> line.replaceFirst(Regex("""^(\s*)>\s?"""), "$1")
                else -> "> $line"
            }
        }
    }

    /**
     * A link to the note [insert] (as Vault.linkTargets writes it) in place of
     * the selection, the caret after it. Without one: [[ ]] around the
     * selection, or an empty one with the caret inside.
     */
    fun wikiLink(s: State, insert: String? = null): State {
        if (insert != null) {
            val link = "[[$insert]]"
            return replace(s.text, s.start, s.end, link, link.length, link.length)
        }
        val selected = s.text.substring(s.start, s.end)
        return if (selected.isEmpty()) replace(s.text, s.start, s.end, "[[]]", 2, 2)
        else replace(s.text, s.start, s.end, "[[$selected]]", selected.length + 4, selected.length + 4)
    }

    /**
     * A web link, as the desktop's Ctrl+K writes it: the selection (or "link
     * text", selected to type over) as its text, [url] (or "https://", selected
     * to fill in) as where it goes.
     */
    fun webLink(s: State, url: String?): State {
        val selected = s.text.substring(s.start, s.end)
        val label = selected.ifEmpty { "link text" }
        fun escapeText(t: String) = t.replace("\\", "\\\\").replace("[", "\\[").replace("]", "\\]")
        fun escapeUrl(t: String) = t.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
        val shownLabel = escapeText(label)
        val markdown = "[" + shownLabel + "](" + escapeUrl(url ?: "https://") + ")"
        return when {
            selected.isEmpty() -> replace(s.text, s.start, s.end, markdown, 1, 1 + shownLabel.length)
            url == null -> replace(s.text, s.start, s.end, markdown, shownLabel.length + 3, markdown.length - 1)
            else -> replace(s.text, s.start, s.end, markdown, markdown.length, markdown.length)
        }
    }

    /**
     * Tab and Shift+Tab on the desktop (Main.qml's indentListItems): list
     * items nest four spaces deeper or lift back out, all by the same step.
     * Null when the selection doesn't start at a list item.
     */
    fun indentList(s: State, outdent: Boolean): State? {
        fun listItem(line: String) = Regex("""^[ \t]*(?:[-+*]|\d+[.)])[ \t]""").containsMatchIn(line) &&
            !Regex("""^ {0,3}([-*])([ \t]*\1){2,}[ \t]*$""").containsMatchIn(line)
        fun columns(line: String) = line.takeWhile { it == ' ' || it == '\t' }
            .fold(0) { column, c -> if (c == '\t') column + 4 - column % 4 else column + 1 }
        val range = lineRange(s)
        val lines = s.text.substring(range.first, range.last + 1).split('\n')
        val filled = lines.filter { it.isNotBlank() }
        if (!listItem(filled.firstOrNull() ?: "") || filled.any { !it[0].isWhitespace() && !listItem(it) } ||
            Typing.insideFence(s.text, range.first)
        ) return null
        val step = if (outdent) -minOf(4, filled.minOf(::columns)) else 4
        if (step == 0) return s
        return rewriteLines(s) { _, line ->
            if (line.isBlank()) line
            else " ".repeat(columns(line) + step) + line.trimStart(' ', '\t')
        }
    }

    /** Alt+Up and Alt+Down on the desktop: the lines swap with the one above or below. */
    fun moveLines(s: State, direction: Int): State? {
        val r = Editing.moveLines(s.text, s.start, s.end, direction) ?: return null
        return State(s.text.substring(0, r.start) + r.text + s.text.substring(r.end), minOf(r.anchor, r.caret), maxOf(r.anchor, r.caret))
    }
}
