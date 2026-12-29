package com.atom.zepilot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdapterCatalogTest {
    private val catalog = Protocol.catalog

    @Test
    fun recognisesAdaptersByName() {
        assertEquals("Vgate iCar Pro", catalog.names.match("IOS-Vlink"))
        assertEquals("Vgate vLinker", catalog.names.match("vLinker FS"))
        assertEquals("WiCAN", catalog.names.match("WiC_a1b2c3"))
        assertEquals("OBD2", catalog.names.match("My OBDII"))
        assertNull(catalog.names.match("Headphones"))
        assertNull(catalog.names.match(""))
    }

    @Test
    fun matchesTheStartOnlyWhenTheListAsksForIt() {
        val names = AdapterNames(listOf(AdapterNamePattern(prefix = "abc", name = "Start"), AdapterNamePattern(contains = "abc", name = "Anywhere")))
        assertEquals("Start", names.match("ABC-1"))
        assertEquals("Anywhere", names.match("my abc"))
    }

    @Test
    fun comparesBothFormsOfAUuid() {
        assertEquals("18F0", BluetoothUuid.short("000018f0-0000-1000-8000-00805f9b34fb"))
        assertEquals("FFE0", BluetoothUuid.short("ffe0"))
        assertEquals("E7810A71-73AE-499D-8C15-FAA9AEF0C3F2", BluetoothUuid.short("e7810a71-73ae-499d-8c15-faa9aef0c3f2"))
        assertEquals("000018F0-0000-1000-8000-00805F9B34FB", BluetoothUuid.long("18f0"))
    }

    @Test
    fun knownServicesComeOnceAndFirst() {
        val serial = listOf(
            DiscoveredCharacteristic("0001", setOf(GattProperty.NOTIFY)),
            DiscoveredCharacteristic("0002", setOf(GattProperty.WRITE)),
        )
        val services = listOf(DiscoveredService("ABCD", serial), DiscoveredService("beef", serial), DiscoveredService("FFF0", serial))
        val found = BleProfileMatcher(catalog).candidates(services)
        assertEquals("a known service without listed characteristics is searched too", listOf("FFF0", "BEEF", "ABCD"), found.map { it.service })
    }

    @Test
    fun theWifiAdaptersHaveAnAddress() {
        val usual = catalog.wifi.first()
        assertEquals("192.168.0.10" to 35000, usual.host to usual.port)
    }

    @Test
    fun namesTheSourcesOfEachAdapter() {
        val known = catalog.sources.map { it.id }.toSet()
        val used = catalog.ble.flatMap { it.sources } + catalog.wifi.flatMap { it.sources }
        assertEquals(emptyList<String>(), used.filter { it !in known })
    }
}
