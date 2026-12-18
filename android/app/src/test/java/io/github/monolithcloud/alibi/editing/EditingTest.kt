package io.github.monolithcloud.alibi.editing

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Runs the cases the desktop's src/AlibiEditing.js answered
 * (tests/vectors/editing.json, filled by tests/vectors/fill-expected.mjs)
 * through the Kotlin port, so both apps write the same way.
 */
class EditingTest {
    // Gradle runs unit tests in the module's folder, android/app.
    private val vectors = File("../../tests/vectors/editing.json")

    private fun JSONArray.strings() = List(length()) { getString(it) }
    private fun JSONArray.ints() = List(length()) { getInt(it) }

    private fun run(fn: String, a: JSONArray): Any? = when (fn) {
        "todoContinuation" -> Editing.todoContinuation(a.getString(0))
        "listContinuation" -> Editing.listContinuation(a.getString(0))
        "toggleTodo" -> Editing.toggleTodo(a.getString(0))
        "setHeading" -> Editing.setHeading(a.getString(0), a.getInt(1))
        "moveLines" -> Editing.moveLines(a.getString(0), a.getInt(1), a.getInt(2), a.getInt(3))?.let {
            JSONObject().put("start", it.start).put("end", it.end).put("text", it.text)
                .put("anchor", it.anchor).put("caret", it.caret)
        }
        "closingFor" -> Editing.closingFor(a.getString(0))
        "isClosing" -> Editing.isClosing(a.getString(0))
        "shouldPair" -> Editing.shouldPair(a.getString(0), a.getString(1), a.getString(2))
        "todoBoxFor" -> Editing.todoBoxFor(a.getString(0), a.getString(1))
        "repeatsTodoBox" -> Editing.repeatsTodoBox(a.getString(0), a.getString(1), a.getString(2))
        "isEmptyPair" -> Editing.isEmptyPair(a.getString(0), a.getString(1))
        "settleTodos" -> Editing.settleTodos(a.getJSONArray(0).strings(), a.getJSONArray(1).ints()).let {
            JSONObject().put("lines", JSONArray(it.lines)).put("newIndex", JSONArray(it.newIndex))
        }
        "wikiLinkTyped" -> Editing.wikiLinkTyped(a.getString(0), a.getInt(1))?.let {
            JSONObject().put("start", it.start).put("name", it.name).put("heading", it.heading ?: JSONObject.NULL)
        }
        "rankByName" -> {
            val entries = a.getJSONArray(0).let { arr -> List(arr.length()) { arr.getJSONObject(it) } }
            JSONArray(Editing.rankByName(entries, a.getString(1), a.getInt(2)) { it.getString("name") })
        }
        "toggleWrapOn" -> {
            val span = a.optJSONObject(4)?.let {
                Format.Span(it.getInt("start"), it.getInt("end"), it.getInt("contentStart"), it.getInt("contentEnd"), it.getInt("textEnd"))
            }
            val s = Typing.State(a.getString(0), a.getInt(1), a.getInt(2))
            Format.toggleWrap(s, a.getString(3), span).let {
                JSONObject().put("text", it.text).put("start", it.start).put("end", it.end)
            }
        }
        "lineKind" -> Editing.lineKind(a.getString(0)).let {
            JSONObject().put("heading", it.heading).put("list", it.list).put("quote", it.quote)
        }
        "turnLines" -> JSONArray(Editing.turnLines(a.getJSONArray(0).strings(), a.getString(1)))
        "fenceAround" -> Editing.fenceAround(a.getJSONArray(0).strings(), a.getInt(1))?.let {
            JSONObject().put("open", it.open).put("close", it.close)
        }
        "toggleCodeBlock" -> Editing.toggleCodeBlock(a.getJSONArray(0).strings(), a.getInt(1), a.getInt(2)).let {
            JSONObject().put("lines", JSONArray(it.lines)).put("first", it.first).put("last", it.last)
        }
        "codeSpanAt" -> Editing.codeSpanAt(a.getString(0), a.getInt(1))?.let {
            JSONObject().put("start", it.start).put("end", it.end).put("contentStart", it.contentStart)
                .put("contentEnd", it.contentEnd).put("textEnd", it.textEnd)
        }
        else -> throw AssertionError("No Kotlin port of $fn")
    }

    // Plain Kotlin values, so two answers compare with == (key order aside).
    private fun plain(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> value.keys().asSequence().associateWith { plain(value.get(it)) }
        is JSONArray -> List(value.length()) { plain(value.get(it)) }
        is Number -> value.toLong()
        else -> value
    }

    private fun same(expected: Any?, actual: Any?) = plain(expected) == plain(actual)

    @Test fun answersAsTheDesktopDoes() {
        val cases = JSONArray(vectors.readText())
        val failures = mutableListOf<String>()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val fn = c.getString("fn")
            val args = c.getJSONArray("args")
            val expected = c.get("out")
            val actual = run(fn, args)
            if (!same(expected, actual)) failures += "$fn$args: expected $expected, got $actual"
        }
        assertTrue("${cases.length()} cases\n" + failures.joinToString("\n"), failures.isEmpty())
    }
}
