package io.github.monolithcloud.alibi.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import java.io.File

/**
 * The desktop's Omarchy palette, as the desktop Alibi shares it in the vault
 * (.alibi-theme.toml, a copy of the theme's colors.toml), read the way the
 * desktop's Theme (src/theme.cpp) and Backend read it.
 */
data class Palette(val colors: Map<String, Color>, val light: Boolean, val rounding: Int = 0) {
    private fun color(key: String) = colors[key] ?: fallback.getValue(key)

    val background get() = color("background")
    val foreground get() = color("foreground")
    val accent get() = color("accent")
    /** The theme's lighter background, or a shade toward the text when it names none (or the page itself). */
    val lighterBackground: Color get() {
        val lighter = colors["lighter_background"]
        return if (lighter != null && kotlin.math.abs(lighter.luminance() - background.luminance()) > 0.004f) lighter
        else lerp(background, foreground, 0.08f)
    }
    /** Chapters and sections: the theme's red and green (or color1 and color2). */
    val h1 get() = colors["red"] ?: colors["color1"] ?: fallback.getValue("red")
    val h2 get() = colors["green"] ?: colors["color2"] ?: fallback.getValue("green")
    /** Warnings (conflict copies), as the desktop marks them. */
    val yellow get() = colors["yellow"] ?: colors["color3"] ?: Color(0xFFE0AF68)

    /** Black or white, whichever reads on the accent. */
    val onAccent get() = if (accent.luminance() > 0.179f) Color.Black else Color.White
    /** Labels and other quieter text, as the desktop mixes them. */
    val secondary get() = lerp(background, foreground, 0.68f)

    /** Material's roles in the theme's colours, so every screen wears them. */
    fun colorScheme(): ColorScheme {
        val base = if (light) lightColorScheme() else darkColorScheme()
        val bg = background
        val fg = foreground
        val raised = lighterBackground
        return base.copy(
            primary = accent, onPrimary = onAccent,
            primaryContainer = lerp(bg, accent, 0.25f), onPrimaryContainer = fg,
            inversePrimary = accent,
            secondary = secondary, onSecondary = bg,
            secondaryContainer = lerp(bg, accent, 0.18f), onSecondaryContainer = fg,
            tertiary = h2, onTertiary = bg,
            tertiaryContainer = lerp(bg, h2, 0.25f), onTertiaryContainer = fg,
            error = h1, onError = bg,
            errorContainer = lerp(bg, h1, 0.22f), onErrorContainer = fg,
            background = bg, onBackground = fg,
            surface = bg, onSurface = fg,
            surfaceVariant = raised, onSurfaceVariant = secondary,
            surfaceTint = accent,
            surfaceBright = raised, surfaceDim = bg,
            surfaceContainerLowest = bg,
            surfaceContainerLow = lerp(bg, raised, 0.5f),
            surfaceContainer = raised,
            surfaceContainerHigh = raised,
            surfaceContainerHighest = lerp(raised, fg, 0.06f),
            inverseSurface = fg, inverseOnSurface = bg,
            outline = lerp(bg, fg, 0.38f),
            outlineVariant = lerp(bg, fg, 0.12f),
            scrim = Color.Black,
        )
    }

    companion object {
        const val FILE_NAME = ".alibi-theme.toml"

        // As the desktop's when Omarchy isn't there.
        private val fallback = mapOf(
            "accent" to Color(0xFFFFD60A), "background" to Color(0xFF16161A),
            "foreground" to Color(0xFFC8C8D0), "red" to Color(0xFFF7768E), "green" to Color(0xFF9ECE6A),
        )
        private val colorLine = Regex("""^\s*([a-z0-9_]+)\s*=\s*["'](#[0-9a-fA-F]{6})["']""", RegexOption.MULTILINE)
        private val roundingLine = Regex("""^\s*alibi_rounding\s*=\s*(\d+)""", RegexOption.MULTILINE)
        private val modeLine = Regex("""^\s*mode\s*=\s*["']light["']""", RegexOption.MULTILINE)

        fun parse(text: String): Palette? {
            val colors = colorLine.findAll(text).associate { m ->
                m.groupValues[1] to Color(0xFF000000 or m.groupValues[2].substring(1).toLong(16))
            }
            if (colors.isEmpty()) return null
            val rounding = roundingLine.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            return Palette(colors, modeLine.containsMatchIn(text), rounding)
        }

        /** The palette shared in [vault], or null when the desktop hasn't shared one. */
        fun of(vault: File): Palette? = try {
            File(vault, FILE_NAME).takeIf { it.isFile }?.readText()?.let(::parse)
        } catch (_: Exception) { null }
    }
}
