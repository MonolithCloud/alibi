package io.github.monolithcloud.alibi.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.monolithcloud.alibi.editing.Editing
import io.github.monolithcloud.alibi.editing.Format
import io.github.monolithcloud.alibi.editing.Markup

/**
 * The bar over the keyboard: what the desktop does with keys (Ctrl+B and I,
 * Ctrl+Alt+1–6, Ctrl+Enter, Alt+arrows, Ctrl+K) and its right-click menu
 * (lists, quote, code block, lit when the caret's line is one), a tap away.
 * It acts on the selection, or the word or line at the caret, as there.
 */
@Composable
fun KeyBar(editor: AlibiState.Editor, onLink: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    // What the caret's line is, lit on its key as the desktop's menu ticks it.
    val words = editor.text.text
    val caret = editor.text.selection.start
    val lineIndex = remember(words, caret) { words.substring(0, caret.coerceIn(0, words.length)).count { it == '\n' } }
    val lines = remember(words) { words.split('\n') }
    val kind = remember(lines, lineIndex) { Editing.lineKind(lines.getOrElse(lineIndex) { "" }) }
    val inFence = remember(lines, lineIndex) { Editing.fenceAround(lines, lineIndex) != null }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).testTag("keybar")) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(lineColor()))
        Row(
            Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Key("Heading", letter = "H") { editor.format(Format::cycleHeading) }
            Key("Bold", letter = "B", weight = FontWeight.Bold) { editor.format { Format.toggleWrap(it, "**") } }
            Key("Italic", letter = "I", style = FontStyle.Italic) { editor.format { Format.toggleWrap(it, "*") } }
            Key("Strikethrough", letter = "S", decoration = TextDecoration.LineThrough) { editor.format { Format.toggleWrap(it, "~~") } }
            Gap()
            Key("Bullet list", glyph = "bullets", lit = kind.list == "bullet") { editor.format { Format.turnLines(it, "bullet") } }
            Key("Numbered list", glyph = "numbers", lit = kind.list == "numbered") { editor.format { Format.turnLines(it, "numbered") } }
            Key("Todo", glyph = "todo", lit = kind.list == "todo") { editor.format { Format.toggleTodo(it, editor.settleTodos) } }
            Key("Quote", glyph = "quote", lit = kind.quote) { editor.format { Format.turnLines(it, "quote") } }
            Key("Code block", glyph = "code", lit = inFence) { editor.format(Format::toggleCodeBlock) }
            Gap()
            Key("Link to a note", glyph = "wiki-link", onClick = onLink)
            Key("Web link", glyph = "web-link") { editor.format { Format.webLink(it, clipboardUrl(context)) } }
            Gap()
            Key("Move up", glyph = "up") { editor.format { Format.moveLines(it, -1) } }
            Key("Move down", glyph = "down") { editor.format { Format.moveLines(it, 1) } }
            Gap()
            Key("Hide the keyboard", glyph = "keyboard-down") { focus.clearFocus() }
        }
    }
}

@Composable
private fun Key(
    description: String,
    glyph: String? = null,
    letter: String? = null,
    weight: FontWeight = FontWeight.Normal,
    style: FontStyle = FontStyle.Normal,
    decoration: TextDecoration? = null,
    lit: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(44.dp).padding(2.dp)
            .clip(RoundedCornerShape(LocalChrome.current.rowRadius.dp))
            .background(if (lit) colors.primary.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (glyph != null) Glyph(glyph, if (lit) colors.primary else colors.onSurfaceVariant, size = 22.dp)
        if (letter != null) Text(
            letter, color = colors.onSurfaceVariant, fontWeight = weight, fontStyle = style,
            textDecoration = decoration, fontSize = LocalType.current.bandTitle,
            fontFamily = LocalType.current.editor,
        )
    }
}

/** A faint upright line between groups of keys. */
@Composable
private fun Gap() = Box(Modifier.padding(horizontal = 6.dp).width(1.dp).height(24.dp).background(lineColor()))

/** A web address on the clipboard, for a link's destination, as the desktop's Ctrl+K takes it. */
private fun clipboardUrl(context: Context): String? {
    val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip ?: return null
    val text = clip.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim() ?: return null
    return text.takeIf { ' ' !in it && '\n' !in it && Markup.isWebAddress(it) }
}
