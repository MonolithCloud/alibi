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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.LineHeightStyle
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
    val type = LocalType.current
    val style = remember(colors, type) {
        MarkdownStyle(colors.surface, colors.onSurface, colors.primary, colors.error, colors.tertiary, colors.surfaceVariant, type.headingLineHeight)
    }
    val caret = editor.text.selection.start
    val keys = state.linkKeys
    val transformation = remember(style, caret, keys) {
        VisualTransformation { page -> style.transform(page.text, caret, { state.vault.hasLinkTarget(it, keys) }) }
    }
    var focused by remember { mutableStateOf(false) }
    // Ticking a todo or following a link while reading leaves the keyboard down.
    val focusManager = LocalFocusManager.current
    LaunchedEffect(editor.dropKeyboard) { if (editor.dropKeyboard > 0) focusManager.clearFocus() }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextField(
                editor.title, { editor.title = it },
                Modifier.weight(1f).testTag("title").onFocusChanged { if (!it.isFocused) editor.commitTitle() },
                textStyle = type.noteTitle.copy(color = colors.onSurface),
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
        Box(Modifier.fillMaxWidth().height(1.dp).background(lineColor()))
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
                        ) {
                            editor.typingBeforeTap = focused
                            editor.tappedAt = SystemClock.uptimeMillis()
                        }
                    }
                },
            textStyle = type.page.copy(
                color = colors.onSurface,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            ),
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
        IconButton("panel-right", "Outline", lit = open) { open = true }
        FolioMenu(expanded = open, onDismiss = { open = false }) {
            val headings = editor.headings()
            if (headings.isEmpty()) FolioMenuItem("No headings", enabled = false) { open = false }
            headings.forEach { heading ->
                DropdownMenuItem(
                    text = {
                        Text(
                            heading.title,
                            Modifier.padding(start = ((heading.level - 1) * 12).dp),
                            color = MaterialTheme.colorScheme.onSurface,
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
