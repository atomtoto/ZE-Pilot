package com.atom.zepilot.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.atom.zepilot.BuildConfig
import com.atom.zepilot.R
import com.atom.zepilot.core.RefreshRate
import com.atom.zepilot.core.SourceReference
import com.atom.zepilot.model.DistanceUnit
import com.atom.zepilot.model.TemperatureUnit
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.components.SectionTitle

private const val SOURCE_CODE = "https://github.com/atomtoto/ZE-Pilot"

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onSources: () -> Unit,
    onAboutMe: () -> Unit,
    onFeedback: () -> Unit,
    onSupport: () -> Unit,
) {
    val app = LocalApp.current
    val settings = app.settings
    DetailScreen(stringResource(R.string.settings), onBack) {
        section(R.string.set_van) {
            CardColumn { VanChoice() }
            Note(stringResource(R.string.set_van_help))
        }
        section(R.string.set_connection) {
            CardColumn {
                SwitchRow(
                    stringResource(R.string.set_auto), stringResource(R.string.set_auto_help),
                    settings.connectsAutomatically,
                ) { settings.connectsAutomatically = it }
                ChoiceRow(
                    stringResource(R.string.set_rate),
                    listOf(
                        RefreshRate.NORMAL to stringResource(R.string.set_rate_normal),
                        RefreshRate.SLOW to stringResource(R.string.set_rate_slow),
                    ),
                    settings.refreshRate,
                    help = stringResource(R.string.set_rate_help),
                ) { app.change(it) }
            }
        }
        section(R.string.set_display) {
            CardColumn {
                ChoiceRow(
                    stringResource(R.string.set_distance),
                    listOf(
                        DistanceUnit.KILOMETRES to stringResource(R.string.set_km),
                        DistanceUnit.MILES to stringResource(R.string.set_miles),
                    ),
                    settings.distanceUnit,
                ) { settings.distanceUnit = it }
                ChoiceRow(
                    stringResource(R.string.set_temperature),
                    listOf(
                        TemperatureUnit.CELSIUS to stringResource(R.string.set_celsius),
                        TemperatureUnit.FAHRENHEIT to stringResource(R.string.set_fahrenheit),
                    ),
                    settings.temperatureUnit,
                ) { settings.temperatureUnit = it }
                SwitchRow(
                    stringResource(R.string.set_awake), stringResource(R.string.set_awake_help),
                    settings.keepsScreenOn,
                ) { settings.keepsScreenOn = it }
            }
        }
        section(R.string.set_icon) {
            IconPicker()
            Note(stringResource(R.string.set_icon_android_note))
        }
        item(key = "atom") {
            CardColumn {
                InfoRow(stringResource(R.string.atom_about_title), icon = R.drawable.ic_person, onClick = onAboutMe)
                InfoRow(stringResource(R.string.set_feedback), icon = R.drawable.ic_chat, onClick = onFeedback)
                InfoRow(stringResource(R.string.atom_support_title), icon = R.drawable.ic_favorite, onClick = onSupport)
            }
        }
        section(R.string.set_about) { About(onSources) }
    }
}

private fun LazyListScope.section(title: Int, content: @Composable () -> Unit) {
    item(key = title) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(stringResource(title))
            content()
        }
    }
}

/** The versions of the van, one of which is the owner's. */
@Composable
fun VanChoice() {
    val app = LocalApp.current
    Column(Modifier.selectableGroup()) {
        for (variant in app.definition.variants) {
            val isSelected = variant.id == app.variant.id
            InfoRow(
                variant.name,
                Modifier.selectable(isSelected, role = Role.RadioButton) { app.change(variant) },
                supporting = when (variant.id) {
                    "ze33" -> stringResource(R.string.welcome_ze33_help)
                    "ze22" -> stringResource(R.string.welcome_ze22_help)
                    else -> variant.years
                },
                trailing = { RadioButton(isSelected, onClick = null) },
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, help: String, isOn: Boolean, onChange: (Boolean) -> Unit) {
    InfoRow(
        title,
        Modifier.toggleable(isOn, role = Role.Switch, onValueChange = onChange),
        supporting = help,
        trailing = { Switch(isOn, onCheckedChange = null) },
    )
}

/** A setting with a few values, chosen in a dialog. */
@Composable
private fun <T> ChoiceRow(
    title: String,
    choices: List<Pair<T, String>>,
    selected: T,
    help: String? = null,
    onChoose: (T) -> Unit,
) {
    var isOpen by remember { mutableStateOf(false) }
    InfoRow(title, supporting = choices.firstOrNull { it.first == selected }?.second, trailing = {}, onClick = { isOpen = true })
    if (!isOpen) return
    AlertDialog(
        onDismissRequest = { isOpen = false },
        confirmButton = { TextButton({ isOpen = false }) { Text(stringResource(R.string.cancel)) } },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                for ((choice, name) in choices) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(choice == selected, role = Role.RadioButton) {
                            onChoose(choice)
                            isOpen = false
                        },
                        Arrangement.spacedBy(16.dp),
                        Alignment.CenterVertically,
                    ) {
                        RadioButton(choice == selected, onClick = null)
                        Text(name)
                    }
                }
                if (help != null) Note(help, Modifier.padding(top = 8.dp), inset = 0.dp)
            }
        },
    )
}

@Composable
private fun About(onSources: () -> Unit) {
    val links = LocalUriHandler.current
    CardColumn {
        InfoRow(stringResource(R.string.set_version), supporting = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        InfoRow(
            stringResource(R.string.set_source), icon = R.drawable.ic_open_in_new,
            supporting = SOURCE_CODE.removePrefix("https://"), trailing = {}, onClick = { links.openUri(SOURCE_CODE) },
        )
        InfoRow(
            stringResource(R.string.set_data), icon = R.drawable.ic_info,
            supporting = stringResource(R.string.set_data_help), onClick = onSources,
        )
        InfoRow(
            stringResource(R.string.set_privacy_title), icon = R.drawable.ic_health_and_safety,
            supporting = stringResource(R.string.set_privacy),
        )
    }
    Note(stringResource(R.string.set_independent))
}

/** Who published what the app knows. */
@Composable
fun SourcesScreen(onBack: () -> Unit) {
    val app = LocalApp.current
    DetailScreen(stringResource(R.string.set_data), onBack) {
        item(key = "help") { Note(stringResource(R.string.set_data_help)) }
        section(R.string.set_data_van) { Sources(app.definition.sources) }
        section(R.string.set_data_adapters) { Sources(app.adapters.sources) }
    }
}

@Composable
private fun Sources(sources: List<SourceReference>) {
    val links = LocalUriHandler.current
    CardColumn {
        for (source in sources) {
            InfoRow(
                source.title, icon = R.drawable.ic_open_in_new,
                supporting = source.url.removePrefix("https://"), trailing = {}, onClick = { links.openUri(source.url) },
            )
        }
    }
}
