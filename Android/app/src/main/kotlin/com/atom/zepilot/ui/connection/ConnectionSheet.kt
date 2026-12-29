package com.atom.zepilot.ui.connection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.ConnectionState
import com.atom.zepilot.core.ConnectionStep
import com.atom.zepilot.core.SimulatedScenario
import com.atom.zepilot.core.WifiProfile
import com.atom.zepilot.model.AdapterChoice
import com.atom.zepilot.model.WifiAddress
import com.atom.zepilot.transport.BluetoothRadio
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.Chevron
import com.atom.zepilot.ui.components.DemoBadge
import com.atom.zepilot.ui.components.ExpandIcon
import com.atom.zepilot.ui.components.FactRow
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.MainButton
import com.atom.zepilot.ui.components.Message
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.components.Sheet
import com.atom.zepilot.ui.components.SocketVoltageRow
import com.atom.zepilot.ui.explain
import com.atom.zepilot.ui.icon
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.linkLabel
import com.atom.zepilot.ui.name
import com.atom.zepilot.ui.textOf

/** The most telling first. */
private val SCENARIOS = listOf(
    SimulatedScenario.DRIVING, SimulatedScenario.CHARGING, SimulatedScenario.PARKED, SimulatedScenario.ASLEEP,
)

/** Chooses what to connect to, follows the connection, and ends it. */
@Composable
fun ConnectionSheet(radio: BluetoothRadio, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val state = app.connection
    var wasConnecting by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        when (state) {
            is ConnectionState.Connecting -> wasConnecting = true
            // Done: what the owner wants to see now is behind the sheet.
            is ConnectionState.Connected, ConnectionState.VehicleAsleep -> if (wasConnecting) onDismiss()
            else -> wasConnecting = false
        }
    }
    val isOpen = app.isLive
    Sheet(stringResource(if (isOpen) R.string.connection else R.string.connect_title), onDismiss) {
        when (state) {
            is ConnectionState.Connecting -> Connecting(state)
            is ConnectionState.Connected, ConnectionState.VehicleAsleep, is ConnectionState.Reconnecting -> Connected()
            is ConnectionState.Failed -> {
                val explanation = explain(state.failure, app.problem)
                CardColumn {
                    Message(R.drawable.ic_error, explanation.title, text = explanation.help) {
                        MainButton(app::reconnect) { Text(stringResource(R.string.retry)) }
                    }
                }
                Choices(radio)
            }
            ConnectionState.Disconnected -> Choices(radio)
        }
    }
}

@Composable
private fun Connecting(state: ConnectionState.Connecting) {
    val app = LocalApp.current
    app.choice?.let { SectionTitle(name(it)) }
    CardColumn { for (step in ConnectionStep.entries) StepRow(step, state.step) }
    OutlinedButton(app::disconnect, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
}

/** Done, under way or still to come. */
@Composable
private fun StepRow(step: ConnectionStep, current: ConnectionStep) {
    ListItem(
        headlineContent = {
            Text(
                stringResource(step.label),
                if (step == current) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                color = if (step > current) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            )
        },
        leadingContent = {
            when {
                step == current -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                step < current -> Icon(
                    painterResource(R.drawable.ic_check_circle), contentDescription = null, tint = MaterialTheme.colorScheme.tertiary,
                )
                else -> Icon(painterResource(R.drawable.ic_radio_button_unchecked), contentDescription = null)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun Connected() {
    val app = LocalApp.current
    val choice = app.choice ?: return
    CardColumn {
        InfoRow(
            name(choice),
            icon = choice.icon,
            iconTint = MaterialTheme.colorScheme.primary,
            supporting = label(app.connection),
            trailing = { if (app.isDemo) DemoBadge() },
        )
        FactRow(stringResource(R.string.adapter_transport), stringResource(choice.linkLabel))
        app.adapterInfo?.let { info ->
            if (info.elmVersion.isNotEmpty()) FactRow(stringResource(R.string.adapter_firmware), info.elmVersion)
        }
        SocketVoltageRow()
    }
    if (app.connection == ConnectionState.VehicleAsleep) Note(stringResource(R.string.asleep_help))
    MainButton(app::disconnect, Modifier.fillMaxWidth()) { Text(stringResource(R.string.disconnect)) }
    if (app.isDemo) DemoChoices()
}

@Composable
private fun Choices(radio: BluetoothRadio) {
    val app = LocalApp.current
    app.settings.lastAdapter?.let { last ->
        SectionTitle(stringResource(R.string.connect_last))
        CardColumn { InfoRow(name(last), icon = last.icon, onClick = { app.connect(last) }) }
    }
    SectionTitle(stringResource(R.string.connect_bluetooth))
    BluetoothChoices(radio)
    SectionTitle(stringResource(R.string.connect_wifi))
    WifiChoices()
    DemoChoices()
}

/** The simulated vans. The one on screen is marked. */
@Composable
private fun DemoChoices() {
    val app = LocalApp.current
    val current = (app.choice as? AdapterChoice.Demo)?.scenario?.takeIf { app.isLive }
    SectionTitle(stringResource(R.string.connect_demo))
    CardColumn {
        for (scenario in SCENARIOS) {
            val isCurrent = scenario == current
            InfoRow(
                stringResource(scenario.label),
                Modifier.semantics { selected = isCurrent },
                icon = scenario.icon,
                trailing = {
                    if (isCurrent) {
                        Icon(painterResource(R.drawable.ic_check_circle), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    } else {
                        Chevron()
                    }
                },
                onClick = { app.connect(AdapterChoice.Demo(scenario)) },
            )
        }
    }
    Note(stringResource(R.string.connect_demo_help))
}

@Composable
private fun WifiChoices() {
    val app = LocalApp.current
    var isTyping by rememberSaveable { mutableStateOf(false) }
    // Several adapters share an address: it is one choice, whatever their names.
    val places = remember(app) { app.adapters.wifi.groupBy { WifiAddress(it.host, it.port) }.toList() }
    CardColumn {
        for ((address, adapters) in places) {
            InfoRow(
                adapters.map { name(it) }.joinToString(", "),
                icon = R.drawable.ic_wifi,
                supporting = details(address, adapters),
                onClick = { app.connect(AdapterChoice.Wifi(address.host, address.port, adapters.singleOrNull()?.takeIf { it.description == null }?.name)) },
            )
        }
        InfoRow(
            stringResource(R.string.connect_wifi_custom),
            icon = R.drawable.ic_edit,
            trailing = { ExpandIcon(isTyping) },
            onClick = { isTyping = !isTyping },
        )
        if (isTyping) CustomAddress()
    }
    Note(stringResource(R.string.connect_wifi_help))
}

/** For the adapters that the data describes instead of naming them, which changes with the language. */
private val WifiProfile.description: Int?
    get() = when (id) {
        "elm327" -> R.string.connect_wifi_most
        "esp", "subnet-1" -> R.string.connect_wifi_at
        "obdlink-first" -> R.string.connect_wifi_obdlink_first
        else -> null
    }

@Composable
private fun name(adapter: WifiProfile): String = adapter.description?.let { stringResource(it, adapter.host) } ?: adapter.name

@Composable
private fun details(address: WifiAddress, adapters: List<WifiProfile>): String =
    (listOf(address.toString()) + adapters.mapNotNull { it.note }.map { textOf(it) }).joinToString("\n")

@Composable
private fun CustomAddress() {
    val app = LocalApp.current
    val settings = app.settings
    val focus = LocalFocusManager.current
    val host = rememberTextFieldState(settings.customHost)
    val port = rememberTextFieldState(settings.customPort.toString())
    var isRefused by rememberSaveable { mutableStateOf(false) }

    fun connect() {
        val address = WifiAddress.parse(host.text.toString(), port.text.toString())
        isRefused = address == null
        if (address != null) {
            focus.clearFocus()
            settings.customHost = address.host
            settings.customPort = address.port
            app.connect(AdapterChoice.Wifi(address.host, address.port, name = null))
        }
    }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            state = host,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.connect_wifi_host)) },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next,
            ),
            lineLimits = TextFieldLineLimits.SingleLine,
        )
        OutlinedTextField(
            state = port,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.connect_wifi_port)) },
            isError = isRefused,
            supportingText = if (isRefused) ({ Text(stringResource(R.string.connect_wifi_invalid)) }) else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            onKeyboardAction = { connect() },
            lineLimits = TextFieldLineLimits.SingleLine,
        )
        MainButton(::connect, Modifier.fillMaxWidth()) { Text(stringResource(R.string.connect)) }
    }
}
