package com.atom.zepilot.ui.diagnostics

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.AdapterLogEntry
import com.atom.zepilot.model.AppModel
import com.atom.zepilot.model.Formatter
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.FactRow
import com.atom.zepilot.ui.components.Message
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.components.SocketVoltageRow
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.linkLabel
import com.atom.zepilot.ui.name
import com.atom.zepilot.ui.shareText
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/** What the adapter is, and what was said with it. */
@Composable
fun AdapterScreen(onBack: () -> Unit) {
    val app = LocalApp.current
    val formatter = LocalFormatter.current
    val context = LocalContext.current
    var log by remember { mutableStateOf(emptyList<AdapterLogEntry>()) }
    LaunchedEffect(app) {
        // The log grows many times a second, which nobody could read.
        while (true) {
            log = app.adapterLog()
            delay(1.seconds)
        }
    }
    val title = "ZE Pilot, ${stringResource(R.string.adapter_log)}"
    DetailScreen(
        title = stringResource(R.string.diag_adapter),
        onBack = onBack,
        actions = {
            if (log.isNotEmpty()) {
                IconButton({ context.shareText(title, log.joinToString("\n", postfix = "\n") { line(it, formatter) }) }) {
                    Icon(painterResource(R.drawable.ic_share), stringResource(R.string.share))
                }
            }
        },
    ) {
        item(key = "facts") { Facts(app) }
        item(key = "logTitle") { SectionTitle(stringResource(R.string.adapter_log)) }
        item(key = "logHelp") { Note(stringResource(R.string.adapter_log_help)) }
        if (log.isEmpty()) {
            item(key = "logEmpty") {
                CardColumn { Message(R.drawable.ic_terminal, stringResource(R.string.adapter_log_empty)) }
            }
        } else {
            item(key = "log") {
                // The newest first: it stays in sight. Sharing gives all of it.
                val text = log.takeLast(LINES).asReversed().joinToString("\n") { line(it, formatter) }
                CardColumn(padding = 16.dp) {
                    SelectionContainer {
                        Text(text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                    }
                }
            }
        }
    }
}

private const val LINES = 100

private fun line(entry: AdapterLogEntry, formatter: Formatter): String {
    val mark = if (entry.direction == AdapterLogEntry.Direction.SENT) ">" else " "
    return "${formatter.time(entry.date)} $mark ${entry.text}"
}

@Composable
private fun Facts(app: AppModel) {
    val choice = app.choice
    CardColumn {
        if (choice == null) {
            Message(R.drawable.ic_usb_off, stringResource(R.string.value_not_connected))
            return@CardColumn
        }
        FactRow(stringResource(R.string.adapter_name), name(choice))
        FactRow(stringResource(R.string.adapter_transport), "${stringResource(choice.linkLabel)}, ${label(app.connection)}")
        val info = app.adapterInfo ?: return@CardColumn
        if (info.elmVersion.isNotEmpty()) FactRow(stringResource(R.string.adapter_firmware), info.elmVersion)
        val chip = listOfNotNull(info.stn, info.deviceDescription).joinToString(", ")
        if (chip.isNotEmpty()) FactRow(stringResource(R.string.adapter_chip), chip)
        SocketVoltageRow()
        FactRow(
            stringResource(R.string.adapter_refused),
            info.refusedCommands.joinToString(", ").ifEmpty { stringResource(R.string.adapter_none) },
        )
    }
}
