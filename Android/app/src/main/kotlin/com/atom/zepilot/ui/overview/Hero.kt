package com.atom.zepilot.ui.overview

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.ConnectionState
import com.atom.zepilot.core.SignalIds
import com.atom.zepilot.core.VehicleActivity
import com.atom.zepilot.model.ValueIds
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.MainButton
import com.atom.zepilot.ui.components.NO_VALUE
import com.atom.zepilot.ui.components.shown
import com.atom.zepilot.ui.explain
import com.atom.zepilot.ui.icon
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.theme.appColors
import com.atom.zepilot.ui.theme.tabular

/** The van, and the first thing to know: its charge, or how to get to it. */
@Composable
fun Hero(onConnect: () -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.appColors.hero),
    ) {
        // The figures take little more room with the largest text: past a point, they still fit beside the van.
        if (maxWidth >= 560.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)) {
            Row(Modifier.padding(28.dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
                Van(Modifier.weight(1f))
                HeroContent(onConnect, Modifier.weight(1f))
            }
        } else {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                Van(Modifier.widthIn(max = 340.dp).fillMaxWidth(0.8f))
                HeroContent(onConnect, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Van(modifier: Modifier) {
    Image(painterResource(R.drawable.van), contentDescription = null, modifier = modifier, contentScale = ContentScale.FillWidth)
}

@Composable
private fun HeroContent(onConnect: () -> Unit, modifier: Modifier) {
    val app = LocalApp.current
    when (val state = app.connection) {
        ConnectionState.Disconnected -> HeroMessage(
            stringResource(R.string.overview_connect_title),
            stringResource(R.string.overview_connect_text),
            modifier,
        ) { MainButton(onConnect) { Text(stringResource(R.string.connect)) } }
        is ConnectionState.Connecting -> Column(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text(stringResource(state.step.label), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            TextButton(app::disconnect) { Text(stringResource(R.string.cancel)) }
        }
        is ConnectionState.Failed -> {
            val explanation = explain(state.failure, app.problem)
            HeroMessage(explanation.title, explanation.help, modifier, R.drawable.ic_error) {
                MainButton(app::reconnect) { Text(stringResource(R.string.retry)) }
                TextButton(onConnect) { Text(stringResource(R.string.connection)) }
            }
        }
        ConnectionState.VehicleAsleep -> HeroMessage(
            stringResource(R.string.asleep_title),
            stringResource(R.string.asleep_help),
            modifier,
            R.drawable.ic_bedtime,
        )
        is ConnectionState.Connected, is ConnectionState.Reconnecting -> ChargeFigures(modifier)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroMessage(
    title: String,
    text: String,
    modifier: Modifier,
    @DrawableRes icon: Int? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    Column(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        if (icon != null) Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(32.dp))
        Text(
            title,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        if (actions != null) {
            FlowRow(
                Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = { actions() },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChargeFigures(modifier: Modifier) {
    val app = LocalApp.current
    val formatter = LocalFormatter.current
    val soc = app.signals[SignalIds.BATTERY_SOC].value
    val charge = soc?.let { formatter.quantity(it, "%").text } ?: NO_VALUE
    Column(modifier, Arrangement.spacedBy(12.dp)) {
        ActivityLine()
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.Bottom,
        ) {
            Figure(stringResource(R.string.charge_level), charge, MaterialTheme.typography.displayLarge)
            Figure(stringResource(R.string.range), shown(ValueIds.RANGE).text, MaterialTheme.typography.headlineMedium)
        }
        LinearProgressIndicator(
            progress = { ((soc ?: 0.0) / 100).toFloat().coerceIn(0f, 1f) },
            // The number above says the same.
            modifier = Modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics { },
            color = if (app.activity == VehicleActivity.CHARGING) {
                MaterialTheme.colorScheme.tertiary
            } else {
                MaterialTheme.appColors.line
            },
            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun Figure(name: String, value: String, style: TextStyle) {
    Column(Modifier.semantics(mergeDescendants = true) { }) {
        Text(name, style = MaterialTheme.typography.labelLarge)
        Text(value, style = style.tabular(), softWrap = false)
    }
}

/** What the van is doing, or that its answers are awaited. */
@Composable
private fun ActivityLine() {
    val app = LocalApp.current
    val state = app.connection
    val isReconnecting = state is ConnectionState.Reconnecting
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painterResource(if (isReconnecting) icon(state, app.choice) else app.activity.icon),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = if (app.activity == VehicleActivity.CHARGING) {
                MaterialTheme.colorScheme.tertiary
            } else {
                MaterialTheme.colorScheme.primary
            },
        )
        Text(
            if (isReconnecting) label(state) else stringResource(app.activity.label),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}
