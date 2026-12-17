package io.github.monolithcloud.alibi.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.TextUnit
import io.github.monolithcloud.alibi.editing.Editing
import io.github.monolithcloud.alibi.editing.MarkdownStyle
import io.github.monolithcloud.alibi.editing.Outline
import io.github.monolithcloud.alibi.vault.NoteFile
import io.github.monolithcloud.alibi.vault.Vault
import kotlinx.coroutines.delay

@Composable
fun AlibiApp(state: AlibiState) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); state.message = null }
    }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val editor = state.editor
            when {
                !state.hasAccess -> AccessScreen()
                editor != null -> EditorScreen(state, editor)
                else -> VaultScreen(state)
            }
        }
    }
}

/** Alibi reads the Syncthing folder as plain files, which needs "All files access". */
@Composable
private fun AccessScreen() {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Alibi", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.padding(12.dp))
        Text(
            "Alibi edits your notes where Syncthing keeps them. Allow it to manage all files, then come back.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.padding(12.dp))
        Button(onClick = {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}"),
                ),
            )
        }) { Text("Allow access") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultScreen(state: AlibiState) {
    var renaming by remember { mutableStateOf<Vault.Entry?>(null) }
    var trashing by remember { mutableStateOf<Vault.Entry?>(null) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Alibi") }) },
        floatingActionButton = {
            FloatingActionButton(onClick = { state.newNote() }) { Text("+", style = MaterialTheme.typography.headlineSmall) }
        },
    ) { padding ->
        if (state.rows.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (state.vault.root.isDirectory) "No notes yet." else "No vault at ${state.vault.root.path}.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            items(state.rows, key = { it.file.path }) { entry ->
                EntryRow(
                    entry,
                    onOpen = { if (entry.folder) state.toggle(entry) else state.open(entry.file) },
                    onNewNote = { state.newNote(entry.file) },
                    onRename = { renaming = entry },
                    onTrash = { trashing = entry },
                )
            }
        }
    }

    renaming?.let { entry ->
        RenameDialog(entry, onDone = { name -> if (state.rename(entry, name)) renaming = null }, onCancel = { renaming = null })
    }
    trashing?.let { entry ->
        AlertDialog(
            onDismissRequest = { trashing = null },
            title = { Text("Move ${entry.name} to the trash?") },
            text = { Text("Alibi keeps it in .alibi/trash on this phone. Other devices remove it too.") },
            confirmButton = {
                TextButton(onClick = { state.trash(entry); trashing = null }) {
                    Text("Move to trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { trashing = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: Vault.Entry,
    onOpen: () -> Unit,
    onNewNote: () -> Unit,
    onRename: () -> Unit,
    onTrash: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val conflict = entry.conflictOf != null
    Box {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                .padding(start = (16 + entry.depth * 20).dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    entry.folder && entry.expanded -> "▾"
                    entry.folder -> "▸"
                    conflict -> "!"
                    else -> ""
                },
                Modifier.width(20.dp),
                color = if (conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
            )
            Text(
                if (conflict) "Conflict copy · " + conflictWhen(entry.name)
                else if (entry.folder) entry.name else entry.file.nameWithoutExtension,
                Modifier.weight(1f),
                color = if (conflict) MaterialTheme.colorScheme.error else Color.Unspecified,
                fontWeight = if (entry.folder) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.conflicts > 0) {
                Text("${entry.conflicts}", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (entry.folder) DropdownMenuItem(text = { Text("New note here") }, onClick = { menu = false; onNewNote() })
            DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
            DropdownMenuItem(text = { Text("Move to trash") }, onClick = { menu = false; onTrash() })
        }
    }
}

/** "2026-12-10 20:17" from a conflict copy's name. */
private fun conflictWhen(name: String): String {
    val m = Regex("""sync-conflict-(\d{4})(\d\d)(\d\d)-(\d\d)(\d\d)""").find(name) ?: return name
    val (y, mo, d, h, mi) = m.destructured
    return "$y-$mo-$d $h:$mi"
}

@Composable
private fun RenameDialog(entry: Vault.Entry, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(if (entry.folder) entry.name else entry.file.nameWithoutExtension) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Rename") },
        text = {
            OutlinedTextField(
                name, { name = it }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onDone(name) }),
            )
        },
        confirmButton = { TextButton(onClick = { onDone(name) }) { Text("Rename") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun EditorScreen(state: AlibiState, editor: AlibiState.Editor) {
    BackHandler {
        editor.commitTitle()
        if (!state.back()) state.close()
    }
    // Auto-save a moment after typing stops.
    LaunchedEffect(editor, editor.text.text) {
        delay(800)
        editor.save()
    }
    val bare = TextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
    )
    val colors = MaterialTheme.colorScheme
    val style = remember(colors) {
        MarkdownStyle(colors.surface, colors.onSurface, colors.primary, colors.error, colors.tertiary, colors.surfaceVariant)
    }
    val caret = editor.text.selection.start
    val keys = state.linkKeys
    val transformation = remember(style, caret, keys) {
        VisualTransformation { page -> style.transform(page.text, caret, { state.vault.hasLinkTarget(it, keys) }) }
    }
    var focused by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextField(
                editor.title, { editor.title = it },
                Modifier.weight(1f).testTag("title").onFocusChanged { if (!it.isFocused) editor.commitTitle() },
                textStyle = MaterialTheme.typography.headlineSmall,
                singleLine = true,
                colors = bare,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { editor.commitTitle() }),
            )
            OutlineButton(editor)
        }
        editor.conflictOf?.let { original ->
            Notice(
                "A conflict copy of $original, from another device's edit at the same time.",
                listOfNotNull(
                    editor.original()?.let { file -> "Open $original" to { state.open(file) } },
                ),
            )
        }
        when (editor.problem) {
            is NoteFile.Disk.Changed -> Notice(
                "This note changed on another device. Reload discards your changes here (Alibi keeps a backup).",
                listOf("Keep mine" to editor::keepMine, "Reload" to editor::reload),
            )
            NoteFile.Disk.Removed -> Notice(
                "This note was removed on another device.",
                listOf("Close" to { state.close(save = false) }, "Save again" to editor::keepMine),
            )
            else -> {}
        }
        HorizontalDivider()
        TextField(
            editor.text, editor::edit,
            Modifier.fillMaxWidth().weight(1f).testTag("page")
                .onFocusChanged { focused = it.isFocused }
                .pointerInput(editor) {
                    // Watches taps without taking them, so the field still places the caret.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
                        if (up.uptimeMillis - down.uptimeMillis < 400 &&
                            (up.position - down.position).getDistance() < viewConfiguration.touchSlop
                        ) editor.tappedAt = SystemClock.uptimeMillis()
                    }
                },
            textStyle = MaterialTheme.typography.bodyLarge.copy(lineHeight = TextUnit.Unspecified),
            colors = bare,
            visualTransformation = transformation,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        if (focused) LinkPicker(state, editor)
    }
}

/** The note's headings; one tapped puts the caret there. */
@Composable
private fun OutlineButton(editor: AlibiState.Editor) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("≡", style = MaterialTheme.typography.headlineSmall) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val headings = editor.headings()
            if (headings.isEmpty()) DropdownMenuItem(text = { Text("No headings") }, onClick = { open = false }, enabled = false)
            headings.forEach { heading ->
                DropdownMenuItem(
                    text = {
                        Text(
                            heading.title,
                            Modifier.padding(start = ((heading.level - 1) * 12).dp),
                            fontWeight = if (heading.level <= 2) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = { open = false; editor.placeCaret(heading.textStart) },
                )
            }
        }
    }
}

/** While a [[link]] is typed: notes by name, or after "#" the headings of the note named. */
@Composable
private fun LinkPicker(state: AlibiState, editor: AlibiState.Editor) {
    val typed = Editing.wikiLinkTyped(editor.text.text, editor.text.selection.start) ?: return
    data class Choice(val label: String, val detail: String, val insert: String)
    val choices = if (typed.heading == null) {
        Editing.rankByName(state.linkTargets, typed.name, 30) { it.name }.map { Choice(it.name, it.folder, it.insert) }
    } else {
        val note = if (typed.name.isBlank()) editor.note.file else state.vault.resolveLink(typed.name, editor.note.file)
        val headings = when (note) {
            null -> emptyList()
            editor.note.file -> editor.headings()
            else -> remember(note) { runCatching { Outline.headings(note.readText()) }.getOrDefault(emptyList()) }
        }
        Editing.rankByName(headings, typed.heading, 30) { it.title }.map { Choice(it.title, "#".repeat(it.level), it.title) }
    }
    if (choices.isEmpty()) return
    HorizontalDivider()
    LazyRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
        items(choices) { choice ->
            TextButton(onClick = { editor.chooseLink(choice.insert, forHeading = typed.heading != null) }) {
                Text(choice.label, maxLines = 1)
                if (choice.detail.isNotEmpty()) {
                    Text(
                        "  " + choice.detail,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun Notice(text: String, actions: List<Pair<String, () -> Unit>>) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                actions.forEach { (label, action) -> TextButton(onClick = action) { Text(label) } }
            }
        }
    }
}
