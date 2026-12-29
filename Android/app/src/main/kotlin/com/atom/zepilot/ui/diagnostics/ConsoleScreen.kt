package com.atom.zepilot.ui.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.ConsoleRefusal
import com.atom.zepilot.core.EcuDefinition
import com.atom.zepilot.model.ConsoleEntry
import com.atom.zepilot.model.ConsoleOutcome
import com.atom.zepilot.model.VanProblem
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.Message
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.shareText
import com.atom.zepilot.ui.textOf

/** Read requests typed by the owner, and what came back. */
@Composable
fun ConsoleScreen(onBack: () -> Unit) {
    val app = LocalApp.current
    val entries = app.console.entries
    var ecuId by rememberSaveable { mutableStateOf(app.definition.ecus.first().id) }
    val ecu = app.definition.ecu(ecuId) ?: app.definition.ecus.first()
    DetailScreen(
        title = stringResource(R.string.diag_console),
        onBack = onBack,
        actions = {
            if (entries.isNotEmpty()) {
                ShareButton(entries)
                IconButton(app.console::clear) {
                    Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.console_clear))
                }
            }
        },
    ) {
        item(key = "request") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ComputerField(ecu) { ecuId = it.id }
                RequestField(ecu)
                Note(stringResource(R.string.console_read_only))
            }
        }
        if (entries.isEmpty()) {
            item(key = "empty") { Message(R.drawable.ic_terminal, stringResource(R.string.console_empty)) }
        }
        items(entries.size, key = { entries[it].id }) { EntryCard(entries[it]) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComputerField(selected: EcuDefinition, onSelect: (EcuDefinition) -> Unit) {
    val ecus = LocalApp.current.definition.ecus
    var isOpen by rememberSaveable { mutableStateOf(false) }
    ExposedDropdownMenuBox(isOpen, { isOpen = it }) {
        OutlinedTextField(
            value = textOf(selected.name),
            onValueChange = {},
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            readOnly = true,
            label = { Text(stringResource(R.string.console_computer)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(isOpen) },
            singleLine = true,
        )
        ExposedDropdownMenu(isOpen, { isOpen = false }) {
            for (ecu in ecus) {
                DropdownMenuItem(
                    text = { Text(textOf(ecu.name)) },
                    onClick = {
                        onSelect(ecu)
                        isOpen = false
                    },
                )
            }
        }
    }
}

@Composable
private fun RequestField(ecu: EcuDefinition) {
    val app = LocalApp.current
    var text by rememberSaveable { mutableStateOf("") }
    val canSend = app.isConnected && !app.console.isSending

    fun send() {
        if (canSend) app.console.send(text, ecu)
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
        label = { Text(stringResource(R.string.console_placeholder)) },
        supportingText = if (app.isConnected) null else ({ Text(stringResource(R.string.rec_need_connection)) }),
        trailingIcon = {
            IconButton(::send, enabled = canSend) {
                Icon(painterResource(R.drawable.ic_send), stringResource(R.string.console_send))
            }
        },
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Send,
        ),
        keyboardActions = KeyboardActions(onSend = { send() }),
        singleLine = true,
    )
}

@Composable
private fun EntryCard(entry: ConsoleEntry) {
    val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
    val outcome = entry.outcome
    SelectionContainer {
        CardColumn(padding = 16.dp, spacing = 4.dp) {
            Text(
                listOfNotNull(LocalFormatter.current.time(entry.date), entry.ecu?.let { textOf(it.name) }).joinToString(", "),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
            if (entry.request.isNotEmpty()) Text(entry.request, style = mono)
            Text(
                text(outcome),
                color = if (outcome is ConsoleOutcome.Reply) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                style = if (outcome is ConsoleOutcome.Reply) mono else MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun text(outcome: ConsoleOutcome): String = when (outcome) {
    is ConsoleOutcome.Reply -> outcome.text
    is ConsoleOutcome.RefusedByComputer -> stringResource(R.string.diag_refused, outcome.code.label)
    is ConsoleOutcome.RefusedByApp -> stringResource(
        when (outcome.reason) {
            ConsoleRefusal.Empty -> R.string.console_refused_empty
            ConsoleRefusal.NotHex -> R.string.console_refused_hex
            ConsoleRefusal.TooLong -> R.string.console_refused_long
            is ConsoleRefusal.WritesToTheVan -> R.string.console_refused_write
            is ConsoleRefusal.ChangesTheAdapter -> R.string.console_refused_adapter
        },
    )
    ConsoleOutcome.Unreadable -> stringResource(R.string.diag_unreadable)
    is ConsoleOutcome.Failed ->
        stringResource(if (outcome.problem == VanProblem.NO_ANSWER) R.string.console_no_answer else outcome.problem.label)
}

@Composable
private fun ShareButton(entries: List<ConsoleEntry>) {
    val context = LocalContext.current
    val formatter = LocalFormatter.current
    val title = "ZE Pilot, ${stringResource(R.string.diag_console)}"
    // The oldest first, as it happened.
    val text = entries.reversed().map { entry ->
        val place = entry.ecu?.let { "${textOf(it.name)} (${it.tx})" }
        listOfNotNull(formatter.time(entry.date), place, "> ${entry.request}", text(entry.outcome)).joinToString("\n")
    }.joinToString("\n\n", postfix = "\n")
    IconButton({ context.shareText(title, text) }) {
        Icon(painterResource(R.drawable.ic_share), stringResource(R.string.share))
    }
}
