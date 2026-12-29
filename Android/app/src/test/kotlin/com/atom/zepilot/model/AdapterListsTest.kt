package com.atom.zepilot.model

import com.atom.zepilot.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdapterListsTest {
    @Test
    fun putsTheAdaptersFirst() {
        val adapter = FoundDevice("1", "IOS-Vlink", -90)
        val far = FoundDevice("2", "Television", -88)
        val near = FoundDevice("3", null, -40)
        val found = FoundAdapters.sort(listOf(far, near, adapter), Protocol.adapters.names)
        assertEquals(listOf(adapter), found.adapters)
        assertEquals(listOf(near, far), found.others)
    }

    @Test
    fun keepsTheOrderOfDevicesAsFarAsEachOther() {
        val devices = listOf(FoundDevice("1", null, -65), FoundDevice("2", null, -61))
        assertEquals(devices, FoundAdapters.sort(devices, Protocol.adapters.names).others)
    }

    @Test
    fun readsATypedAddress() {
        assertEquals(WifiAddress("192.168.0.10", 35000), WifiAddress.parse(" 192.168.0.10 ", "35000"))
        assertEquals(WifiAddress("adapter.local", 23), WifiAddress.parse("adapter.local", " 23"))
        for ((host, port) in listOf("" to "35000", "a b" to "1", "host" to "0", "host" to "65536", "host" to "port")) {
            assertNull("$host:$port", WifiAddress.parse(host, port))
        }
    }
}
