package com.atom.zepilot.ui.overview

import androidx.annotation.DrawableRes
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.atom.zepilot.R
import com.atom.zepilot.core.DerivedValues
import com.atom.zepilot.core.SignalIds
import com.atom.zepilot.model.KeyValues
import com.atom.zepilot.model.ValueCategory
import com.atom.zepilot.model.ValueIds
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.Demand
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.components.TabScreen
import com.atom.zepilot.ui.components.TileGrid
import com.atom.zepilot.ui.components.ValueTile
import com.atom.zepilot.ui.icon
import com.atom.zepilot.ui.label

private val WANTED = KeyValues.ALL + CHARGING_VALUES + setOf(SignalIds.BATTERY_SOC, ValueIds.RANGE, DerivedValues.POWER)

@Composable
fun OverviewScreen(
    onConnection: () -> Unit,
    onSettings: () -> Unit,
    onValue: (String) -> Unit,
    onCategory: (ValueCategory) -> Unit,
    onAllValues: () -> Unit,
) {
    val app = LocalApp.current
    Demand(WANTED)
    TabScreen(
        title = stringResource(R.string.tab_overview),
        onConnection = onConnection,
        namesAdapter = true,
        actions = {
            if (app.isConnected && !app.recorder.isRecording) {
                IconButton(app::startRecording) {
                    Icon(painterResource(R.drawable.ic_radio_button_checked), stringResource(R.string.rec_start))
                }
            }
            IconButton(onSettings) {
                Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
            }
        },
    ) {
        item(key = "hero") { Hero(onConnection) }
        if (app.isLive) {
            if (app.isPluggedIn) item(key = "charging") { ChargingCard(onValue) }
            item(key = "power") { PowerCard { onValue(DerivedValues.POWER) } }
            item(key = "keyTitle") { SectionTitle(stringResource(R.string.overview_values)) }
            item(key = "keyValues") { KeyValueTiles(onValue) }
        }
        item(key = "allTitle") { SectionTitle(stringResource(R.string.overview_more)) }
        item(key = "allValues") { Categories(onCategory, onAllValues) }
    }
}

@Composable
private fun KeyValueTiles(onValue: (String) -> Unit) {
    val app = LocalApp.current
    val ids = KeyValues.choose(app.activity, app.isVanKnown) { app.signals[it].hasAnswered }
    TileGrid(ids.mapNotNull { app.values[it] }) { info, modifier ->
        ValueTile(info, tileIcon(info.id), modifier) { onValue(info.id) }
    }
}

@DrawableRes
private fun tileIcon(id: String): Int = when (id) {
    SignalIds.SPEED -> R.drawable.ic_speed
    ValueIds.ENERGY -> R.drawable.ic_battery_full
    ValueIds.HEALTH -> R.drawable.ic_health_and_safety
    SignalIds.BATTERY_TEMPERATURE -> R.drawable.ic_device_thermostat
    ValueIds.LOW_VOLTAGE -> R.drawable.ic_power
    SignalIds.ODOMETER, ValueIds.MOTOR_ODOMETER -> R.drawable.ic_route
    ValueIds.MOTOR_TEMPERATURE -> R.drawable.ic_electrical_services
    ValueIds.INVERTER_TEMPERATURE -> R.drawable.ic_memory
    ValueIds.OUTSIDE -> R.drawable.ic_thermostat
    else -> R.drawable.ic_eco
}

@Composable
private fun Categories(onCategory: (ValueCategory) -> Unit, onAllValues: () -> Unit) {
    CardColumn {
        InfoRow(stringResource(R.string.search), icon = R.drawable.ic_search, onClick = onAllValues)
        for (category in ValueCategory.entries) {
            InfoRow(stringResource(category.label), icon = category.icon, onClick = { onCategory(category) })
        }
    }
}
