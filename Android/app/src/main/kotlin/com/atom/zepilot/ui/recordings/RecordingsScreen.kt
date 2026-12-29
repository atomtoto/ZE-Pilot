package com.atom.zepilot.ui.recordings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.RecordingMetadata
import com.atom.zepilot.core.RecordingSummary
import com.atom.zepilot.model.Formatter
import com.atom.zepilot.model.Recorder
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.DemoBadge
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.LARGE_TEXT
import com.atom.zepilot.ui.components.MainButton
import com.atom.zepilot.ui.components.Message
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.components.RowDivider
import com.atom.zepilot.ui.components.TabScreen
import com.atom.zepilot.ui.theme.tabular

/** The recordings of the phone, and the one under way. */
@Composable
fun RecordingsScreen(onConnection: () -> Unit, onRecording: (String) -> Unit) {
    val app = LocalApp.current
    val recorder = app.recorder
    val recordings = recorder.recordings
    TabScreen(stringResource(R.string.tab_recordings), onConnection) {
        item(key = "current") {
            CardColumn(padding = 16.dp, spacing = 12.dp) {
                val progress = recorder.progress
                when {
                    progress != null -> Running(progress, recorder::stop)
                    app.isConnected -> MainButton(app::startRecording) {
                        Icon(painterResource(R.drawable.ic_fiber_manual_record), null, Modifier.padding(end = 8.dp))
                        Text(stringResource(R.string.rec_start))
                    }
                    else -> {
                        Text(stringResource(R.string.rec_need_connection))
                        if (!app.isLive) FilledTonalButton(onConnection) { Text(stringResource(R.string.connect)) }
                    }
                }
                Note(stringResource(R.string.rec_foreground), inset = 0.dp)
            }
        }
        if (recordings != null && recordings.isEmpty() && !recorder.isRecording) {
            item(key = "empty") {
                Message(R.drawable.ic_monitoring, stringResource(R.string.rec_empty), text = stringResource(R.string.rec_empty_text))
            }
        }
        if (!recordings.isNullOrEmpty()) {
            item(key = "list") {
                CardColumn {
                    recordings.forEachIndexed { index, recording ->
                        if (index > 0) RowDivider()
                        RecordingRow(recording, recorder) { onRecording(recording.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Running(progress: Recorder.Progress, onStop: () -> Unit) {
    val formatter = LocalFormatter.current
    val isTextLarge = LocalDensity.current.fontScale > LARGE_TEXT
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_fiber_manual_record), contentDescription = null, tint = MaterialTheme.colorScheme.error)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.rec_running), style = MaterialTheme.typography.titleMedium)
            Text(formatter.stopwatch(progress.elapsedSeconds), style = MaterialTheme.typography.headlineSmall.tabular())
        }
        if (!isTextLarge) MainButton(onStop) { Text(stringResource(R.string.stop)) }
    }
    val figures = listOfNotNull(distance(progress.summary, formatter), socChange(progress.summary, formatter))
    if (figures.isNotEmpty()) Text(figures.joinToString("\n"), color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (isTextLarge) MainButton(onStop, Modifier.fillMaxWidth()) { Text(stringResource(R.string.stop)) }
}

private fun distance(summary: RecordingSummary, formatter: Formatter): String? =
    summary.distance?.let { formatter.quantity(it, "km", decimals = 1).text }

@Composable
internal fun socChange(summary: RecordingSummary, formatter: Formatter): String? {
    val start = summary.startSoc ?: return null
    val end = summary.endSoc ?: return null
    return stringResource(R.string.rec_soc_change, formatter.quantity(start, "%").text, formatter.quantity(end, "%").text)
}

/** The owner's name for it, or its date. */
internal fun title(recording: RecordingMetadata, formatter: Formatter): String =
    recording.name ?: formatter.dateAndTime(recording.start)

@Composable
private fun RecordingRow(recording: RecordingMetadata, recorder: Recorder, onClick: () -> Unit) {
    val formatter = LocalFormatter.current
    val lines = listOfNotNull(
        recording.name?.let { formatter.dateAndTime(recording.start) },
        listOfNotNull(formatter.duration(recording.duration), distance(recording.summary, formatter)).joinToString(", "),
        socChange(recording.summary, formatter),
    )
    InfoRow(
        title(recording, formatter),
        supporting = lines.joinToString("\n"),
        onClick = onClick,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (recording.isDemo) DemoBadge()
                RecordingMenu(recording, recorder)
            }
        },
    )
}

/** Renaming and deleting, the same in the list and in the recording itself. */
@Composable
internal fun RecordingMenu(recording: RecordingMetadata, recorder: Recorder, onDeleted: () -> Unit = {}) {
    var isOpen by remember { mutableStateOf(false) }
    var isRenaming by remember { mutableStateOf(false) }
    var isDeleting by remember { mutableStateOf(false) }
    Box {
        IconButton({ isOpen = true }) { Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.more)) }
        DropdownMenu(isOpen, { isOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rename)) },
                onClick = {
                    isOpen = false
                    isRenaming = true
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete)) },
                onClick = {
                    isOpen = false
                    isDeleting = true
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null) },
            )
        }
    }
    if (isRenaming) RenameDialog(recording, { isRenaming = false }) { recorder.rename(recording.id, it) }
    if (isDeleting) {
        DeleteDialog({ isDeleting = false }) {
            recorder.delete(recording.id)
            onDeleted()
        }
    }
}

@Composable
private fun RenameDialog(recording: RecordingMetadata, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by remember { mutableStateOf(recording.name.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton({
                onRename(name)
                onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.rec_rename_title)) },
        text = {
            // Without a name, the date comes back.
            val date = LocalFormatter.current.dateAndTime(recording.start)
            OutlinedTextField(name, { name = it }, placeholder = { Text(date) }, singleLine = true)
        },
    )
}

/** Whatever the screen: a recording can end by itself while the owner looks at something else. */
@Composable
internal fun RecordingFailureDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.done)) } },
        title = { Text(stringResource(R.string.tab_recordings)) },
        text = { Text(stringResource(R.string.rec_failed)) },
    )
}

@Composable
private fun DeleteDialog(onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onDelete()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.delete)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.rec_delete_title)) },
        text = { Text(stringResource(R.string.rec_delete_text)) },
    )
}
