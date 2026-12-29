package com.atom.zepilot.transport

import android.content.Context
import com.atom.zepilot.core.AdapterCatalog
import com.atom.zepilot.core.AdapterTransport
import com.atom.zepilot.model.AdapterChoice
import com.atom.zepilot.model.TransportFactory

class AndroidTransports(
    private val context: Context,
    private val radio: BluetoothRadio,
    private val catalog: AdapterCatalog,
) : TransportFactory {
    override fun create(choice: AdapterChoice): AdapterTransport = when (choice) {
        is AdapterChoice.Bluetooth -> BleTransport(context, radio, catalog, choice)
        is AdapterChoice.Wifi -> TcpTransport(context, choice)
        is AdapterChoice.Demo -> throw IllegalArgumentException("The demo needs no link")
    }

    override fun isReady(choice: AdapterChoice): Boolean {
        if (choice !is AdapterChoice.Bluetooth) return true
        // The permission may have been given since the app was last on screen.
        radio.refresh()
        return radio.availability.value == BluetoothAvailability.READY
    }
}
