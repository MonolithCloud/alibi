package io.github.monolithcloud.alibi.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteTest {
    private val omarchy = """
        mode = "dark"
        accent = "#7d82d9"
        background = "#060B1E"
        lighter_background = "#131a3a"
        foreground = "#ffcead"
        red = "#ED5B5A"
        green = '#92a593'
        # comment = "#000000"
    """.trimIndent()

    @Test fun readsTheThemesColours() {
        val p = Palette.parse(omarchy)!!
        assertFalse(p.light)
        assertEquals(Color(0xFF7D82D9), p.accent)
        assertEquals(Color(0xFF060B1E), p.background)
        assertEquals(Color(0xFF131A3A), p.lighterBackground)
        assertEquals(Color(0xFFED5B5A), p.h1)
        assertEquals(Color(0xFF92A593), p.h2)
        assertEquals(Color.Black, p.onAccent)
        assertEquals(p.accent, p.colorScheme().primary)
        assertEquals(p.h1, p.colorScheme().error)
    }

    @Test fun fallsBackAsTheDesktopDoes() {
        val p = Palette.parse("background = \"#101010\"\nlighter_background = \"#101010\"\ncolor1 = \"#aa0000\"\nmode = 'light'")!!
        assertTrue(p.light)
        assertEquals(Color(0xFFAA0000), p.h1)
        // A lighter background the same as the page is mixed toward the text instead.
        assertTrue(p.lighterBackground != p.background)
        assertNull(Palette.parse("nothing here"))
    }
}
