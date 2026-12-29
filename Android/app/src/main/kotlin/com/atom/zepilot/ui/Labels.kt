package com.atom.zepilot.ui

import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.atom.zepilot.R
import com.atom.zepilot.core.ConnectionFailure
import com.atom.zepilot.core.ConnectionState
import com.atom.zepilot.core.ConnectionStep
import com.atom.zepilot.core.EvidenceLevel
import com.atom.zepilot.core.FaultStatusBit
import com.atom.zepilot.core.NegativeCode
import com.atom.zepilot.core.SimulatedScenario
import com.atom.zepilot.core.VehicleActivity
import com.atom.zepilot.model.AdapterChoice
import com.atom.zepilot.model.LinkProblem
import com.atom.zepilot.model.ValueCategory
import com.atom.zepilot.model.VanProblem

// The words and symbols of the engine's states, in one place.

@get:StringRes
val VehicleActivity.label: Int
    get() = when (this) {
        VehicleActivity.CHARGING -> R.string.activity_charging
        VehicleActivity.DRIVING -> R.string.activity_driving
        VehicleActivity.READY -> R.string.activity_ready
        VehicleActivity.PARKED -> R.string.activity_parked
        VehicleActivity.UNKNOWN -> R.string.activity_unknown
    }

@get:DrawableRes
val VehicleActivity.icon: Int
    get() = when (this) {
        VehicleActivity.CHARGING -> R.drawable.ic_bolt
        VehicleActivity.DRIVING -> R.drawable.ic_directions_car
        VehicleActivity.READY -> R.drawable.ic_check_circle
        VehicleActivity.PARKED -> R.drawable.ic_electric_car
        VehicleActivity.UNKNOWN -> R.drawable.ic_history
    }

@get:StringRes
val SimulatedScenario.label: Int
    get() = when (this) {
        SimulatedScenario.DRIVING -> R.string.connect_demo_driving
        SimulatedScenario.CHARGING -> R.string.connect_demo_charging
        SimulatedScenario.PARKED -> R.string.connect_demo_parked
        SimulatedScenario.ASLEEP -> R.string.connect_demo_asleep
    }

@get:DrawableRes
val SimulatedScenario.icon: Int
    get() = when (this) {
        SimulatedScenario.DRIVING -> R.drawable.ic_directions_car
        SimulatedScenario.CHARGING -> R.drawable.ic_bolt
        SimulatedScenario.PARKED -> R.drawable.ic_electric_car
        SimulatedScenario.ASLEEP -> R.drawable.ic_bedtime
    }

@get:StringRes
val ConnectionStep.label: Int
    get() = when (this) {
        ConnectionStep.OPENING -> R.string.step_opening
        ConnectionStep.IDENTIFYING_ADAPTER -> R.string.step_identifying
        ConnectionStep.LOOKING_FOR_VAN -> R.string.step_van
    }

@Composable
fun label(state: ConnectionState): String = when (state) {
    ConnectionState.Disconnected -> stringResource(R.string.state_disconnected)
    is ConnectionState.Connecting -> stringResource(R.string.state_connecting)
    is ConnectionState.Connected -> stringResource(R.string.state_connected)
    ConnectionState.VehicleAsleep -> stringResource(R.string.state_asleep)
    is ConnectionState.Reconnecting -> stringResource(R.string.state_reconnecting, state.attempt)
    is ConnectionState.Failed -> stringResource(R.string.state_failed)
}

@DrawableRes
fun icon(state: ConnectionState, choice: AdapterChoice?): Int = when (state) {
    ConnectionState.Disconnected -> R.drawable.ic_link_off
    is ConnectionState.Connecting, is ConnectionState.Reconnecting -> R.drawable.ic_refresh
    is ConnectionState.Connected -> choice?.icon ?: R.drawable.ic_check_circle
    ConnectionState.VehicleAsleep -> R.drawable.ic_bedtime
    is ConnectionState.Failed -> R.drawable.ic_error
}

@get:DrawableRes
val AdapterChoice.icon: Int
    get() = when (this) {
        is AdapterChoice.Bluetooth -> R.drawable.ic_bluetooth
        is AdapterChoice.Wifi -> R.drawable.ic_wifi
        is AdapterChoice.Demo -> R.drawable.ic_science
    }

/** How the adapter is reached. */
@get:StringRes
val AdapterChoice.linkLabel: Int
    get() = when (this) {
        is AdapterChoice.Bluetooth -> R.string.connect_bluetooth
        is AdapterChoice.Wifi -> R.string.connect_wifi
        is AdapterChoice.Demo -> R.string.connect_demo
    }

@Composable
fun name(choice: AdapterChoice): String = choice.name ?: when (choice) {
    is AdapterChoice.Bluetooth -> stringResource(R.string.connect_unnamed)
    is AdapterChoice.Wifi -> "${choice.host}:${choice.port}"
    is AdapterChoice.Demo -> stringResource(choice.scenario.label)
}

/** What went wrong, and what the owner can do about it. */
data class Explanation(val title: String, val help: String)

@Composable
fun explain(failure: ConnectionFailure, problem: LinkProblem?): Explanation = when (problem) {
    LinkProblem.BluetoothOff -> explanation(R.string.fail_bluetooth_off, R.string.fail_bluetooth_off_help)
    LinkProblem.BluetoothDenied -> explainDenial()
    LinkProblem.LocationOff -> explanation(R.string.fail_location_off, R.string.fail_location_off_help)
    LinkProblem.BluetoothMissing -> explanation(R.string.fail_bluetooth_missing, R.string.fail_bluetooth_missing_help)
    LinkProblem.NotAnAdapter -> explanation(R.string.fail_not_adapter, R.string.fail_not_adapter_help)
    is LinkProblem.WifiUnreachable ->
        Explanation(stringResource(R.string.fail_wifi, problem.address), stringResource(R.string.fail_wifi_help))
    null -> when (failure) {
        is ConnectionFailure.Transport, ConnectionFailure.AdapterSilent ->
            explanation(R.string.fail_silent, R.string.fail_silent_help)
        is ConnectionFailure.AdapterUnsupported -> Explanation(
            stringResource(R.string.fail_unsupported),
            stringResource(R.string.fail_unsupported_help, failure.command),
        )
        ConnectionFailure.Lost -> explanation(R.string.fail_lost, R.string.fail_lost_help)
    }
}

/** The permission that finds Bluetooth devices is the one for the location on Android 11 and older. */
@Composable
fun explainDenial(): Explanation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    explanation(R.string.fail_bluetooth_denied, R.string.fail_bluetooth_denied_help)
} else {
    explanation(R.string.fail_location_denied, R.string.fail_location_denied_help)
}

@Composable
private fun explanation(@StringRes title: Int, @StringRes help: Int) =
    Explanation(stringResource(title), stringResource(help))

@get:StringRes
val VanProblem.label: Int
    get() = when (this) {
        VanProblem.LOST -> R.string.fail_lost
        VanProblem.ASLEEP -> R.string.asleep_title
        VanProblem.NO_ANSWER -> R.string.diag_no_answer
        VanProblem.INTERRUPTED -> R.string.state_paused
    }

@get:StringRes
val ValueCategory.label: Int
    get() = when (this) {
        ValueCategory.DRIVING -> R.string.category_driving
        ValueCategory.CHARGING -> R.string.category_charging
        ValueCategory.MOTOR -> R.string.category_motor
        ValueCategory.CLIMATE -> R.string.category_climate
        ValueCategory.LOW_VOLTAGE -> R.string.category_low_voltage
        ValueCategory.BODY -> R.string.category_body
        ValueCategory.BATTERY -> R.string.category_battery
        ValueCategory.HISTORY -> R.string.category_history
        ValueCategory.IDENTITY -> R.string.category_identity
    }

@get:DrawableRes
val ValueCategory.icon: Int
    get() = when (this) {
        ValueCategory.DRIVING -> R.drawable.ic_speed
        ValueCategory.CHARGING -> R.drawable.ic_cable
        ValueCategory.MOTOR -> R.drawable.ic_electrical_services
        ValueCategory.CLIMATE -> R.drawable.ic_ac_unit
        ValueCategory.LOW_VOLTAGE -> R.drawable.ic_power
        ValueCategory.BODY -> R.drawable.ic_door_open
        ValueCategory.BATTERY -> R.drawable.ic_battery_full
        ValueCategory.HISTORY -> R.drawable.ic_history
        ValueCategory.IDENTITY -> R.drawable.ic_badge
    }

/** How well a value is known. Null means that nothing is known for this van. */
@get:DrawableRes
val EvidenceLevel?.icon: Int
    get() = when (this) {
        EvidenceLevel.CONFIRMED -> R.drawable.ic_check_circle
        EvidenceLevel.SEEN -> R.drawable.ic_info
        EvidenceLevel.PUBLISHED -> R.drawable.ic_help
        null -> R.drawable.ic_error
    }

@Composable
fun label(evidence: EvidenceLevel?, variantName: String): String = when (evidence) {
    EvidenceLevel.CONFIRMED -> stringResource(R.string.evidence_confirmed, variantName)
    EvidenceLevel.SEEN -> stringResource(R.string.evidence_seen, variantName)
    EvidenceLevel.PUBLISHED -> stringResource(R.string.evidence_published)
    null -> stringResource(R.string.evidence_none, variantName)
}

@get:StringRes
val EvidenceLevel.help: Int
    get() = when (this) {
        EvidenceLevel.CONFIRMED -> R.string.evidence_confirmed_help
        EvidenceLevel.SEEN -> R.string.evidence_seen_help
        EvidenceLevel.PUBLISHED -> R.string.evidence_published_help
    }

/** The code of the standard, and its name there when it has one: the words a search finds. */
val NegativeCode.label: String
    get() = "0x%02X".format(value).let { code -> name?.let { "$code $it" } ?: code }

val FaultStatusBit.label: Int
    @StringRes get() = when (this) {
        FaultStatusBit.TEST_FAILED -> R.string.diag_status_test_failed
        FaultStatusBit.TEST_FAILED_THIS_CYCLE -> R.string.diag_status_test_failed_this_cycle
        FaultStatusBit.PENDING -> R.string.diag_status_pending
        FaultStatusBit.CONFIRMED -> R.string.diag_status_confirmed
        FaultStatusBit.NOT_COMPLETED_SINCE_CLEAR -> R.string.diag_status_not_completed_since_clear
        FaultStatusBit.FAILED_SINCE_CLEAR -> R.string.diag_status_failed_since_clear
        FaultStatusBit.NOT_COMPLETED_THIS_CYCLE -> R.string.diag_status_not_completed_this_cycle
        FaultStatusBit.WARNING_INDICATOR -> R.string.diag_status_warning_indicator
    }
