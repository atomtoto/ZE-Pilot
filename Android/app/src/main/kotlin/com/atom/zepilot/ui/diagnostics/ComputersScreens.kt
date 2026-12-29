package com.atom.zepilot.ui.diagnostics

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.EcuDefinition
import com.atom.zepilot.core.EcuIdentification
import com.atom.zepilot.model.IdentificationsModel
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.FactRow
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.MainButton
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.textOf

/** Every computer of the van, and whether it answered on this connection. */
@Composable
fun ComputersScreen(onBack: () -> Unit, onComputer: (EcuDefinition) -> Unit) {
    val app = LocalApp.current
    DetailScreen(stringResource(R.string.diag_computers), onBack) {
        item {
            CardColumn {
                for (ecu in app.definition.ecus) {
                    val hasAnswered = app.hasAnswered(ecu)
                    val lines = listOfNotNull(
                        "${ecu.tx} / ${ecu.rx}",
                        layoutName(ecu),
                        hasAnswered?.let { stringResource(if (it) R.string.filter_answered else R.string.diag_no_answer) },
                    )
                    InfoRow(
                        textOf(ecu.name),
                        icon = if (hasAnswered == true) R.drawable.ic_check_circle else R.drawable.ic_memory,
                        iconTint = if (hasAnswered == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        supporting = lines.joinToString("\n"),
                        onClick = { onComputer(ecu) },
                    )
                }
            }
        }
    }
}

/** The version found, or that it is none of the known ones. Null until the computer was asked. */
@Composable
private fun layoutName(ecu: EcuDefinition): String? {
    val layouts = LocalApp.current.layouts
    if (ecu.id !in layouts) return null
    return ecu.layout(layouts[ecu.id])?.let { textOf(it.name) } ?: stringResource(R.string.diag_type_unknown)
}

@Composable
fun ComputerScreen(ecu: EcuDefinition, onBack: () -> Unit) {
    val app = LocalApp.current
    val state = app.identifications.state(ecu)
    DetailScreen(textOf(ecu.name), onBack) {
        item(key = "facts") {
            CardColumn {
                FactRow(stringResource(R.string.diag_address), "${ecu.tx} / ${ecu.rx}")
                layoutName(ecu)?.let { FactRow(stringResource(R.string.diag_type), it) }
            }
        }
        item(key = "title") { SectionTitle(stringResource(R.string.category_identity)) }
        item(key = "identification") {
            if (state is IdentificationsModel.State.Known) {
                Fields(state.identification)
            } else {
                CardColumn(padding = 16.dp, spacing = 12.dp) {
                    if (!ecu.identification) {
                        Text(stringResource(R.string.diag_not_offered))
                        return@CardColumn
                    }
                    if (state is IdentificationsModel.State.Failed) {
                        Text(stringResource(state.problem.label), color = MaterialTheme.colorScheme.error)
                    }
                    if (state == IdentificationsModel.State.Reading) {
                        CircularProgressIndicator()
                    } else {
                        MainButton({ app.identifications.read(ecu) }, enabled = app.isConnected) {
                            Text(stringResource(R.string.diag_identify))
                        }
                    }
                    if (!app.isConnected) Text(stringResource(R.string.value_not_connected))
                }
            }
        }
    }
}

@Composable
private fun Fields(identification: EcuIdentification) {
    val fields = LocalApp.current.definition.identification.fields
    CardColumn {
        for (field in fields) {
            val value = identification.fields[field.id] ?: continue
            val name = NAMES[field.id] ?: continue
            FactRow(stringResource(name), value)
        }
    }
}

/** Fields of the identification request, by their id in the definition. */
private val NAMES = mapOf(
    "partNumber" to R.string.diag_part,
    "supplier" to R.string.diag_supplier,
    "hardware" to R.string.diag_hardware,
    "software" to R.string.diag_software,
    "version" to R.string.diag_version,
    "calibration" to R.string.diag_calibration,
)
