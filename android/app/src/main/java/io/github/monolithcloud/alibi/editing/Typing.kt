package io.github.monolithcloud.alibi.editing

/**
 * What a keystroke becomes, as the desktop's editor does it (Main.qml's
 * smartReturn and key handling, with AlibiEditing's rules): Enter goes on
 * with a list or todo (or ends an empty one), brackets come in pairs, a
 * closing one steps over its partner, Backspace takes an empty pair, and "["
 * after a list marker makes a todo. The phone's keyboard reports a change of
 * text, not a key, so the change is read back into the key that made it.
 */
object Typing {
    data class State(val text: String, val start: Int, val end: Int = start)

    /** The state the change from [old] to [new] should give instead, or null to keep [new]. */
    fun apply(old: State, new: State): State? {
        if (new.start != new.end) return null
        val a = old.text
        val b = new.text
        val head = a.substring(0, old.start)
        val tail = a.substring(old.end)
        // A keystroke at the caret: what was selected goes, what was typed comes.
        // Read from the caret, since "]" typed before a "]" looks the same either side.
        if (b.length >= head.length + tail.length && b.startsWith(head) && b.endsWith(tail)) {
            val inserted = b.substring(head.length, b.length - tail.length)
            if (inserted.length == 1 && new.start == old.start + 1)
                return type(head + tail, old.start, inserted, hadSelection = old.end > old.start)
            return null
        }
        // Backspace with nothing selected.
        if (old.start == old.end && old.start > 0 && new.start == old.start - 1 &&
            b == a.removeRange(old.start - 1, old.start)
        ) return backspace(a, old.start - 1)
        return null
    }

    private fun backspace(text: String, at: Int): State? {
        val previous = text.substring(at, at + 1)
        val next = text.getOrNull(at + 1)?.toString() ?: ""
        if (!Editing.isEmptyPair(previous, next)) return null
        return State(text.removeRange(at, at + 2), at)
    }

    /** [c] typed at [at] in [text] (any selection already gone). */
    private fun type(text: String, at: Int, c: String, hadSelection: Boolean): State? {
        val lineStart = text.lastIndexOf('\n', at - 1) + 1
        val lineEnd = text.indexOf('\n', at).let { if (it < 0) text.length else it }
        val before = text.substring(lineStart, at)
        val after = text.substring(at, lineEnd)
        val previous = if (at > 0) text.substring(at - 1, at) else ""
        val next = if (at < text.length) text.substring(at, at + 1) else ""
        fun insert(s: String, caret: Int = s.length) = State(text.substring(0, at) + s + text.substring(at), at + caret)

        if (c == "\n") {
            if (insideFence(text, lineStart)) return null
            val continuation = Editing.todoContinuation(before) ?: Editing.listContinuation(before) ?: return null
            // An empty item ends the list where it stands, the caret staying on its line.
            if (continuation.isEmpty()) return State(text.substring(0, lineStart) + text.substring(at), lineStart)
            return insert("\n" + continuation)
        }
        if (hadSelection) return null
        if (Editing.isClosing(c) && next == c) return State(text, at + 1)
        if (Editing.repeatsTodoBox(c, before, after)) return State(text, at)
        Editing.todoBoxFor(c, before).takeIf { it.isNotEmpty() }?.let { return insert(it) }
        if (Editing.shouldPair(c, previous, next)) return insert(c + Editing.closingFor(c), 1)
        return null
    }

    /** Whether the line starting at [lineStart] is inside a fenced code block. */
    fun insideFence(text: String, lineStart: Int): Boolean {
        var open = 0
        var marker = '`'
        for (line in text.substring(0, lineStart).split('\n').dropLast(1)) {
            if (open > 0) {
                if (Markup.closesFence(line, open, marker)) open = 0
            } else {
                open = Markup.openingFenceLength(line)
                if (open > 0) marker = line.trim()[0]
            }
        }
        return open > 0
    }
}
