package io.github.monolithcloud.alibi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.monolithcloud.alibi.editing.Editing

/**
 * The bar's link key: a note to link to, found by typing part of its name,
 * ranked as the desktop's link picker ranks them. A name no note has yet
 * links to a note that following the link will create.
 */
@Composable
fun NotePicker(state: AlibiState, start: String, onDismiss: () -> Unit, onPick: (insert: String) -> Unit) {
    var query by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    // No keyboard until the search field is tapped: a short list is chosen from by eye.
    val typed = query.text.trim()
    val found = Editing.rankByName(state.linkTargets, typed, 50) { it.name }
    val isNew = typed.isNotEmpty() && found.none { it.name.equals(typed, ignoreCase = true) }
    FolioDialog("Link to a note", onDismiss = onDismiss, buttons = { PlainButton("Cancel", onClick = onDismiss) }) {
        OutlinedTextField(
            query, { query = it },
            Modifier.fillMaxWidth().testTag("note-search"),
            singleLine = true,
            placeholder = { Text("Note name") },
            shape = RoundedCornerShape(LocalChrome.current.rowRadius.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = lineColor(),
                focusedBorderColor = MaterialTheme.colorScheme.primary,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                found.firstOrNull()?.let { onPick(it.insert) } ?: if (isNew) onPick(typed) else onDismiss()
            }),
        )
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp).padding(top = 8.dp)) {
            items(found) { target -> Choice(target.name, target.folder) { onPick(target.insert) } }
            if (isNew) item { Choice("New note: $typed", "", accent = true) { onPick(typed) } }
        }
    }
}

@Composable
private fun Choice(name: String, folder: String, accent: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = LocalType.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(LocalChrome.current.rowRadius.dp))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Text(
            name, color = if (accent) colors.primary else colors.onSurface, fontSize = type.row,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (folder.isNotEmpty()) Text(folder, color = colors.onSurfaceVariant, fontSize = type.small, maxLines = 1)
    }
}
