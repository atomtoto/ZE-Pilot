package com.atom.zepilot.ui.diagnostics

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.ClearCheck
import com.atom.zepilot.core.ClearResult
import com.atom.zepilot.core.EcuScanResult
import com.atom.zepilot.model.ClearFlow
import com.atom.zepilot.model.VanProblem
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.MainButton
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.components.Sheet
import com.atom.zepilot.ui.components.SheetText
import com.atom.zepilot.ui.components.name
import com.atom.zepilot.ui.components.quantity
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.shareText
import com.atom.zepilot.ui.textOf

/** Clearing the faults of one computer: what it means, the checks, the decision, the outcome. */
@Composable
internal fun ClearSheet(flow: ClearFlow, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val name = textOf(flow.ecu.name)
    val step = flow.step
    Sheet(stringResource(R.string.clear_title), onDismiss) {
        if (step is ClearFlow.Step.Done) {
            Outcome(step.result)
            MainButton(onDismiss, Modifier.fillMaxWidth()) { Text(stringResource(R.string.done)) }
            return@Sheet
        }
        SheetText(stringResource(R.string.clear_intro, name))
        CardColumn(padding = 16.dp, spacing = 8.dp) {
            Text(stringResource(R.string.clear_evidence))
            app.faults.report?.let { report ->
                val context = LocalContext.current
                val language = LocalFormatter.current.language
                val title = stringResource(R.string.diag_report)
                OutlinedButton({ context.shareText(title, report.text(language)) }) { Text(title) }
            }
        }
        SheetText(stringResource(R.string.clear_conditions))
        when (step) {
            ClearFlow.Step.Introduction -> CheckButton(flow)
            ClearFlow.Step.Checking -> Waiting(stringResource(R.string.clear_checking))
            is ClearFlow.Step.Checked -> {
                Checks(step.checks)
                val authorization = step.authorization
                if (authorization == null) {
                    SheetText(stringResource(R.string.clear_blocked), color = MaterialTheme.colorScheme.error)
                    CheckButton(flow)
                } else {
                    ClearButton(name) { flow.clear(authorization) }
                }
            }
            ClearFlow.Step.Clearing -> Waiting(stringResource(R.string.clear_clearing))
            is ClearFlow.Step.Stopped -> {
                SheetText(
                    text(step.reason),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error,
                )
                if (step.reason != ClearFlow.Reason.NotOffered) CheckButton(flow)
            }
        }
    }
}

@Composable
private fun CheckButton(flow: ClearFlow) {
    MainButton(flow::check, Modifier.fillMaxWidth(), enabled = LocalApp.current.isConnected) {
        Text(stringResource(R.string.clear_check))
    }
}

@Composable
private fun Waiting(text: String) {
    CardColumn {
        InfoRow(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, trailing = { CircularProgressIndicator() })
    }
}

@Composable
private fun text(reason: ClearFlow.Reason): String = stringResource(
    when (reason) {
        ClearFlow.Reason.NotOffered -> R.string.clear_not_offered
        ClearFlow.Reason.Expired -> R.string.clear_expired
        ClearFlow.Reason.Moving -> R.string.clear_moving
        is ClearFlow.Reason.Van ->
            if (reason.problem == VanProblem.NO_ANSWER) R.string.clear_check_unknown else reason.problem.label
    },
)

/** Each safety condition with what the van answered just now. */
@Composable
private fun Checks(checks: List<ClearCheck>) {
    val app = LocalApp.current
    SectionTitle(stringResource(R.string.clear_checks))
    CardColumn {
        for (check in checks) {
            val info = app.values[check.signalId] ?: continue
            val outcome = check.outcome
            InfoRow(
                name(info),
                icon = when (outcome) {
                    ClearCheck.Outcome.Passed -> R.drawable.ic_check_circle
                    is ClearCheck.Outcome.Failed -> R.drawable.ic_cancel
                    ClearCheck.Outcome.Unknown -> R.drawable.ic_help
                },
                iconTint = if (outcome == ClearCheck.Outcome.Passed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                supporting = when (outcome) {
                    ClearCheck.Outcome.Passed -> stringResource(R.string.clear_check_passed)
                    is ClearCheck.Outcome.Failed -> stringResource(R.string.clear_check_failed, quantity(info, outcome.value).text)
                    ClearCheck.Outcome.Unknown -> stringResource(R.string.clear_check_unknown)
                },
            )
        }
    }
}

/** The only button of the app that changes something in the van: it asks once more. */
@Composable
private fun ClearButton(name: String, onClear: () -> Unit) {
    var isConfirming by remember { mutableStateOf(false) }
    val danger = ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.error,
        contentColor = MaterialTheme.colorScheme.onError,
    )
    Button({ isConfirming = true }, Modifier.fillMaxWidth(), colors = danger) { Text(stringResource(R.string.clear_action)) }
    if (!isConfirming) return
    AlertDialog(
        onDismissRequest = { isConfirming = false },
        confirmButton = {
            TextButton(
                onClick = {
                    isConfirming = false
                    onClear()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.clear_confirm)) }
        },
        dismissButton = { TextButton({ isConfirming = false }) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.clear_confirm_title, name)) },
        text = { Text(stringResource(R.string.clear_confirm_text)) },
    )
}

@Composable
private fun Outcome(result: ClearResult) {
    val refusal = result.refusal
    val remaining = result.remaining
    CardColumn {
        InfoRow(
            when {
                result.accepted -> stringResource(R.string.clear_done)
                refusal != null -> stringResource(R.string.clear_refused, refusal.label)
                else -> stringResource(R.string.clear_no_answer)
            },
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            icon = if (result.accepted) R.drawable.ic_check_circle else R.drawable.ic_error,
            iconTint = if (result.accepted) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
            supporting = when (remaining) {
                is EcuScanResult.Faults ->
                    pluralStringResource(R.plurals.clear_remaining, remaining.faults.size, remaining.faults.size)
                else -> label(remaining)
            },
        )
        if (remaining is EcuScanResult.Faults) {
            for (fault in remaining.faults) {
                InfoRow(fault.codeText, supporting = fault.title?.let { textOf(it) } ?: stringResource(R.string.diag_no_name))
            }
        }
    }
}
