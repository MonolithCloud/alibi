package io.github.monolithcloud.alibi.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.monolithcloud.alibi.sync.SyncStatus
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/** Asks Syncthing how things stand every few seconds, while whatever shows it is on screen. */
@Composable
fun WatchSync(state: AlibiState) {
    LaunchedEffect(state.syncKey) {
        while (true) {
            state.refreshSync()
            delay(5000)
        }
    }
}

/**
 * Whether the vault is in step with the other devices, as the desktop's
 * footer button: quiet while it is, in the accent while syncing, yellow when
 * something is wrong. A tap opens the settings, where the details are.
 */
@Composable
fun SyncButton(state: AlibiState, onClick: () -> Unit) {
    val sync = state.sync
    if (sync.state == "off") return
    val tint = when {
        sync.state == "syncing" -> MaterialTheme.colorScheme.primary
        sync.trouble -> LocalChrome.current.warning
        else -> null
    }
    IconButton(
        if (sync.state == "offline" || sync.trouble) "sync-off" else "sync",
        syncLines(sync, state.lastSynced).first(), tint = tint, onClick = onClick,
    )
}

/** The desktop's sync tooltip, line by line: the state first. */
fun syncLines(sync: SyncStatus, lastSynced: Long?): List<String> {
    val lines = mutableListOf(
        when (sync.state) {
            "idle" -> "Synced"
            "syncing" -> "Syncing…"
            "offline" -> if (sync.devices.size == 1) "${sync.devices[0]} offline" else "No device online"
            "running" -> "Syncthing is running"
            "unavailable" -> "Syncthing isn't running"
            "error" -> "Sync problem"
            else -> "Not checked yet"
        },
    )
    for (name in sync.devices) lines += if (name in sync.online) "$name: connected" else "$name: not connected"
    lastSynced?.let { lines += "Last in sync: " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) }
    if (sync.problem.isNotEmpty() && sync.problem != lines.first()) lines += sync.problem
    return lines
}

/** Syncthing-Fork, to open from the settings; by either of its package names. */
private fun syncthingLaunch(context: Context) =
    listOf("com.github.catfriend1.syncthingfork", "com.github.catfriend1.syncthingandroid")
        .firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }

/** The phone's settings: a few of the desktop's (src/SettingsPanel.qml), and the key to ask Syncthing with. */
@Composable
fun SettingsDialog(state: AlibiState, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = LocalType.current
    val context = LocalContext.current
    WatchSync(state)
    var key by remember { mutableStateOf(state.syncKey) }
    val done = { state.changeSyncKey(key); onClose() }
    FolioDialog(
        "Settings", onDismiss = done,
        buttons = {
            syncthingLaunch(context)?.let { launch -> PlainButton("Open Syncthing") { context.startActivity(launch) } }
            PlainButton("Done", primary = true, onClick = done)
        },
    ) {
        Column(Modifier.testTag("settings")) {
            SectionLabel("Editor")
            Row(
                Modifier.fillMaxWidth().clickable { state.changeSettleTodos(!state.settleTodos) }.testTag("settings-settle-todos"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    state.settleTodos, { state.changeSettleTodos(it) },
                    colors = CheckboxDefaults.colors(checkedColor = colors.primary, uncheckedColor = colors.onSurfaceVariant),
                )
                Text("Move ticked todos to the end of their list", color = colors.onSurface, fontSize = type.body)
            }
            Spacer(Modifier.height(18.dp))
            SectionLabel("Sync")
            Spacer(Modifier.height(6.dp))
            Column(Modifier.testTag("settings-sync-state"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                syncLines(state.sync, state.lastSynced).forEachIndexed { i, line ->
                    Text(
                        line, fontSize = if (i == 0) type.body else type.small,
                        color = if (i == 0 && state.sync.trouble) LocalChrome.current.warning
                            else if (i == 0) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                key, { key = it; state.changeSyncKey(it) },
                Modifier.fillMaxWidth().testTag("settings-sync-key"),
                label = { Text("Syncthing API key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                shape = RoundedCornerShape(LocalChrome.current.rowRadius.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedBorderColor = lineColor(),
                    focusedBorderColor = colors.primary,
                ),
            )
            Text(
                "In Syncthing-Fork's Web GUI: Actions → Settings → General → API Key. Without it, Alibi only sees whether Syncthing runs.",
                Modifier.padding(top = 6.dp), color = colors.onSurfaceVariant, fontSize = type.small,
            )
        }
    }
}
