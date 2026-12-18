package io.github.monolithcloud.alibi

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import io.github.monolithcloud.alibi.ui.AlibiApp
import io.github.monolithcloud.alibi.ui.AlibiState
import io.github.monolithcloud.alibi.ui.AlibiTheme
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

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
        // The window as MainActivity and the manifest set it up: edge to edge,
        // resized for the keyboard.
        compose.runOnUiThread {
            // A phone gone dark or locked mid-run would show the tests no window.
            compose.activity.setShowWhenLocked(true)
            compose.activity.setTurnScreenOn(true)
            compose.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            compose.activity.enableEdgeToEdge()
            @Suppress("DEPRECATION")
            compose.activity.window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        compose.setContent { AlibiTheme(state.palette) { AlibiApp(state) } }
        compose.runOnUiThread { state.onResume() }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(shots, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The whole screen, keyboard and all, as the phone shows it. */
    private fun screen(name: String) {
        compose.waitForIdle()
        Thread.sleep(1200) // the keyboard slides in
        val bitmap = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(shots, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Opens the notes' panel from the band, unless it is open already. */
    private fun notes() {
        if (visible("tree")) return
        compose.onNodeWithContentDescription("Notes").performClick()
        compose.waitUntil(3000) { visible("tree") }
    }

    /** A note picked from the notes' panel. */
    private fun open(name: String) {
        notes()
        compose.onNodeWithText(name).performClick()
        compose.waitUntil(3000) { !visible("tree") }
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
        // A heading takes one line, as on the desktop: no empty one under it,
        // and the caret at its end stays on it.
        val shown = layout(page)
        assertEquals(0, shown.getLineForOffset(text.indexOf("\n## ")))
        assertEquals(1, shown.getLineForOffset(text.indexOf("## ")))
        assertEquals(3, shown.getLineForOffset(text.indexOf("Some")))
    }

    @Test fun wearsTheDesktopTheme() {
        // As the desktop shares it: a copy of the Omarchy theme's colors.toml.
        note(".alibi-theme.toml", """
            mode = "dark"
            accent = "#7d82d9"
            background = "#060B1E"
            lighter_background = "#131a3a"
            foreground = "#ffcead"
            red = "#ED5B5A"
            green = "#92a593"
            yellow = "#E9BB4F"
        """.trimIndent())
        note("Styles.md", "# Chapter\n## Section\n### Deeper\nSome **bold** and `code`.\n- [ ] open\n- [x] done\nSee [[Home]].\n")
        compose.runOnUiThread { state.rescan() }
        assertEquals(androidx.compose.ui.graphics.Color(0xFF7D82D9), state.palette!!.accent)
        shot("08-theme-tree")
        open("Styles")
        shot("09-theme-note")
    }

    private fun theme() = note(".alibi-theme.toml", listOf(
        "mode = \"dark\"", "accent = \"#7d82d9\"", "background = \"#060B1E\"",
        "lighter_background = \"#131a3a\"", "foreground = \"#ffcead\"", "red = \"#ED5B5A\"",
        "green = \"#92a593\"", "yellow = \"#E9BB4F\"", "alibi_rounding = 0",
    ).joinToString("\n"))

    @Test fun theListLooksLikeTheDesktopSidebar() {
        theme()
        note("Projects/Plan.md", "plan")
        note("Projects/Ideas/Later.md", "later")
        note("Other.sync-conflict-20261210-201738-ABCD234.md", "theirs")
        compose.runOnUiThread { state.rescan() }
        notes()
        compose.onNodeWithText("Projects").performClick()
        open("Other")
        notes()
        shot("10-list")
        // Long-press: the desktop's menu.
        compose.onNodeWithText("Projects").performTouchInput { longClick() }
        compose.waitForIdle()
        shot("11-menu")
        compose.onNodeWithText("New folder").performClick()
        compose.waitForIdle()
        shot("12-name-folder")
        compose.onNodeWithText("Rename", useUnmergedTree = true).assertExists()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasText("New folder")).performTextReplacement("Archive")
        compose.onNodeWithText("Rename").performClick()
        compose.waitForIdle()
        assertTrue(File(vault, "Projects/Archive").isDirectory)
        compose.onNodeWithText("Archive").assertExists()
    }

    @Test fun theDrawersFootAndSettings() {
        theme()
        notes()
        // No title above the tree; the panel's buttons along its foot.
        compose.onNodeWithText("Alibi").assertDoesNotExist()
        compose.onNodeWithTag("drawer-footer").assertIsDisplayed()
        compose.onNodeWithContentDescription("New folder").assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").assertIsDisplayed()
        // Syncthing is asked how things stand: the sync button shows once it answers or doesn't.
        compose.waitUntil(8000) { state.sync.state != "off" }
        shot("23-drawer-foot")
        compose.onNodeWithContentDescription("New note").performClick()
        compose.waitUntil(3000) { !visible("tree") }
        assertTrue(state.editor!!.fresh)
        notes()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitUntil(3000) { visible("settings") }
        compose.onNodeWithTag("settings-sync-state").assertIsDisplayed()
        shot("24-settings")
        // The todo setting, kept.
        assertTrue(!state.settleTodos)
        compose.onNodeWithTag("settings-settle-todos").performClick()
        compose.waitForIdle()
        assertTrue(state.settleTodos)
        // A key Syncthing doesn't know: refused, and said so.
        compose.onNodeWithTag("settings-sync-key").performTextInput("not-a-key")
        compose.waitUntil(10000) { state.sync.state == "error" || state.sync.state == "unavailable" }
        assertEquals("not-a-key", state.syncKey)
        shot("25-settings-key")
        compose.onNodeWithText("Done").performClick()
        compose.waitUntil(3000) { !visible("settings") }
    }

    private fun key(name: String) {
        // The bar scrolls: a key past its edge is scrolled to first, as a thumb would.
        compose.onNodeWithContentDescription(name).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun visible(tag: String) =
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test fun theBandTabsAndPanels() {
        theme()
        val long = (1..12).joinToString("") { "## Part $it\n" + "A line of the part.\n".repeat(6) + "\n" }
        note("Long.md", long)
        compose.runOnUiThread { state.rescan() }
        open("Long")
        // The title heads the page; the band names the note.
        compose.onNodeWithTag("title").assertTextEquals("Long")
        compose.onNodeWithTag("front-tab").assertTextContains("Long", substring = true)
        shot("15-band")

        // The outline, from the band's right: a heading chosen is scrolled to.
        compose.onNodeWithContentDescription("Outline").performClick()
        compose.waitUntil(3000) { visible("outline") }
        shot("16-outline")
        compose.onNodeWithText("Part 9").performClick()
        compose.waitUntil(3000) { !visible("outline") }
        compose.waitForIdle()
        assertEquals(long.indexOf("## Part 9") + 3, state.editor!!.text.selection.start)
        // The heading is on screen, and the title scrolled away.
        compose.onNodeWithText("Part 9", substring = true).assertExists()
        compose.onNodeWithTag("title").assertIsNotDisplayed()
        screen("17-scrolled")

        // The notes, from the band's left: a note picked takes the tab in front.
        compose.onNodeWithContentDescription("Notes").performClick()
        compose.waitUntil(3000) { visible("tree") }
        shot("18-notes")
        compose.onNodeWithText("Home").performClick()
        compose.waitUntil(3000) { !visible("tree") }
        assertEquals(listOf(File(vault, "Home.md").path), state.tabs)

        // The open notes: a new one in a tab of its own, after the one in front.
        compose.onNodeWithTag("front-tab").performClick()
        compose.onNodeWithText("New note").performClick()
        compose.waitForIdle()
        assertEquals(2, state.tabs.size)
        val fresh = state.tabs[1]
        assertEquals(fresh, state.editor!!.note.file.path)
        keys("Shopping")
        compose.onNodeWithTag("front-tab").performClick()
        compose.waitUntil(3000) { visible("tab") }
        shot("19-tabs")
        // Back to Home: the new note keeps its tab and its words.
        compose.onAllNodesWithTag("tab")[0].performClick()
        compose.waitForIdle()
        assertEquals(File(vault, "Home.md").path, state.editor!!.note.file.path)
        assertEquals("Shopping", File(fresh).readText())
        // A tab closed in front gives way to its neighbour; the last closed leaves the list.
        compose.onNodeWithTag("front-tab").performClick()
        compose.onNodeWithContentDescription("Close Home").performClick()
        compose.waitForIdle()
        assertEquals(listOf(fresh), state.tabs)
        assertEquals(fresh, state.editor!!.note.file.path)
        compose.onNodeWithTag("front-tab").performClick()
        compose.onNodeWithContentDescription("Close " + File(fresh).nameWithoutExtension).performClick()
        // With no tab left, the page stays, and says so.
        compose.waitUntil(3000) { visible("no-note") }
        assertTrue(state.tabs.isEmpty())
        shot("19b-no-note")
    }

    private fun path(name: String) = File(vault, name).path

    /** A tab in the band's strip, not the one in front. */
    private fun stripTab(name: String) =
        compose.onNode(hasTestTag("strip-tab") and hasContentDescription(name))

    @Test fun tabsAsOnTheDesktop() {
        note("Long.md", "Some words.\n".repeat(80))
        compose.runOnUiThread { state.rescan() }
        open("Home")
        // From the notes' menu: another note in a tab of its own, after the one in front.
        notes()
        compose.onNodeWithText("Long").performTouchInput { longClick() }
        compose.onNodeWithText("Open in new tab").performClick()
        compose.waitUntil(3000) { !visible("tree") }
        notes()
        compose.onNodeWithText("Other").performTouchInput { longClick() }
        compose.onNodeWithText("Open in new tab").performClick()
        compose.waitUntil(3000) { !visible("tree") }
        assertEquals(listOf(path("Home.md"), path("Long.md"), path("Other.md")), state.tabs)

        // The strip along the band: a tap brings a tab to the front.
        stripTab("Home").performClick()
        compose.waitForIdle()
        assertEquals(path("Home.md"), state.editor!!.note.file.path)
        stripTab("Other").performClick()
        compose.waitForIdle()
        assertEquals(path("Other.md"), state.editor!!.note.file.path)
        stripTab("Long").performClick()
        compose.waitForIdle()
        assertEquals(path("Long.md"), state.editor!!.note.file.path)
        shot("20-strip")

        // A tab comes back scrolled as it was left.
        compose.onNodeWithTag("title").assertIsDisplayed()
        compose.onNodeWithTag("page").performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithTag("title").assertIsNotDisplayed()
        stripTab("Home").performClick()
        compose.waitForIdle()
        stripTab("Long").performClick()
        compose.waitForIdle()
        assertEquals(path("Long.md"), state.editor!!.note.file.path)
        compose.onNodeWithTag("title").assertIsNotDisplayed()

        // Held and dragged down a row, a tab takes the next one's place.
        compose.onNodeWithTag("front-tab").performClick()
        compose.waitUntil(3000) { visible("tab") }
        val row = compose.onAllNodesWithTag("tab")[0].fetchSemanticsNode().size.height.toFloat()
        compose.onAllNodesWithTag("tab")[0].performTouchInput {
            down(center)
            advanceEventTime(800)
            repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(0f, row * 1.1f / 10)) }
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf(path("Long.md"), path("Home.md"), path("Other.md")), state.tabs)
        shot("21-tabs-moved")

        // Closed, and back again in a tab of its own.
        compose.onNodeWithContentDescription("Close Other").performClick()
        compose.waitForIdle()
        assertEquals(listOf(path("Long.md"), path("Home.md")), state.tabs)
        compose.onNodeWithText("Reopen closed note").performClick()
        compose.waitForIdle()
        assertEquals(path("Other.md"), state.editor!!.note.file.path)
        assertTrue(path("Other.md") in state.tabs)
    }

    @Test fun theStripKeepsTheFrontTabInView() {
        val names = (1..9).map { "A rather long note name $it" }
        names.forEach { note("$it.md", "words\n") }
        compose.runOnUiThread { state.rescan() }
        open("Home")
        compose.runOnUiThread { names.forEach { state.open(File(vault, "$it.md"), newTab = true) } }
        compose.waitForIdle()
        assertEquals(10, state.tabs.size)
        // The last opened is in front, at the strip's far end, and in view.
        compose.onNodeWithTag("front-tab").assertIsDisplayed()
        // The first, far back at the other end: in view again once in front.
        compose.runOnUiThread { state.showTab(path("Home.md")) }
        compose.waitForIdle()
        compose.onNodeWithTag("front-tab").assertIsDisplayed().assertTextContains("Home", substring = true)
        shot("22-strip-many")
        // More tabs past the end, none before: a marker says so, and a tap on it turns the strip.
        compose.onNodeWithContentDescription("More tabs before").assertDoesNotExist()
        compose.onNodeWithContentDescription("More tabs after").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("More tabs before").assertIsDisplayed()
        shot("22b-strip-turned")
        // The + after the tabs starts a new note in a tab of its own.
        compose.onNodeWithContentDescription("New note in a tab").performClick()
        compose.waitForIdle()
        assertEquals(11, state.tabs.size)
        compose.onNodeWithTag("front-tab").assertIsDisplayed()
    }

    @Test fun edgeSwipesOpenThePanels() {
        open("Home")
        // Sideways in the middle of the page: nothing opens.
        page.performTouchInput { swipe(Offset(width * 0.3f, height * 0.3f), Offset(width * 0.8f, height * 0.3f)) }
        compose.waitForIdle()
        assertTrue(!visible("tree") && !visible("outline"))
        // From the left edge inwards: the notes.
        page.performTouchInput { swipe(Offset(2f, height * 0.3f), Offset(width * 0.6f, height * 0.3f)) }
        compose.waitUntil(3000) { visible("tree") }
        compose.onNodeWithText("Other").performClick()
        compose.waitUntil(3000) { !visible("tree") }
        // From the right edge inwards: the outline.
        page.performTouchInput { swipe(Offset(width - 2f, height * 0.3f), Offset(width * 0.4f, height * 0.3f)) }
        compose.waitUntil(3000) { visible("outline") }
        shot("22-edge-outline")
    }

    @Test fun writingPastTheBottom() {
        note("Long.md", "Some words.\n".repeat(40))
        compose.runOnUiThread { state.rescan() }
        open("Long")
        page.performClick()
        compose.runOnUiThread { state.editor!!.placeCaret(state.editor!!.text.text.length) }
        keys("\nmore\nand more\nthe end")
        // The caret's line is on screen above the keyboard, not under it.
        screen("20-bottom")
        val bar = compose.onNodeWithTag("keybar").fetchSemanticsNode().boundsInRoot
        val box = layout(page).getCursorRect(state.editor!!.text.selection.start)
        // Where the page starts, scrolled off the top or not (its bounds are clipped to the screen).
        val pageTop = page.fetchSemanticsNode().positionInRoot.y
        val inset = 16 * context.resources.displayMetrics.density
        assertTrue("caret at ${pageTop + inset + box.bottom}, bar at ${bar.top}", pageTop + inset + box.bottom <= bar.top)
    }

    @Test fun theBarOverTheKeyboard() {
        theme()
        open("Other")
        page.performClick()
        compose.runOnUiThread { state.editor!!.placeCaret(3) }
        // The bar comes with the keyboard.
        compose.waitUntil(5000) { compose.onAllNodesWithTag("keybar").fetchSemanticsNodes().isNotEmpty() }
        key("Heading")
        assertEquals("# Other text\n", text)
        key("Heading")
        assertEquals("## Other text\n", text)
        compose.runOnUiThread { state.editor!!.placeCaret(text.length) }
        keys("milk")
        key("Todo")
        assertEquals("## Other text\n- [ ] milk", text)
        keys("\nbread ")
        key("Bold")
        keys("fresh")
        assertEquals("## Other text\n- [ ] milk\n- [ ] bread **fresh**", text)
        key("Bold")
        keys(" now")
        assertEquals("## Other text\n- [ ] milk\n- [ ] bread **fresh** now", text)
        key("Move up")
        assertEquals("## Other text\n- [ ] bread **fresh** now\n- [ ] milk", text)
        // The desktop menu's line kinds: numbered (the box goes), and a code
        // block on and off again, the caret staying at the line's end.
        key("Numbered list")
        assertEquals("## Other text\n1. bread **fresh** now\n- [ ] milk", text)
        key("Code block")
        assertEquals("## Other text\n```\n1. bread **fresh** now\n```\n- [ ] milk", text)
        shot("13b-code-block")
        key("Code block")
        assertEquals("## Other text\n1. bread **fresh** now\n- [ ] milk", text)
        shot("13-keybar")
        screen("13-keybar-screen")
        key("Link to a note")
        // The keyboard goes down for choosing.
        page.assertIsNotFocused()
        screen("14-note-picker-screen")
        compose.onNodeWithTag("note-search").performTextInput("Hom")
        compose.waitForIdle()
        shot("14-note-picker")
        compose.onNodeWithText("Home").performClick()
        compose.waitForIdle()
        assertTrue(text, text.endsWith("now[[Home]]\n- [ ] milk"))
        // The keyboard stays down after, and the bar with it.
        page.assertIsNotFocused()
        compose.onNodeWithTag("keybar").assertDoesNotExist()
        page.performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithTag("keybar").fetchSemanticsNodes().isNotEmpty() }
        key("Hide the keyboard")
        page.assertIsNotFocused()
        compose.onNodeWithTag("keybar").assertDoesNotExist()
        saved("Other.md", text)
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
        // Ticked, it stays where it is, as on the desktop by default.
        assertEquals("- [x] one\n- [ ] two\n- [x] done\n", text)
        // Ticked while reading: no keyboard.
        page.assertIsNotFocused()
        shot("07-ticked")
        saved("Todos.md", text)
        // With the desktop's "Move ticked todos to the end of their list",
        // a ticked one goes to the bottom of its list.
        compose.runOnUiThread { state.changeSettleTodos(true) }
        tapAt(text.indexOf("- [ ] two") + 3)
        assertEquals("- [x] one\n- [x] done\n- [x] two\n", text)
        saved("Todos.md", text)
    }
}
