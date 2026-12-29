package com.atom.zepilot.core

enum class GattProperty { READ, NOTIFY, INDICATE, WRITE, WRITE_WITHOUT_RESPONSE }

data class DiscoveredCharacteristic(val uuid: String, val properties: Set<GattProperty>) {
    internal val canNotify: Boolean
        get() = GattProperty.NOTIFY in properties || GattProperty.INDICATE in properties
    internal val canWrite: Boolean
        get() = GattProperty.WRITE in properties || GattProperty.WRITE_WITHOUT_RESPONSE in properties
}

data class DiscoveredService(val uuid: String, val characteristics: List<DiscoveredCharacteristic>)

enum class GattWriteType { WITH_RESPONSE, WITHOUT_RESPONSE }

/** Characteristics that may carry the serial link. UUIDs are in the form of [BluetoothUuid.short]. */
data class GattCandidate(
    val service: String,
    val notify: String,
    val write: String,
    val writeType: GattWriteType,
)

/** Finds where an adapter hides its serial link among its Bluetooth services. */
class BleProfileMatcher(private val catalog: AdapterCatalog) {
    /** What to try, in order: the known adapters first, then any service that could do. */
    fun candidates(services: List<DiscoveredService>): List<GattCandidate> {
        val known = catalog.ble.mapNotNull { profile ->
            services.firstOrNull { BluetoothUuid.short(it.uuid) == BluetoothUuid.short(profile.service) }
                ?.let { candidate(it, profile) }
        }
        val knownServices = catalog.ble.map { BluetoothUuid.short(it.service) }.toSet()
        val others = services
            .filter { BluetoothUuid.short(it.uuid) !in knownServices + catalog.skippedServices }
            .mapNotNull { candidate(it, profile = null) }
        return known + others
    }

    /** The listed characteristics count only if they can do the job: some copies swap the two. */
    private fun candidate(service: DiscoveredService, profile: BleProfile?): GattCandidate? {
        fun listed(uuid: String?) = service.characteristics.firstOrNull {
            uuid != null && BluetoothUuid.short(it.uuid) == BluetoothUuid.short(uuid)
        }
        val notify = listed(profile?.notify)?.takeIf { it.canNotify }
            ?: service.characteristics.firstOrNull { it.canNotify } ?: return null
        val write = listed(profile?.write)?.takeIf { it.canWrite }
            ?: service.characteristics.firstOrNull { it.canWrite } ?: return null
        val isQuick = GattProperty.WRITE_WITHOUT_RESPONSE in write.properties
        return GattCandidate(
            service = BluetoothUuid.short(service.uuid),
            notify = BluetoothUuid.short(notify.uuid),
            write = BluetoothUuid.short(write.uuid),
            writeType = if (isQuick) GattWriteType.WITHOUT_RESPONSE else GattWriteType.WITH_RESPONSE,
        )
    }
}
