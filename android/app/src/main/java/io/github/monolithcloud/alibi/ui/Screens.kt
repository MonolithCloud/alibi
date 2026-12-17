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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.isImeVisible
import io.github.monolithcloud.alibi.editing.Format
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
        // The keyboard's inset already counts the navigation bar the Scaffold pads for.
        Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) {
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

/** While a [[link]] is typed: notes by name, or after "#" the headings of the note named. */
@Composable
internal fun LinkPicker(state: AlibiState, editor: AlibiState.Editor): Boolean {
    val typed = Editing.wikiLinkTyped(editor.text.text, editor.text.selection.start) ?: return false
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
    if (choices.isEmpty()) return false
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
    return true
}

@Composable
internal fun Notice(text: String, actions: List<Pair<String, () -> Unit>>) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                actions.forEach { (label, action) -> TextButton(onClick = action) { Text(label) } }
            }
        }
    }
}
