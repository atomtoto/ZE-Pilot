package com.atom.zepilot.model

import com.atom.zepilot.core.DerivedSignal
import com.atom.zepilot.core.DerivedValues
import com.atom.zepilot.core.EvidenceLevel
import com.atom.zepilot.core.Language
import com.atom.zepilot.core.LocalizedText
import com.atom.zepilot.core.RequestDefinition
import com.atom.zepilot.core.SignalDefinition
import com.atom.zepilot.core.SignalKind
import com.atom.zepilot.core.SignalSource
import com.atom.zepilot.core.VehicleDefinition
import com.atom.zepilot.core.VehicleVariant
import java.text.Normalizer

/** Groups of the list of values, in the order they are shown. [id] is the one of the definition. */
enum class ValueCategory(val id: String) {
    DRIVING("driving"),
    CHARGING("charging"),
    MOTOR("motor"),
    CLIMATE("climate"),
    LOW_VOLTAGE("lowVoltage"),
    BODY("body"),
    BATTERY("battery"),
    HISTORY("history"),
    IDENTITY("identity"),
}

/** Versions found on this connection, by computer. Null for a computer whose version is not a known one. */
typealias Layouts = Map<String, String?>

/** Where a value is found in the van: a request to a computer or a frame, and how it is read there. */
data class ValueOrigin(val source: SignalSource, val signal: SignalDefinition) {
    /** False once the computer turned out to be of another version. */
    fun isFitted(layouts: Layouts): Boolean {
        val request = source as? RequestDefinition ?: return true
        return request.layout == null || request.ecu !in layouts || layouts[request.ecu] == request.layout
    }
}

/** A value the app can show, read from the van or calculated. */
class ValueInfo private constructor(
    val id: String,
    val name: LocalizedText,
    val category: ValueCategory,
    val unit: String?,
    val kind: SignalKind,
    private val usualDecimals: Int,
    val isArray: Boolean,
    /** The same value can be read in several ways, one for each version of a computer. */
    private val allOrigins: List<ValueOrigin>,
) {
    val isCalculated: Boolean get() = allOrigins.isEmpty()
    val help: LocalizedText? get() = allOrigins.firstNotNullOfOrNull { it.signal.help }

    /** The ways that work with the computers found. Empty when this van cannot give the value. */
    fun origins(layouts: Layouts): List<ValueOrigin> = allOrigins.filter { it.isFitted(layouts) }

    /** Ids of the readings: the value itself, or each element of an array. */
    fun elementIds(layouts: Layouts): List<String> =
        if (isArray) origins(layouts).flatMap { it.signal.elementIds }.distinct() else listOf(id)

    /** The number of an element of the array, null for the value itself. */
    fun number(elementId: String): Int? =
        if (isArray && elementId != id) elementId.substringAfterLast('.').toIntOrNull() else null

    fun isProvided(layouts: Layouts): Boolean = isCalculated || allOrigins.any { it.isFitted(layouts) }

    fun note(layouts: Layouts): LocalizedText? = origins(layouts).firstNotNullOfOrNull { it.signal.note }

    fun decimals(layouts: Layouts): Int = origins(layouts).firstOrNull()?.signal?.decimals ?: usualDecimals

    /** The same number can mean different states in two versions of a computer. */
    fun stateName(value: Double, layouts: Layouts): LocalizedText? =
        origins(layouts).firstNotNullOfOrNull { it.signal.stateName(value) }

    /** What proves the value on this van. Null when nothing is known. */
    fun evidence(variant: VehicleVariant, layouts: Layouts): EvidenceLevel? =
        origins(layouts).ifEmpty { allOrigins }.mapNotNull { it.signal.evidence(variant) }.minByOrNull { it.ordinal }

    internal companion object {
        fun read(id: String, category: ValueCategory, origins: List<ValueOrigin>): ValueInfo {
            val signal = origins.first().signal
            return ValueInfo(
                id, signal.name, category, signal.unit, signal.kind, signal.decimals,
                signal.isArray, origins,
            )
        }

        fun calculated(signal: DerivedSignal) = ValueInfo(
            signal.id, signal.name, ValueCategory.BATTERY, signal.unit, SignalKind.NUMBER, signal.decimals,
            isArray = false, allOrigins = emptyList(),
        )
    }
}

/** Every value of the definition, each one once, although several versions of a computer may give it. */
class ValueCatalog(definition: VehicleDefinition) {
    val all: List<ValueInfo>
    private val byId = mutableMapOf<String, ValueInfo>()

    init {
        val origins = definition.signalSources.flatMap { source -> source.signals.map { ValueOrigin(source, it) } }
        val read = origins.groupBy { it.signal.id }.mapNotNull { (id, found) ->
            val category = ValueCategory.entries.firstOrNull { it.id == found.first().signal.category }
            category?.let { ValueInfo.read(id, it, found) }
        }
        val calculated = DerivedValues.signals.map(ValueInfo::calculated)
        all = (calculated + read).sortedBy { it.category }
        for (value in all) (value.elementIds(emptyMap()) + value.id).forEach { byId[it] = value }
    }

    /** By the id of the value, or of one element of an array. */
    operator fun get(id: String): ValueInfo? = byId[id]

    fun of(category: ValueCategory): List<ValueInfo> = all.filter { it.category == category }
}

private val ACCENTS = Regex("\\p{M}+")

private fun plain(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

/** Every word of [search] is in the name or in the id, whatever the accents and the capitals. */
fun ValueInfo.matches(search: String, language: Language): Boolean {
    val text = plain("${name.text(language)} $id")
    return plain(search).split(' ').all { it in text }
}
