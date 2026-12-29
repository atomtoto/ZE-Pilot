package com.atom.zepilot.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** The serial service of a known Bluetooth LE adapter. Some are known by their service only. */
@Serializable
data class BleProfile(
    val id: String,
    val name: String,
    val service: String,
    val notify: String? = null,
    val write: String? = null,
    val evidence: String,
    val sources: List<String> = emptyList(),
)

/** Usual address of a Wi-Fi adapter, and the names of its network. */
@Serializable
data class WifiProfile(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val networks: List<String> = emptyList(),
    val note: LocalizedText? = null,
    val sources: List<String> = emptyList(),
)

@Serializable
internal data class AdapterNamePattern(
    val prefix: String? = null,
    val contains: String? = null,
    val name: String,
) {
    fun matches(advertised: String): Boolean =
        (prefix != null && advertised.startsWith(prefix, ignoreCase = true)) ||
            (contains != null && advertised.contains(contains, ignoreCase = true))
}

/** Recognises adapters by the name they advertise. */
class AdapterNames internal constructor(private val patterns: List<AdapterNamePattern>) {
    /** Brand of the adapter, null when the name does not look like one. The first pattern wins. */
    fun match(name: String): String? = patterns.firstOrNull { it.matches(name) }?.name
}

/** What is known about adapters, from `Protocol/data/adapters.json`. */
class AdapterCatalog internal constructor(file: AdapterCatalogFile) {
    val ble: List<BleProfile> = file.ble
    val wifi: List<WifiProfile> = file.wifi
    val names: AdapterNames = AdapterNames(file.names)
    val sources: List<SourceReference> = file.sources

    /** Standard services that are never the serial link. */
    val skippedServices: Set<String> = file.skippedServices.map(BluetoothUuid::short).toSet()

    companion object {
        private const val SCHEMA = 1
        private val json = Json { ignoreUnknownKeys = true }

        /** Throws [DefinitionError] when the file is not usable. */
        fun decode(text: String): AdapterCatalog {
            val file = try {
                json.decodeFromString<AdapterCatalogFile>(text)
            } catch (error: SerializationException) {
                throw DefinitionError("The adapter list cannot be read: ${error.message}", error)
            }
            if (file.schema != SCHEMA) throw DefinitionError("Adapter list: schema ${file.schema} is not supported")
            val uuids = file.ble.flatMap { listOfNotNull(it.service, it.notify, it.write) } + file.skippedServices
            for (uuid in uuids) {
                if (!BluetoothUuid.isValid(uuid)) throw DefinitionError("Adapter list: \"$uuid\" is not a UUID")
            }
            for (adapter in file.wifi) {
                if (adapter.port !in 1..65535) throw DefinitionError("Adapter list: ${adapter.id} has no valid port")
            }
            return AdapterCatalog(file)
        }
    }
}

@Serializable
internal class AdapterCatalogFile(
    val schema: Int,
    val sources: List<SourceReference>,
    val ble: List<BleProfile>,
    val names: List<AdapterNamePattern>,
    val wifi: List<WifiProfile>,
    val skippedServices: List<String>,
)
