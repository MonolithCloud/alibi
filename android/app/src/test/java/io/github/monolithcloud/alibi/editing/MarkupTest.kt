package io.github.monolithcloud.alibi.editing

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The desktop parser's answers (tests/vectors/markup.json) from the Kotlin port. */
class MarkupTest {
    private fun span(s: Markup.Span) = "[${s.start},${s.length}]"

    @Test fun parsesAsTheDesktopDoes() {
        val cases = JSONArray(File("../../tests/vectors/markup.json").readText())
        val failures = mutableListOf<String>()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val text = c.getString("text")
            val out = c.getJSONObject("out")
            val code = out.getJSONArray("code")
            val expectedCode = List(code.length()) { code.getJSONArray(it).let { a -> "[${a.getInt(0)},${a.getInt(1)}]" } }
            val items = out.getJSONArray("items")
            val expectedItems = List(items.length()) {
                val o = items.getJSONObject(it)
                val m = o.getJSONArray("markers")
                fun s(a: JSONArray) = "[${a.getInt(0)},${a.getInt(1)}]"
                "${o.getString("kind")} ${s(o.getJSONArray("content"))} ${s(m.getJSONArray(0))} ${s(m.getJSONArray(1))} ${s(o.getJSONArray("destination"))}"
            }
            val actualCode = Markup.codeSpans(text).map(::span)
            val actualItems = Markup.inlineMarkup(text).map {
                "${it.kind} ${span(it.content)} ${span(it.opening)} ${span(it.closing)} ${span(it.destination)}"
            }
            if (expectedCode != actualCode || expectedItems != actualItems)
                failures += "$text\n  expected $expectedCode $expectedItems\n  got      $actualCode $actualItems"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun marksOnHiddenLinks() {
        assertEquals(listOf(Markup.Mark(4, "↗")), Markup.marks("[web](https://a.org)", -1))
        assertEquals(listOf(Markup.Mark(6, "›")), Markup.marks("[[Note#Heading]]", -1))
        // At the link, its syntax shows and there is no mark.
        assertEquals(emptyList<Markup.Mark>(), Markup.marks("[[Note#Heading]]", 3))
        assertEquals(emptyList<Markup.Mark>(), Markup.marks("[[Note#Heading|alias]]", -1))
        assertEquals(emptyList<Markup.Mark>(), Markup.marks("[local](Other.md)", -1))
    }
}
