package io.github.monolithcloud.alibi.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.monolithcloud.alibi.vault.Vault
import android.text.format.DateFormat
import java.util.Date
import java.util.Locale

/** The vault as the desktop's sidebar shows it (src/VaultSidebar.qml), at a phone's touch size. */
@Composable
fun VaultScreen(state: AlibiState) {
    var renaming by remember { mutableStateOf<Vault.Entry?>(null) }
    var trashing by remember { mutableStateOf<Vault.Entry?>(null) }
    // A folder just made is named at once, as on the desktop.
    LaunchedEffect(state.naming) { state.naming?.let { renaming = it; state.naming = null } }

    var settings by remember { mutableStateOf(false) }
    WatchSync(state)

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Box(Modifier.weight(1f)) {
        if (state.rows.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (state.vault.root.isDirectory) "No notes yet. Tap the new-note button to start one."
                    else "The vault folder ${state.vault.root.path} doesn't exist.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        LazyColumn(Modifier.fillMaxSize().testTag("tree"), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)) {
            items(state.rows, key = { it.file.path }) { entry ->
                EntryRow(
                    entry,
                    open = entry.file.path == state.current,
                    onOpen = { if (entry.folder) state.toggle(entry) else state.open(entry.file) },
                    onNewNote = { state.newNote(entry.file) },
                    onOpenInNewTab = { state.open(entry.file, newTab = true) },
                    onNewFolder = { state.newFolder(entry.file) },
                    onRename = { renaming = entry },
                    onTrash = { trashing = entry },
                )
            }
        }
        // Rows scrolling off the bottom fade out above the footer, as the desktop's do.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(24.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.surface))),
        )
        }
        // The panel's own buttons along its foot, as the desktop's (src/VaultSidebar.qml).
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp).testTag("drawer-footer"),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        ) {
            IconButton("note-new", "New note") { state.newNote() }
            IconButton("folder-new", "New folder") { state.newFolder() }
            IconButton("settings", "Settings") { settings = true }
            SyncButton(state) { settings = true }
        }
    }

    if (settings) SettingsDialog(state, onClose = { settings = false })

    renaming?.let { entry -> RenameDialog(entry, state, onClose = { renaming = null }) }
    trashing?.let { entry ->
        val name = if (entry.folder) entry.name else entry.file.nameWithoutExtension
        FolioDialog(
            "Move to trash", onDismiss = { trashing = null }, destructive = true,
            buttons = {
                PlainButton("Cancel") { trashing = null }
                PlainButton("Move to trash", destructive = true) { state.trash(entry); trashing = null }
            },
        ) {
            Text(
                if (entry.folder) "Move the folder $name and everything in it to the vault's trash? It stays in .alibi/trash on this phone until you delete it there."
                else "Move $name to the vault's trash? It stays in .alibi/trash on this phone until you delete it there.",
                color = MaterialTheme.colorScheme.onSurface, fontSize = LocalType.current.body,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: Vault.Entry,
    open: Boolean,
    onOpen: () -> Unit,
    onNewNote: () -> Unit,
    onNewFolder: () -> Unit,
    onOpenInNewTab: () -> Unit,
    onRename: () -> Unit,
    onTrash: () -> Unit,
) {
    val chrome = LocalChrome.current
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val conflict = entry.conflictOf != null
    Box(Modifier.padding(horizontal = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().height(52.dp)
                .clip(RoundedCornerShape(chrome.rowRadius.dp))
                .background(if (open || menu) colors.primary.copy(alpha = 0.18f) else Color.Transparent)
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                .padding(start = (14 + entry.depth * 16).dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // A folder opens and closes on its arrow; notes keep the space, so names line up.
            Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
                if (entry.folder) Glyph(if (entry.expanded) "down" else "forward", colors.onSurfaceVariant, size = 14.dp)
            }
            if (conflict) Glyph("warning", chrome.warning, size = 16.dp)
            Text(
                when {
                    conflict -> "Other version, " + shortWhen(entry.file.lastModified())
                    entry.folder -> entry.name
                    else -> entry.file.nameWithoutExtension
                },
                Modifier.weight(1f),
                color = when {
                    conflict -> chrome.warning
                    open -> colors.primary
                    else -> colors.onSurface
                },
                // A conflict copy is the quieter row under its note.
                fontSize = if (conflict) LocalType.current.body else LocalType.current.row,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (entry.conflicts > 0) {
                Glyph("warning", chrome.warning, size = 15.dp)
                Text("${entry.conflicts}", color = chrome.warning, fontSize = LocalType.current.small)
            }
        }
        FolioMenu(expanded = menu, onDismiss = { menu = false }) {
            if (entry.folder) {
                FolioMenuItem("New note") { menu = false; onNewNote() }
                FolioMenuItem("New folder") { menu = false; onNewFolder() }
                Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(lineColor()))
            } else {
                FolioMenuItem("Open in new tab") { menu = false; onOpenInNewTab() }
                Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(lineColor()))
            }
            FolioMenuItem("Rename") { menu = false; onRename() }
            FolioMenuItem("Move to trash", destructive = true) { menu = false; onTrash() }
        }
    }
}

@Composable
private fun RenameDialog(entry: Vault.Entry, state: AlibiState, onClose: () -> Unit) {
    val start = if (entry.folder) entry.name else entry.file.nameWithoutExtension
    var name by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val done = { if (state.rename(entry, name.text)) onClose() }
    FolioDialog(
        if (entry.folder) "Rename folder" else "Rename note", onDismiss = onClose,
        buttons = {
            PlainButton("Cancel", onClick = onClose)
            PlainButton("Rename", primary = true, onClick = done)
        },
    ) {
        OutlinedTextField(
            name, { name = it },
            Modifier.fillMaxWidth().focusRequester(focus),
            singleLine = true,
            shape = RoundedCornerShape(LocalChrome.current.rowRadius.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = lineColor(),
                focusedBorderColor = MaterialTheme.colorScheme.primary,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { done() }),
        )
    }
}

/** "17 Dec 20:02", in the phone's own order and clock: short enough for a row. */
private fun shortWhen(millis: Long): String {
    val locale = Locale.getDefault()
    fun format(skeleton: String) =
        java.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(Date(millis))
    return format("dMMM") + " " + format("jmm")
}
