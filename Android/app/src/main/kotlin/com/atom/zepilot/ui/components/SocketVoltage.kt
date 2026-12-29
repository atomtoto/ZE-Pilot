package com.atom.zepilot.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import com.atom.zepilot.R
import com.atom.zepilot.model.VanAnswer
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/** The voltage the adapter measures at the socket, read again while it is on screen. The van is not asked. */
@Composable
fun SocketVoltageRow() {
    val app = LocalApp.current
    val voltage by produceState<Double?>(null, app, app.isLive) {
        value = null
        while (app.isLive) {
            value = (app.ask { it.readVoltage() } as? VanAnswer.Success)?.value
            delay(5.seconds)
        }
    }
    voltage?.let {
        FactRow(stringResource(R.string.adapter_voltage), LocalFormatter.current.quantity(it, "V", decimals = 1).text)
    }
}
