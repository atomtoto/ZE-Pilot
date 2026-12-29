package com.atom.zepilot.ui.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.Fault
import com.atom.zepilot.core.FaultDetail
import com.atom.zepilot.core.FaultDetailKind
import com.atom.zepilot.core.FaultStatusBit
import com.atom.zepilot.model.VanAnswer
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.FactRow
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.textOf

/** Everything a computer says about one fault. */
@Composable
fun FaultScreen(fault: Fault, onBack: () -> Unit) {
    val app = LocalApp.current
    val ecu = app.definition.ecu(fault.ecuId)
    val layout = ecu?.layout(fault.layoutId)
    val isOffered = ecu?.faults(fault.layoutId)?.details?.isNotEmpty() == true
    val canAsk = isOffered && app.isConnected && app.faults.progress == null
    var answer by remember(fault) { mutableStateOf<VanAnswer<List<FaultDetail>>?>(null) }
    var attempts by remember(fault) { mutableIntStateOf(0) }
    LaunchedEffect(fault, canAsk, attempts) {
        if (canAsk && answer !is VanAnswer.Success) {
            answer = null
            answer = app.faults.details(fault)
        }
    }
    DetailScreen(fault.codeText, onBack) {
        item(key = "fault") {
            CardColumn(padding = 16.dp, spacing = 8.dp) {
                Text(
                    fault.title?.let { textOf(it) } ?: stringResource(R.string.diag_no_name),
                    style = MaterialTheme.typography.titleLarge,
                )
                fault.failure?.let { Text(textOf(it), style = MaterialTheme.typography.bodyLarge) }
                val states = states(fault)
                if (states.isNotEmpty()) {
                    Text(
                        states.joinToString(", "),
                        color = if (fault.isActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
        if (fault.isHighVoltage) item(key = "highVoltage") { HighVoltageWarning() }
        item(key = "facts") {
            CardColumn {
                if (ecu != null) {
                    FactRow(
                        stringResource(R.string.value_computer),
                        listOfNotNull(ecu.name, layout?.name).map { textOf(it) }.joinToString(", "),
                    )
                }
                // Only this form of code comes with bits whose meaning is published.
                if (fault.failureType != null) {
                    val bits = FaultStatusBit.entries.filter { it.isSet(fault.status) }
                    if (bits.isNotEmpty()) {
                        FactRow(stringResource(R.string.diag_status), bits.map { stringResource(it.label) }.joinToString("\n"))
                    }
                }
            }
        }
        item(key = "detailsTitle") { SectionTitle(stringResource(R.string.diag_details)) }
        item(key = "details") { Details(isOffered, answer, onRetry = { attempts += 1 }) }
    }
}

@Composable
internal fun HighVoltageWarning() {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.errorContainer) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = stringResource(R.string.diag_high_voltage))
            Text(stringResource(R.string.diag_high_voltage_warning), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** What the computer remembers about the fault, asked when the screen opens. */
@Composable
private fun Details(isOffered: Boolean, answer: VanAnswer<List<FaultDetail>>?, onRetry: () -> Unit) {
    val details = (answer as? VanAnswer.Success)?.value.orEmpty()
    if (details.isNotEmpty()) {
        CardColumn { for (detail in details) DetailRow(detail) }
        return
    }
    CardColumn(padding = 16.dp, spacing = 12.dp) {
        when {
            !isOffered || answer is VanAnswer.Success -> Text(stringResource(R.string.diag_no_details))
            !LocalApp.current.isConnected -> Text(stringResource(R.string.diag_not_connected))
            answer is VanAnswer.Failure -> {
                Text(stringResource(answer.problem.label))
                OutlinedButton(onRetry) { Text(stringResource(R.string.retry)) }
            }
            else -> CircularProgressIndicator()
        }
    }
}

@Composable
private fun DetailRow(detail: FaultDetail) {
    val formatter = LocalFormatter.current
    val (name, isDistance) = when (detail.kind) {
        FaultDetailKind.DISTANCE -> R.string.diag_distance to true
        FaultDetailKind.FIRST_SEEN_AT -> R.string.diag_first_seen to true
        FaultDetailKind.LAST_SEEN_AT -> R.string.diag_last_seen to true
        FaultDetailKind.DISTANCE_PRESENT -> R.string.diag_distance_present to true
        FaultDetailKind.CYCLES_SINCE -> R.string.diag_cycles to false
        FaultDetailKind.OCCURRENCES -> R.string.diag_occurrences to false
    }
    val value = detail.value.toDouble()
    FactRow(stringResource(name), if (isDistance) formatter.quantity(value, "km").text else formatter.number(value))
}
