package com.atom.zepilot.ui.connection

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.atom.zepilot.R
import com.atom.zepilot.core.AdapterNames
import com.atom.zepilot.model.AdapterChoice
import com.atom.zepilot.model.FoundAdapters
import com.atom.zepilot.model.FoundDevice
import com.atom.zepilot.transport.BluetoothAvailability
import com.atom.zepilot.transport.BluetoothRadio
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.ExpandIcon
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.MainButton
import com.atom.zepilot.ui.components.Message
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.components.SocketPhotoDialog
import com.atom.zepilot.ui.explainDenial
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The adapters around, or what keeps the phone from finding them. */
@Composable
internal fun BluetoothChoices(radio: BluetoothRadio) {
    val availability by radio.availability.collectAsStateWithLifecycle()
    LifecycleResumeEffect(radio) {
        // The owner may come back from the settings.
        radio.refresh()
        onPauseOrDispose { }
    }
    CardColumn {
        when (availability) {
            BluetoothAvailability.READY -> FoundDevices(radio)
            BluetoothAvailability.MISSING -> Message(
                R.drawable.ic_bluetooth,
                stringResource(R.string.fail_bluetooth_missing),
                text = stringResource(R.string.fail_bluetooth_missing_help),
            )
            BluetoothAvailability.OFF -> BluetoothOff()
            BluetoothAvailability.DENIED -> PermissionNeeded(radio)
            BluetoothAvailability.LOCATION_OFF -> LocationOff()
        }
    }
    if (availability == BluetoothAvailability.READY) Note(stringResource(R.string.connect_no_pairing))
}

@Composable
private fun BluetoothOff() {
    // The answer comes back as a change of availability.
    val request = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    Message(
        R.drawable.ic_bluetooth,
        stringResource(R.string.fail_bluetooth_off),
        text = stringResource(R.string.fail_bluetooth_off_help),
    ) {
        MainButton({ request.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }) {
            Text(stringResource(R.string.turn_on_bluetooth))
        }
    }
}

@Composable
private fun LocationOff() {
    val context = LocalContext.current
    Message(
        R.drawable.ic_bluetooth,
        stringResource(R.string.fail_location_off),
        text = stringResource(R.string.fail_location_off_help),
    ) {
        MainButton({ context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) {
            Text(stringResource(R.string.open_settings))
        }
    }
}

/** Asked for once by itself. After two refusals the system no longer asks: only its settings help. */
@Composable
private fun PermissionNeeded(radio: BluetoothRadio) {
    val settings = LocalApp.current.settings
    val context = LocalContext.current
    val activity = LocalActivity.current

    fun wouldAsk() = !settings.hasAskedForBluetooth ||
        BluetoothRadio.PERMISSIONS.any { activity?.shouldShowRequestPermissionRationale(it) == true }

    // The system does not tell when its answer changes: it is asked again after each refusal.
    var canAsk by remember { mutableStateOf(wouldAsk()) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        settings.hasAskedForBluetooth = true
        canAsk = wouldAsk()
        radio.refresh()
    }
    LaunchedEffect(Unit) {
        if (!settings.hasAskedForBluetooth) request.launch(BluetoothRadio.PERMISSIONS.toTypedArray())
    }
    LifecycleResumeEffect(Unit) {
        canAsk = wouldAsk()
        onPauseOrDispose { }
    }
    val explanation = explainDenial()
    Message(R.drawable.ic_bluetooth, explanation.title, text = explanation.help) {
        if (canAsk) {
            MainButton({ request.launch(BluetoothRadio.PERMISSIONS.toTypedArray()) }) { Text(stringResource(R.string.allow)) }
        } else {
            MainButton({ context.openAppSettings() }) { Text(stringResource(R.string.open_settings)) }
        }
    }
}

private fun Context.openAppSettings() = startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
)

@Composable
private fun FoundDevices(radio: BluetoothRadio) {
    val app = LocalApp.current
    val found = rememberFoundAdapters(radio, app.adapters.names)
    var showsOthers by rememberSaveable { mutableStateOf(false) }
    var showsSocketPhoto by rememberSaveable { mutableStateOf(false) }
    LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp))
    if (found.adapters.isEmpty()) {
        InfoRow(
            stringResource(if (found.others.isEmpty()) R.string.connect_searching else R.string.connect_none),
            icon = R.drawable.ic_bluetooth,
            supporting = stringResource(R.string.connect_none_help),
        )
        // In line with the text of the row.
        TextButton({ showsSocketPhoto = true }, Modifier.padding(start = 44.dp)) { Text(stringResource(R.string.connect_none_photo)) }
    }
    // Not with the link: it goes away as soon as an adapter is found.
    if (showsSocketPhoto) SocketPhotoDialog(onDismiss = { showsSocketPhoto = false })
    for (device in found.adapters) DeviceRow(device)
    if (found.others.isNotEmpty()) {
        InfoRow(
            "${stringResource(R.string.connect_other_devices)} (${found.others.size})",
            icon = R.drawable.ic_help,
            supporting = stringResource(R.string.connect_other_devices_help),
            trailing = { ExpandIcon(showsOthers) },
            onClick = { showsOthers = !showsOthers },
        )
        if (showsOthers) for (device in found.others) DeviceRow(device)
    }
}

@Composable
private fun DeviceRow(device: FoundDevice) {
    val app = LocalApp.current
    InfoRow(
        device.name ?: stringResource(R.string.connect_unnamed),
        icon = R.drawable.ic_bluetooth,
        supporting = stringResource(R.string.connect_signal, device.signal),
        onClick = { app.connect(AdapterChoice.Bluetooth(device.address, device.name)) },
    )
}

/** Scans while the caller is on screen, and only then. */
@Composable
private fun rememberFoundAdapters(radio: BluetoothRadio, names: AdapterNames): FoundAdapters {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val found by produceState(FoundAdapters(), radio, names, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val devices = linkedMapOf<String, FoundDevice>()
            coroutineScope {
                launch {
                    while (true) {
                        delay(UPDATE_PERIOD)
                        value = FoundAdapters.sort(devices.values, names)
                    }
                }
                while (true) {
                    try {
                        radio.scan().collect { device ->
                            // A device does not say its name each time.
                            devices[device.address] = device.copy(name = device.name ?: devices[device.address]?.name)
                        }
                    } catch (_: IOException) {
                        // Android refuses a scan that comes too soon after others.
                    }
                    delay(RETRY_DELAY)
                }
            }
        }
    }
    return found
}

/** Signals change many times a second: the list would never hold still. */
private val UPDATE_PERIOD = 1.seconds
private val RETRY_DELAY = 6.seconds
