package com.atom.zepilot.ui.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.SignalIds
import com.atom.zepilot.core.VehicleActivity
import com.atom.zepilot.model.AppModel
import com.atom.zepilot.model.ValueIds
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.FigureRow
import com.atom.zepilot.ui.components.name
import com.atom.zepilot.ui.components.shown

/** What the charging card needs to know, and whether it is there at all. */
internal val CHARGING_VALUES = setOf(
    SignalIds.CHARGE_MODE, SignalIds.CHARGE_STATUS, ValueIds.PLUG,
    ValueIds.MAINS_POWER, ValueIds.TIME_LEFT, ValueIds.PILOT_CURRENT,
)

/** States of the definition in which a cable is in the socket. */
private val PLUGGED = setOf(2.0, 4.0, 6.0)

internal val AppModel.isPluggedIn: Boolean
    get() = activity == VehicleActivity.CHARGING || signals[ValueIds.PLUG].value in PLUGGED

/** The charge under way, or the cable that waits for one. */
@Composable
internal fun ChargingCard(onValue: (String) -> Unit) {
    val app = LocalApp.current
    val formatter = LocalFormatter.current
    val isCharging = app.activity == VehicleActivity.CHARGING
    val status = shown(SignalIds.CHARGE_STATUS).quantity ?: shown(SignalIds.CHARGE_MODE).quantity
    val timeLeft = shown(ValueIds.TIME_LEFT).quantity
    val title = stringResource(if (isCharging) R.string.charging_title else R.string.plugged_title)
    CardColumn {
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (isCharging) R.drawable.ic_bolt else R.drawable.ic_cable),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = if (isCharging) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
            )
            Column {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                // The mode of the charge is sometimes the title once more.
                if (status != null && status.text != title) {
                    Text(
                        status.text,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (timeLeft != null) {
            Text(
                stringResource(R.string.charging_time_left, timeLeft.text),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        for (id in listOf(ValueIds.MAINS_POWER, ValueIds.PILOT_CURRENT)) {
            val value = shown(id).quantity
            if (value != null) FigureRow(name(checkNotNull(app.values[id])), value.text, onClick = { onValue(id) })
        }
        app.chargedEnergy?.let {
            FigureRow(
                stringResource(R.string.charging_added),
                formatter.quantity(it, "kWh", decimals = 2).text,
                reason = stringResource(R.string.charging_added_note),
            )
        }
    }
}
