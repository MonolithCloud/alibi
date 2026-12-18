package io.github.monolithcloud.alibi.editing

import io.github.monolithcloud.alibi.editing.Typing.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {
    /** [text] with "|" for the caret, or "[" "]" around a selection... written as ‹ › here. */
    private fun state(marked: String): State {
        val caret = marked.indexOf('|')
        if (caret >= 0) return State(marked.removeRange(caret, caret + 1), caret)
        val start = marked.indexOf('‹')
        val text = marked.replace("‹", "").replace("›", "")
        return State(text, start, marked.indexOf('›') - 1)
    }

    private fun show(s: State) =
        if (s.start == s.end) s.text.substring(0, s.start) + "|" + s.text.substring(s.start)
        else s.text.substring(0, s.start) + "‹" + s.text.substring(s.start, s.end) + "›" + s.text.substring(s.end)

    @Test fun emphasisSpansAsTheDesktopFindsThem() {
        // The spans the shared toggleWrap cases give by hand.
        assertEquals(Format.Span(2, 10, 4, 8, 8), Format.emphasisSpan("a **bold** b", 6, "**"))
        assertEquals(Format.Span(2, 8, 3, 7, 7), Format.emphasisSpan("***both***", 5, "*"))
        assertNull(Format.emphasisSpan("a **bold** b", 1, "**"))
        assertNull(Format.emphasisSpan("```\n**x**", 6, "**"))
    }

    @Test fun boldAtTheCaret() {
        assertEquals("a **|** b", show(Format.toggleWrap(state("a | b"), "**")))
        assertEquals("a b|old b", show(Format.toggleWrap(state("a **b|old** b"), "**")))
        assertEquals("a **bold**| b", show(Format.toggleWrap(state("a **bold|** b"), "**")))
        assertEquals("x `‹code›` y", show(Format.toggleWrap(state("x ‹code› y"), "`")))
    }

    @Test fun headingsCycle() {
        assertEquals("# Title|", show(Format.cycleHeading(state("Title|"))))
        assertEquals("## Ti|tle", show(Format.cycleHeading(state("# Ti|tle"))))
        assertEquals("### Title|", show(Format.cycleHeading(state("## Title|"))))
        assertEquals("#### Title|", show(Format.cycleHeading(state("### Title|"))))
        assertEquals("###### Title|", show(Format.cycleHeading(state("##### Title|"))))
        assertEquals("Title|", show(Format.cycleHeading(state("###### Title|"))))
        assertEquals("a\n# b|\nc", show(Format.cycleHeading(state("a\nb|\nc"))))
    }

    @Test fun lists() {
        // The desktop menu's rules (shared cases in editing.json); here how the caret fares.
        assertEquals("- milk|", show(Format.turnLines(state("milk|"), "bullet")))
        assertEquals("milk|", show(Format.turnLines(state("- milk|"), "bullet")))
        assertEquals("- ‹a\n- b›", show(Format.turnLines(state("‹a\nb›"), "bullet")))
        assertEquals("1. ‹a\n\n2. b›", show(Format.turnLines(state("‹- a\n\nb›"), "numbered")))
        assertEquals("a|", show(Format.turnLines(state("1. a|"), "numbered")))
        assertEquals("- a|", show(Format.turnLines(state("1. a|"), "bullet")))
        assertEquals("1. a|", show(Format.turnLines(state("- [ ] a|"), "numbered")))
        assertEquals("- mi|lk", show(Format.turnLines(state("- [x] mi|lk"), "bullet")))
        // On a new, empty line a list starts; an empty item ends it.
        assertEquals("a\n- |", show(Format.turnLines(state("a\n|"), "bullet")))
        assertEquals("a\n1. |", show(Format.turnLines(state("a\n|"), "numbered")))
        assertEquals("- a\n|", show(Format.turnLines(state("- a\n- |"), "bullet")))
        assertEquals("- a\n1. |", show(Format.turnLines(state("- a\n- |"), "numbered")))
        assertEquals("- [ ] milk|", show(Format.toggleTodo(state("milk|"))))
        // Ticked, it stays where it is, unless the list settles as asked.
        assertEquals("- [x] mi|lk\n- [ ] eggs", show(Format.toggleTodo(state("- [ ] mi|lk\n- [ ] eggs"))))
        assertEquals("- [ ] eggs\n- [x] mi|lk", show(Format.toggleTodo(state("- [ ] mi|lk\n- [ ] eggs"), settle = true)))
        assertEquals("a\n- [ ] |", show(Format.toggleTodo(state("a\n|"))))
        assertEquals("- [ ] a\n- [ ] |", show(Format.toggleTodo(state("- [ ] a\n- |"))))
    }

    @Test fun quotes() {
        assertEquals("> wise|", show(Format.turnLines(state("wise|"), "quote")))
        assertEquals("wise|", show(Format.turnLines(state("> wise|"), "quote")))
        assertEquals("a\n> |", show(Format.turnLines(state("a\n|"), "quote")))
        assertEquals("> ‹a\n\n> b›", show(Format.turnLines(state("‹a\n\nb›"), "quote")))
    }

    @Test fun codeBlocks() {
        assertEquals("a\n```\nb|\n```\nc", show(Format.toggleCodeBlock(state("a\nb|\nc"))))
        assertEquals("a\nb|\nc", show(Format.toggleCodeBlock(state("a\n```\nb|\n```\nc"))))
        assertEquals("```\n‹a\nb›\n```", show(Format.toggleCodeBlock(state("‹a\nb›"))))
        assertEquals("‹a\nb›", show(Format.toggleCodeBlock(state("```\n‹a\nb›\n```"))))
    }

    @Test fun links() {
        assertEquals("see [[|]]", show(Format.wikiLink(state("see |"))))
        assertEquals("see [[Home]]|", show(Format.wikiLink(state("see ‹Home›"))))
        assertEquals("see [[Ideas/Plan]]|", show(Format.wikiLink(state("see ‹plan›"), "Ideas/Plan")))
        assertEquals("[‹link text›](https://)", show(Format.webLink(state("|"), null)))
        assertEquals("[site](‹https://›)", show(Format.webLink(state("‹site›"), null)))
        assertEquals("[site](https://a.org)|", show(Format.webLink(state("‹site›"), "https://a.org")))
        assertEquals("[‹link text›](https://a.org)", show(Format.webLink(state("|"), "https://a.org")))
    }

    @Test fun nesting() {
        assertEquals("- a\n    - b|", show(Format.indentList(state("- a\n- b|"), outdent = false)!!))
        assertEquals("- a\n- b|", show(Format.indentList(state("- a\n    - b|"), outdent = true)!!))
        // The selection keeps to its letters, as the desktop's Tab leaves it.
        assertEquals("    ‹- a\n      more›", show(Format.indentList(state("‹- a\n  more›"), outdent = false)!!))
        assertNull(Format.indentList(state("plain|"), outdent = false))
    }

    @Test fun moving() {
        assertEquals("two|\none", show(Format.moveLines(state("one\ntwo|"), -1)!!))
        assertNull(Format.moveLines(state("one|\ntwo"), -1))
    }
}
