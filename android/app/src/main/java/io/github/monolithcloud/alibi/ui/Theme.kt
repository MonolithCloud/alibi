package io.github.monolithcloud.alibi.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * The desktop's Omarchy theme when it shares one in the vault; otherwise the
 * phone's own colours (from its wallpaper), dark or light as the phone is.
 */
@Composable
fun AlibiTheme(palette: Palette? = null, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        palette != null -> palette.colorScheme()
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    val chrome = Chrome(
        rounding = palette?.rounding ?: 8,
        // Without the desktop's theme: a yellow that reads on the page, dark or light.
        warning = palette?.yellow ?: if (dark) Color(0xFFE0AF68) else Color(0xFF8A5A00),
    )
    val type = remember(context) { AlibiType(context.assets) }
    CompositionLocalProvider(LocalChrome provides chrome, LocalType provides type) {
        MaterialTheme(colorScheme = colors, typography = type.typography(), content = content)
    }
}

/** What the desktop's chrome takes from Omarchy beyond colours: Hyprland's rounding, and the warning yellow. */
data class Chrome(val rounding: Int, val warning: Color) {
    /** Corners as the desktop rounds rows (at most 4) and dialogs (at most 6). */
    val rowRadius get() = minOf(4, rounding)
    val dialogRadius get() = minOf(6, rounding)
}

val LocalChrome = staticCompositionLocalOf { Chrome(8, Color(0xFFE0AF68)) }
