package io.github.monolithcloud.alibi.ui

import android.content.res.AssetManager
import androidx.compose.material3.Typography
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * The desktop's typography on the phone: the page in IBM Plex Mono (the
 * desktop's editor font) with 140 % lines, headings at 120 %; everything
 * around it in JetBrains Mono (the Omarchy font, without the Nerd Font
 * icons). Sizes run a little larger than Android's defaults, since a phone
 * is read closer up but with smaller letters, and all follow one [scale].
 */
class AlibiType(assets: AssetManager, val scale: Float = 1f) {
    val ui = FontFamily(
        Font("jetbrains-mono/JetBrainsMono-Regular.ttf", assets, FontWeight.Normal),
        Font("jetbrains-mono/JetBrainsMono-Bold.ttf", assets, FontWeight.Bold),
    )
    val editor = FontFamily(
        Font("IBMPlexMono-Regular.ttf", assets, FontWeight.Normal),
        Font("IBMPlexMono-Italic.ttf", assets, FontWeight.Normal, FontStyle.Italic),
        Font("IBMPlexMono-Bold.ttf", assets, FontWeight.Bold),
        Font("IBMPlexMono-BoldItalic.ttf", assets, FontWeight.Bold, FontStyle.Italic),
    )

    private fun size(sp: Float): TextUnit = (sp * scale).sp

    /** The page's text: the desktop writes at 20 px; 18 sp reads alike in the hand. */
    val pageSize = size(18f)
    /**
     * IBM Plex Mono's own line (ascent and descent) in its letters' size: the
     * desktop's line heights are proportions of that, not of the size.
     */
    private val plexLine = 1.3f
    /** A paragraph's line, as the desktop's Typora-like 140 %. */
    val pageLineHeight = 1.4f * plexLine
    /** A heading's line, as the desktop's 120 %: its larger letters fill more of it already. */
    val headingLineHeight = 1.2f * plexLine
    val page get() = TextStyle(fontFamily = editor, fontSize = pageSize, lineHeight = (pageLineHeight).em)
    /** The note's name above its text, as the desktop's: the editor font, bold, half as large again. */
    val noteTitle get() = TextStyle(fontFamily = editor, fontWeight = FontWeight.Bold, fontSize = size(18f * 1.5f))

    val bandTitle = size(19f)
    val row = size(17f)
    val body = size(16f)
    val button = size(16f)
    val small = size(13f)
    val label = size(12f)

    /** Material's own styles (menus, dialogs, text fields) in the window font, a step larger. */
    fun typography(): Typography {
        val base = Typography()
        fun TextStyle.ours(grow: Float = 1f) = copy(fontFamily = ui, fontSize = (fontSize.value * grow * scale).sp)
        return Typography(
            displayLarge = base.displayLarge.ours(), displayMedium = base.displayMedium.ours(),
            displaySmall = base.displaySmall.ours(), headlineLarge = base.headlineLarge.ours(),
            headlineMedium = base.headlineMedium.ours(), headlineSmall = base.headlineSmall.ours(),
            titleLarge = base.titleLarge.ours(1.05f), titleMedium = base.titleMedium.ours(1.08f),
            titleSmall = base.titleSmall.ours(1.08f), bodyLarge = base.bodyLarge.ours(1.06f),
            bodyMedium = base.bodyMedium.ours(1.1f), bodySmall = base.bodySmall.ours(1.1f),
            labelLarge = base.labelLarge.ours(1.1f), labelMedium = base.labelMedium.ours(1.1f),
            labelSmall = base.labelSmall.ours(1.1f),
        )
    }
}

val LocalType = staticCompositionLocalOf<AlibiType> { error("AlibiTheme provides the type") }
