package io.github.monolithcloud.alibi.editing

import io.github.monolithcloud.alibi.editing.Typing.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TypingTest {
    /** Types [c] at the caret ("|" in [before]) and returns the result with its caret as "|". */
    private fun type(before: String, c: String): String {
        val at = before.indexOf('|')
        val text = before.removeRange(at, at + 1)
        val typed = State(text.substring(0, at) + c + text.substring(at), at + c.length)
        val result = Typing.apply(State(text, at), typed) ?: typed
        return result.text.substring(0, result.start) + "|" + result.text.substring(result.start)
    }

    private fun backspace(before: String): String {
        val at = before.indexOf('|')
        val text = before.removeRange(at, at + 1)
        val deleted = State(text.removeRange(at - 1, at), at - 1)
        val result = Typing.apply(State(text, at), deleted) ?: deleted
        return result.text.substring(0, result.start) + "|" + result.text.substring(result.start)
    }

    @Test fun enterGoesOnWithLists() {
        assertEquals("- milk\n- |", type("- milk|", "\n"))
        assertEquals("- [x] milk\n- [ ] |", type("- [x] milk|", "\n"))
        assertEquals("9. nine\n10. |", type("9. nine|", "\n"))
        assertEquals("> quote\n> |", type("> quote|", "\n"))
        assertEquals("plain\n|", type("plain|", "\n"))
    }

    @Test fun enterOnAnEmptyItemEndsTheList() {
        assertEquals("- a\n|", type("- a\n- |", "\n"))
        assertEquals("- [ ] a\n|", type("- [ ] a\n- [ ] |", "\n"))
    }

    @Test fun enterInsideAFenceIsPlain() {
        assertEquals("```\n- a\n|", type("```\n- a|", "\n"))
        assertEquals("```\nx\n```\n- a\n- |", type("```\nx\n```\n- a|", "\n"))
    }

    @Test fun bracketsComeInPairs() {
        assertEquals("[|]", type("|", "["))
        assertEquals("[[|]]", type("[|]", "["))
        assertEquals("(|)", type("|", "("))
        assertEquals("a(|b", type("a|b", "("))
        assertEquals("x`|", type("x|", "`"))
    }

    @Test fun closingStepsOver() {
        assertEquals("[a]|", type("[a|]", "]"))
        assertEquals("[[a]]|", type("[[a]|]", "]"))
        assertEquals("(a)|", type("(a|)", ")"))
    }

    @Test fun backspaceTakesAnEmptyPair() {
        assertEquals("|", backspace("[|]"))
        assertEquals("a|", backspace("a(|)"))
        assertEquals("[|b]", backspace("[a|b]"))
    }

    @Test fun bracketAfterAMarkerMakesATodo() {
        assertEquals("- [ ] |", type("- |", "["))
        // Typing the box out in full comes out as typed.
        assertEquals("- [ ] |", type("- [ ] |", "]"))
        assertEquals("- [ ] |", type("- [ ] |", " "))
    }

    @Test fun wordsReplacedByTheKeyboardAreLeftAlone() {
        // A keyboard's autocorrect swaps a whole word: not a keystroke.
        assertNull(Typing.apply(State("teh ", 3), State("the ", 3)))
    }

    @Test fun fences() {
        assertTrue(Typing.insideFence("```\na\n", 6))
        assertFalse(Typing.insideFence("```\na\n```\n", 10))
        assertTrue(Typing.insideFence("~~~~\n```\n", 9))
    }

    @Test fun outline() {
        val text = "# One\ntext\n## **Two** ##\n```\n# not\n```\n####### seven\n#none"
        assertEquals(
            listOf(Outline.Heading(1, "One", 0, 2), Outline.Heading(2, "Two", 11, 14)),
            Outline.headings(text),
        )
    }
}
