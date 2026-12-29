package com.atom.zepilot.ui.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.EcuReport
import com.atom.zepilot.core.EcuScanResult
import com.atom.zepilot.core.Fault
import com.atom.zepilot.core.FaultReport
import com.atom.zepilot.core.ScanProgress
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.MainButton
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.components.RowDivider
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.components.TabScreen
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.shareText
import com.atom.zepilot.ui.textOf

@Composable
fun DiagnosticsScreen(
    onConnection: () -> Unit,
    onFault: (Fault) -> Unit,
    onComputers: () -> Unit,
    onConsole: () -> Unit,
    onAdapter: () -> Unit,
) {
    val app = LocalApp.current
    TabScreen(stringResource(R.string.tab_diagnostics), onConnection) {
        item(key = "faultsTitle") { SectionTitle(stringResource(R.string.diag_faults)) }
        item(key = "scan") { ScanCard(onConnection) }
        app.faults.report?.let { report ->
            // The computers with something to say come first.
            val (withFaults, others) = report.results.partition { it.result is EcuScanResult.Faults }
            faults(withFaults, onFault) { app.faults.openClearing(it.ecu, app.layouts[it.ecu.id]) }
            if (others.isNotEmpty()) item(key = "others") { OtherComputers(others) }
        }
        item(key = "toolsTitle") { SectionTitle(stringResource(R.string.more)) }
        item(key = "tools") {
            CardColumn {
                InfoRow(
                    stringResource(R.string.diag_computers), icon = R.drawable.ic_memory,
                    supporting = stringResource(R.string.diag_computers_help), onClick = onComputers,
                )
                InfoRow(
                    stringResource(R.string.diag_console), icon = R.drawable.ic_terminal,
                    supporting = stringResource(R.string.diag_console_help), onClick = onConsole,
                )
                InfoRow(
                    stringResource(R.string.diag_adapter), icon = R.drawable.ic_build,
                    supporting = stringResource(R.string.diag_adapter_help), onClick = onAdapter,
                )
            }
        }
    }
    app.faults.clearing?.let { ClearSheet(it, app.faults::closeClearing) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScanCard(onConnection: () -> Unit) {
    val app = LocalApp.current
    val faults = app.faults
    val progress = faults.progress
    val report = faults.report
    CardColumn(padding = 16.dp, spacing = 12.dp) {
        when {
            progress != null -> Scanning(progress)
            report != null -> LastScan(report)
            else -> Text(stringResource(R.string.diag_faults_help), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        faults.problem?.let { Text(stringResource(it.label), color = MaterialTheme.colorScheme.error) }
        if (progress != null) return@CardColumn
        if (!app.isConnected) Text(stringResource(R.string.diag_not_connected), style = MaterialTheme.typography.bodyMedium)
        val context = LocalContext.current
        val language = LocalFormatter.current.language
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (app.isConnected) {
                MainButton(faults::scan) {
                    Text(stringResource(if (report == null) R.string.diag_scan else R.string.diag_scan_again))
                }
            } else if (!app.isLive) {
                FilledTonalButton(onConnection) { Text(stringResource(R.string.connect)) }
            }
            if (report != null) {
                val title = stringResource(R.string.diag_report)
                OutlinedButton({ context.shareText(title, report.text(language)) }) { Text(title) }
            }
        }
    }
}

@Composable
private fun Scanning(progress: ScanProgress) {
    val app = LocalApp.current
    val name = app.definition.ecu(progress.ecuId)?.let { textOf(it.name) }.orEmpty()
    Text(stringResource(R.string.diag_scanning, name), style = MaterialTheme.typography.titleMedium)
    LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
    Text(
        stringResource(R.string.diag_scan_progress, progress.done, progress.total),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    OutlinedButton(app.faults::cancel) { Text(stringResource(R.string.cancel)) }
}

@Composable
private fun LastScan(report: FaultReport) {
    val formatter = LocalFormatter.current
    val count = report.faults.size
    Text(
        if (count == 0) stringResource(R.string.diag_no_fault_total) else faultCount(count),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.titleMedium,
    )
    val details = listOfNotNull(
        "${stringResource(R.string.diag_last_scan)}${formatter.colon}${formatter.dateAndTime(report.date)}",
        report.variant.name,
        report.odometer?.let { formatter.quantity(it, "km").text },
    )
    Text(
        details.joinToString("\n"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
internal fun faultCount(count: Int): String = pluralStringResource(R.plurals.diag_fault_count, count, count)

private fun LazyListScope.faults(reports: List<EcuReport>, onFault: (Fault) -> Unit, onClear: (EcuReport) -> Unit) {
    items(reports.size, key = { "faults.${reports[it].ecu.id}" }) { index ->
        val report = reports[index]
        val app = LocalApp.current
        val faults = (report.result as? EcuScanResult.Faults)?.faults.orEmpty()
        CardColumn {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                Text(
                    textOf(report.ecu.name),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    faultCount(faults.size),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            for (fault in faults) FaultRow(fault) { onFault(fault) }
            RowDivider()
            val isOffered = report.ecu.faults(app.layouts[report.ecu.id])?.clear != null
            if (isOffered) {
                TextButton(
                    onClick = { onClear(report) },
                    modifier = Modifier.padding(horizontal = 4.dp),
                    enabled = app.isConnected && app.faults.progress == null,
                ) { Text(stringResource(R.string.clear_action)) }
            } else {
                Note(stringResource(R.string.clear_not_offered), Modifier.padding(horizontal = 12.dp, vertical = 12.dp))
            }
        }
    }
}

@Composable
private fun FaultRow(fault: Fault, onClick: () -> Unit) {
    val lines = listOfNotNull(
        fault.failure?.let { textOf(it) },
        states(fault).ifEmpty { null }?.joinToString(", "),
    )
    InfoRow(
        "${fault.codeText}\n${fault.title?.let { textOf(it) } ?: stringResource(R.string.diag_no_name)}",
        icon = if (fault.isActive) R.drawable.ic_error else R.drawable.ic_history,
        iconTint = if (fault.isActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        supporting = lines.joinToString("\n").ifEmpty { null },
        onClick = onClick,
    )
}

/** What the marks of a fault say, in words. */
@Composable
internal fun states(fault: Fault): List<String> = listOfNotNull(
    if (fault.isActive) stringResource(R.string.diag_active) else null,
    if (fault.isStored) stringResource(R.string.diag_stored) else null,
    if (fault.isHighVoltage) stringResource(R.string.diag_high_voltage) else null,
)

@Composable
private fun OtherComputers(reports: List<EcuReport>) {
    CardColumn {
        for (report in reports) {
            InfoRow(textOf(report.ecu.name), icon = report.result.icon, supporting = label(report.result))
        }
    }
}

private val EcuScanResult.icon: Int
    get() = when (this) {
        is EcuScanResult.Faults, EcuScanResult.Unreadable -> R.drawable.ic_error
        EcuScanResult.None -> R.drawable.ic_check_circle
        EcuScanResult.NoAnswer -> R.drawable.ic_link_off
        is EcuScanResult.Refused -> R.drawable.ic_cancel
    }

@Composable
internal fun label(result: EcuScanResult): String = when (result) {
    is EcuScanResult.Faults -> faultCount(result.faults.size)
    EcuScanResult.None -> stringResource(R.string.diag_no_fault)
    EcuScanResult.NoAnswer -> stringResource(R.string.diag_no_answer)
    is EcuScanResult.Refused -> stringResource(R.string.diag_refused, result.code.label)
    EcuScanResult.Unreadable -> stringResource(R.string.diag_unreadable)
}
