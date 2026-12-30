package com.atom.zepilot.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** The definition file cannot be used. The message says where and why. */
class DefinitionError(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A version of the van. It changes which evidence is shown, never how bytes are decoded. */
@Serializable
data class VehicleVariant(
    val id: String,
    val name: String,
    val years: String,
    val usableEnergy: Double,
    val cells: Int,
    val sources: List<String> = emptyList(),
)

@Serializable
data class VehicleModel(val name: String, val platform: String)

/** Where a piece of the definition comes from. */
@Serializable
data class SourceReference(
    val id: String,
    val title: String,
    val url: String,
    val revision: String? = null,
    val use: String? = null,
)

/** A condition that must hold before faults may be cleared. */
@Serializable
data class ClearCheckDefinition(
    val signal: String,
    @SerialName("equals") val equalTo: Double? = null,
    val oneOf: List<Double> = emptyList(),
) {
    fun accepts(value: Double): Boolean = value == equalTo || value in oneOf
}

/** The identification request that most computers answer, and its fields. */
@Serializable
data class IdentificationDefinition(
    val send: Bytes,
    val minimumLength: Int,
    val fields: List<IdentificationFieldDefinition>,
    val sources: List<String> = emptyList(),
)

@Serializable
enum class IdentificationFormat {
    @SerialName("ascii") ASCII,
    @SerialName("hex") HEX,
}

@Serializable
data class IdentificationFieldDefinition(
    val id: String,
    val offset: Int,
    val length: Int,
    val format: IdentificationFormat,
)

/**
 * Everything the engine knows about the van. It all comes from `Protocol/data/kangoo-ze.json`:
 * the code itself holds no identifier, scale or meaning.
 */
class VehicleDefinition internal constructor(file: DefinitionFile) {
    val vehicle: VehicleModel = file.vehicle
    val variants: List<VehicleVariant> = file.variants
    val sources: List<SourceReference> = file.sources
    val ecus: List<EcuDefinition> = file.ecus
    val requests: List<RequestDefinition> = file.requests
    val broadcasts: List<BroadcastDefinition> = file.broadcasts
    val identification: IdentificationDefinition = file.identification
    val clearChecks: List<ClearCheckDefinition> = file.clearFaults.checks
    val twins: List<TwinDefinition> = file.twins
    val faultCatalog: FaultCatalog = FaultCatalog(file.faultNames.entries, file.failureTypes)
    val policy: RequestPolicy = RequestPolicy(file.policy.readServices.map { it[0] }.toSet(), file.ecus)

    private val ecusById = ecus.associateBy { it.id }
    private val signalsById: Map<String, SignalDefinition> = buildMap {
        for (signal in signalSources.flatMap { it.signals }) {
            putIfAbsent(signal.id, signal)
            signal.elementIds.forEach { putIfAbsent(it, signal) }
        }
    }

    /** Requests, then broadcast frames, in the order of the file. */
    val signalSources: List<SignalSource> get() = requests + broadcasts

    fun ecu(id: String): EcuDefinition? = ecusById[id]

    fun variant(id: String): VehicleVariant? = variants.firstOrNull { it.id == id }

    /**
     * Definition of a reading, by signal id or array element id (`cell.12`). A signal that exists in
     * several layouts gives its first definition: name, unit and category are the same in all.
     */
    fun signal(id: String): SignalDefinition? = signalsById[id]

    /** Requests whose answer names the van or its owner, which a shared log must hide. */
    internal val privateRequests: Set<Bytes>
        get() = requests.filter { request -> request.signals.any { it.kind == SignalKind.TEXT } }.map { it.send }.toSet()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Parses and validates. Throws [DefinitionError] rather than run on a doubtful definition. */
        fun decode(text: String): VehicleDefinition {
            val file = try {
                json.decodeFromString<DefinitionFile>(text)
            } catch (error: SerializationException) {
                throw DefinitionError("The vehicle definition cannot be read: ${error.message}", error)
            } catch (error: IllegalArgumentException) {
                throw DefinitionError("The vehicle definition cannot be read: ${error.message}", error)
            }
            DefinitionValidator(file).validate()
            return VehicleDefinition(file)
        }
    }
}

/** The file as written, before validation. */
@Serializable
internal class DefinitionFile(
    val schema: Int,
    val vehicle: VehicleModel,
    val variants: List<VehicleVariant>,
    val sources: List<SourceReference>,
    val policy: PolicyFile,
    val ecus: List<EcuDefinition>,
    val requests: List<RequestDefinition>,
    val broadcasts: List<BroadcastDefinition>,
    val identification: IdentificationDefinition,
    val clearFaults: ClearFaultsFile,
    val twins: List<TwinDefinition>,
    val faultNames: FaultNamesFile,
    val failureTypes: Map<String, LocalizedText>,
)

@Serializable
internal class PolicyFile(val readServices: List<Bytes>)

@Serializable
internal class ClearFaultsFile(val checks: List<ClearCheckDefinition>, val sources: List<String> = emptyList())

@Serializable
internal class FaultNamesFile(val entries: List<FaultNameEntry>, val sources: List<String> = emptyList())
