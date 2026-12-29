package com.atom.zepilot.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** When a request or a frame is worth its time on the bus. */
@Serializable
enum class Demand {
    @SerialName("always") ALWAYS,

    /** Only while one of its signals is on screen. */
    @SerialName("visible") VISIBLE,

    /** Right after connecting, then rarely. */
    @SerialName("once") ONCE,
}

/** Bytes that hold signals: the answer to a request, or a frame the van sends by itself. */
sealed interface SignalSource {
    val id: String
    val minimumLength: Int
    val maximumLength: Int?

    /** Seconds between two readings at the normal rate. */
    val period: Double
    val demand: Demand
    val signals: List<SignalDefinition>

    /** Whether [size] data bytes are the layout these signals describe. */
    fun accepts(size: Int): Boolean = size >= minimumLength && size <= (maximumLength ?: Int.MAX_VALUE)
}

/** A read request and the signals of its answer. Lengths count the data bytes after the echo. */
@Serializable
data class RequestDefinition(
    override val id: String,
    val ecu: String,
    val send: Bytes,
    val layout: String? = null,
    override val minimumLength: Int,
    override val maximumLength: Int? = null,
    override val period: Double,
    override val demand: Demand,
    override val signals: List<SignalDefinition>,
) : SignalSource

/** A frame the van sends by itself. The app only listens to it. */
@Serializable
data class BroadcastDefinition(
    override val id: String,
    val frame: String,
    override val minimumLength: Int,
    override val period: Double,
    override val demand: Demand,
    override val signals: List<SignalDefinition>,
) : SignalSource {
    override val maximumLength: Int? get() = null
    val canId: Int get() = frame.toInt(16)
}
