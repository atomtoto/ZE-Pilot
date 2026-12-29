package com.atom.zepilot.ui.battery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.atom.zepilot.BuildConfig
import com.atom.zepilot.R
import com.atom.zepilot.core.EvidenceLevel
import com.atom.zepilot.model.BatteryReport
import com.atom.zepilot.model.ValueIds
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.Demand
import com.atom.zepilot.ui.components.MainButton
import com.atom.zepilot.ui.components.Sheet
import com.atom.zepilot.ui.components.SheetText
import com.atom.zepilot.ui.components.Shown
import com.atom.zepilot.ui.components.shown
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.name
import com.atom.zepilot.ui.shareText
import com.atom.zepilot.ui.textOf
import java.time.Instant

@Composable
internal fun BatteryReportSheet(onDismiss: () -> Unit) {
    val app = LocalApp.current
    val formatter = LocalFormatter.current
    val context = LocalContext.current
    // Off each time: the number identifies the van and its owner.
    var includesVin by remember { mutableStateOf(false) }
    val title = stringResource(R.string.battery_report_title)
    val words = BatteryReport.Words(
        title = title,
        demo = stringResource(R.string.demo_badge),
        adapter = stringResource(R.string.diag_adapter),
        layout = stringResource(R.string.battery_layout),
        calculated = stringResource(R.string.value_calculated),
        evidence = (EvidenceLevel.entries + null).associateWith { label(it, app.variant.name) },
    )
    val adapter = app.choice?.let { listOfNotNull(name(it), app.adapterInfo?.elmVersion?.ifEmpty { null }).joinToString(", ") }.orEmpty()
    val layout = app.definition.ecu(ValueIds.BATTERY_ECU)?.layout(app.layouts[ValueIds.BATTERY_ECU])?.let { textOf(it.name) }
        ?: stringResource(R.string.diag_type_unknown)
    if (includesVin) Demand(remember { setOf(ValueIds.VIN) })
    Sheet(stringResource(R.string.battery_report), onDismiss) {
        SheetText(stringResource(R.string.battery_report_help), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(includesVin, role = Role.Switch, onValueChange = { includesVin = it })
                .padding(horizontal = 4.dp),
            Arrangement.spacedBy(16.dp),
            Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.battery_report_vin))
                val vin = shown(ValueIds.VIN)
                if (includesVin) {
                    Text(
                        if (vin is Shown.Missing) stringResource(vin.reason) else vin.text,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Switch(includesVin, onCheckedChange = null)
        }
        MainButton(
            onClick = {
                val text = BatteryReport(app.values, app.layouts, app.variant, formatter, words).text(
                    date = Instant.now(),
                    appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    adapter = adapter,
                    layoutName = layout,
                    vin = if (includesVin) app.signals[ValueIds.VIN].text else null,
                    isDemo = app.isDemo,
                    signals = { app.signals[it].value },
                )
                context.shareText(title, text)
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.share)) }
    }
}
