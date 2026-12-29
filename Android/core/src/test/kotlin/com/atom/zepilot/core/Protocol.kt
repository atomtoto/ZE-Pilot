package com.atom.zepilot.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** The files both apps share. */
object Protocol {
    private val directory = File(checkNotNull(System.getProperty("zepilot.protocol")) { "zepilot.protocol is not set" })

    val definitionText: String = directory.resolve("data/kangoo-ze.json").readText()
    val definition: VehicleDefinition = VehicleDefinition.decode(definitionText)
    val catalog: AdapterCatalog = AdapterCatalog.decode(directory.resolve("data/adapters.json").readText())

    val ze33 = checkNotNull(definition.variant("ze33"))
    val ze22 = checkNotNull(definition.variant("ze22"))

    /** Whether the demo van of this [variant] has the version of the computer that [request] reads. */
    fun isFitted(request: RequestDefinition, variant: VehicleVariant): Boolean {
        val layout = request.layout ?: return true
        val fitted = if (variant == ze33) listOf("lbc.lg", "bcb.7kw", "peb.inv") else listOf("lbc.aesc", "bcb.gen1", "peb.gen1")
        return layout in fitted
    }

    fun ecu(id: String): EcuDefinition = checkNotNull(definition.ecu(id)) { id }

    fun vectorFiles(): Set<String> = directory.resolve("test-vectors").list().orEmpty().toSet()

    /** Cases of one vector file. An empty file would make its test pass for nothing. */
    fun vectors(name: String): List<JsonObject> {
        val file = Json.parseToJsonElement(directory.resolve("test-vectors/$name.json").readText())
        return file.jsonObject.getValue("cases").jsonArray.map { it.jsonObject }.also { check(it.isNotEmpty()) }
    }
}

fun hex(text: String): Bytes = checkNotNull(Bytes.fromHex(text)) { text }

fun JsonObject.text(key: String): String? = get(key)?.takeIf { it != JsonNull }?.jsonPrimitive?.content
fun JsonObject.flag(key: String): Boolean? = get(key)?.jsonPrimitive?.boolean
fun JsonObject.list(key: String): List<JsonElement> = get(key)?.jsonArray.orEmpty()
fun JsonObject.entries(key: String): Map<String, JsonElement> = get(key)?.jsonObject.orEmpty()
val JsonElement.number: Double get() = jsonPrimitive.double
val JsonElement.string: String get() = jsonPrimitive.content
