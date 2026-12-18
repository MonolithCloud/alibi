package io.github.monolithcloud.alibi.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// The desktop's chrome (Folio's pieces, as src/IconButton.qml, PlainButton.qml
// and the dialogs in VaultSidebar.qml draw them), at a phone's touch sizes.

/** Faint lines between parts: the text colour at 12 %. */
@Composable
fun lineColor() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)

/** The band across the top: what this is, and a few glyph buttons. A faint line under it. */
@Composable
fun Band(title: @Composable RowScope.() -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Column {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            title()
            actions()
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(lineColor()))
    }
}

@Composable
fun BandTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier,
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = LocalType.current.bandTitle, fontWeight = FontWeight.Bold,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** A glyph to tap, lit with the accent wash while [lit]; [tint] colours the glyph alone. */
@Composable
fun IconButton(glyph: String, description: String, lit: Boolean = false, tint: Color? = null, onClick: () -> Unit) {
    val chrome = LocalChrome.current
    val accent = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(44.dp).padding(4.dp)
            .clip(RoundedCornerShape(chrome.rowRadius.dp))
            .background(if (lit) accent.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Glyph(glyph, tint ?: if (lit) accent else MaterialTheme.colorScheme.onSurfaceVariant, size = 20.dp)
    }
}

/** A section's label: small, spaced capitals in the quieter text colour. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), modifier,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = LocalType.current.label, letterSpacing = 1.3.sp,
    )
}

/** A dialog as the desktop draws one: the page colour, a 1 px accent edge (red when it destroys), on a dark scrim. */
@Composable
fun FolioDialog(
    title: String,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    buttons: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val chrome = LocalChrome.current
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = true)) {
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(chrome.dialogRadius.dp))
                .background(colors.surface)
                .border(1.dp, if (destructive) colors.error else colors.primary, RoundedCornerShape(chrome.dialogRadius.dp))
                .padding(24.dp),
        ) {
            Text(title, color = colors.onSurface, fontSize = LocalType.current.bandTitle, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            content()
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), content = buttons)
        }
    }
}

/** A plain button: text on a faint edge, or the accent (red when it destroys) for the main one. */
@Composable
fun PlainButton(text: String, primary: Boolean = false, destructive: Boolean = false, onClick: () -> Unit) {
    val chrome = LocalChrome.current
    val colors = MaterialTheme.colorScheme
    val edge = when {
        destructive -> colors.error
        primary -> colors.primary
        else -> colors.onSurface.copy(alpha = 0.16f)
    }
    Box(
        Modifier.height(40.dp)
            .clip(RoundedCornerShape(chrome.rowRadius.dp))
            .border(BorderStroke(1.dp, edge), RoundedCornerShape(chrome.rowRadius.dp))
            .background(if (primary || destructive) edge.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (destructive) colors.error else colors.onSurface, fontSize = LocalType.current.button)
    }
}

/** A menu as the desktop's: the page colour with a faint edge. */
@Composable
fun FolioMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val chrome = LocalChrome.current
    DropdownMenu(
        expanded = expanded, onDismissRequest = onDismiss,
        shape = RoundedCornerShape(chrome.dialogRadius.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
        tonalElevation = 0.dp, shadowElevation = 8.dp,
        content = content,
    )
}

@Composable
fun FolioMenuItem(text: String, destructive: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(
                text, fontSize = LocalType.current.button,
                color = when {
                    !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                    destructive -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
        },
        onClick = onClick, enabled = enabled,
    )
}
