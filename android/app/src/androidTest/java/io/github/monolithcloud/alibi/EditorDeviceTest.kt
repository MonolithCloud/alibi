package io.github.monolithcloud.alibi

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import io.github.monolithcloud.alibi.ui.AlibiApp
import io.github.monolithcloud.alibi.ui.AlibiState
import io.github.monolithcloud.alibi.ui.AlibiTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Drives the editor on the phone, in a throwaway vault in the app's own
 * storage (never the notes, never the app's settings). Screenshots go to the
 * app's external files (bin/device-test pulls them to app/build/device-shots).
 */
class EditorDeviceTest {
    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val vault = File(context.cacheDir, "test-vault")
    private val shots = File(context.getExternalFilesDir(null), "device-shots")
    private lateinit var state: AlibiState

    private fun note(name: String, text: String) = File(vault, name).apply { parentFile?.mkdirs(); writeText(text) }

    @Before fun start() {
        vault.deleteRecursively()
        shots.mkdirs()
        context.getSharedPreferences("alibi-test", 0).edit().clear().commit()
        note("Home.md", "# Home\n\n## Section\nWelcome.\n")
        note("Other.md", "Other text\n")
        compose.runOnUiThread { state = AlibiState(context, settings = "alibi-test", vaultFolder = vault) }
        compose.setContent { AlibiTheme { AlibiApp(state) } }
        compose.runOnUiThread { state.onResume() }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(shots, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun open(name: String) {
        compose.onNodeWithText(name).performClick()
        compose.waitForIdle()
    }

    private val page get() = compose.onNodeWithTag("page")
    private val text get() = state.editor!!.text.text

    private fun layout(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.first()
    }

    /** Taps the page on the character at [offset] of what the page shows. */
    private fun tapAt(offset: Int) {
        val box = layout(page).getBoundingBox(offset)
        // The text sits inside the field's padding (TextField without a label: 16 dp all round).
        val inset = 16 * context.resources.displayMetrics.density
        page.performTouchInput { click(Offset(box.center.x + inset, box.center.y + inset)) }
        compose.waitForIdle()
    }

    /** Types like a keyboard: one key at a time. */
    private fun keys(typed: String) = typed.forEach { page.performTextInput(it.toString()) }

    private fun saved(name: String, expected: String) {
        compose.waitUntil(5_000) { File(vault, name).readText() == expected }
    }

    @Test fun stylesTheWayTheDesktopDoes() {
        note("Styles.md", """
            # Heading one
            ## Heading two
            ### Heading three
            Some **bold**, *italic*, ~~gone~~ and `code`.
            - [ ] open todo
            - [x] done todo
            - plain item
            > a quote
            See [[Home]], [[Missing note]], [[Home#Section]] and [the web](https://example.com).
            Bare https://example.org too.
        """.trimIndent())
        compose.runOnUiThread { state.rescan() }
        shot("01-tree")
        open("Styles")
        shot("02-styles")
    }

    @Test fun typingHelpers() {
        open("Other")
        page.performClick()
        compose.runOnUiThread { state.editor!!.placeCaret(text.length) }
        keys("- milk")
        page.performTextInput("\n")
        assertEquals("Other text\n- milk\n- ", text)
        page.performTextInput("[")
        assertEquals("Other text\n- milk\n- [ ] ", text)
        keys("eggs (")
        assertEquals("Other text\n- milk\n- [ ] eggs ()", text)
        page.performTextInput(")")
        assertEquals("Other text\n- milk\n- [ ] eggs ()", text)
        page.performTextInput("\n")
        page.performTextInput("\n")
        assertEquals("Other text\n- milk\n- [ ] eggs ()\n", text)
        shot("03-typed")
        saved("Other.md", text)
    }

    @Test fun linkPickerAndLinks() {
        open("Other")
        page.performClick()
        compose.runOnUiThread { state.editor!!.placeCaret(text.length) }
        page.performTextInput("[")
        page.performTextInput("[")
        keys("Ho")
        assertEquals("Other text\n[[Ho]]", text)
        shot("04-picker")
        compose.onNodeWithText("Home").performClick()
        assertEquals("Other text\n[[Home]]", text)
        keys("\nmore")
        shot("05-link-hidden")
        // The link's text, as the page shows it with the syntax hidden.
        val shown = layout(page).layoutInput.text.text
        tapAt(shown.indexOf("Home") + 1)
        compose.waitUntil(3_000) { state.editor?.note?.file?.name == "Home.md" }
        shot("06-followed")
        compose.runOnUiThread { state.back() }
        compose.waitForIdle()
        assertEquals("Other.md", state.editor!!.note.file.name)
    }

    @Test fun tappingABoxTicksIt() {
        note("Todos.md", "- [ ] one\n- [ ] two\n- [x] done\n")
        compose.runOnUiThread { state.rescan() }
        open("Todos")
        tapAt(3)
        // Ticked goes to the bottom of its list, as on the desktop.
        assertEquals("- [ ] two\n- [x] done\n- [x] one\n", text)
        shot("07-ticked")
        saved("Todos.md", text)
    }
}
