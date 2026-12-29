package com.atom.zepilot.core

/** What the adapter reported instead of an answer. */
enum class ElmFailure {
    NO_DATA,
    CAN_ERROR,
    BUS_INIT_ERROR,
    BUS_BUSY,
    BUS_ERROR,
    FEEDBACK_ERROR,
    DATA_ERROR,
    BUFFER_FULL,
    STOPPED,
    UNABLE_TO_CONNECT,
    LOW_VOLTAGE_RESET,
    ACTIVITY_ALERT,
    LOW_POWER_ALERT,
    INTERNAL_ERROR,
    RX_ERROR,
    FLOW_CONTROL_TIMEOUT,
    OUT_OF_MEMORY,
    UART_OVERFLOW,

    /** The adapter answered `?`: it does not know the command. */
    UNKNOWN_COMMAND,
}

/** Text received up to the prompt, understood. */
sealed interface ElmReply {
    /** CAN frames with their ids, the normal form of an answer from the van. */
    data class Frames(val frames: List<CanFrame>) : ElmReply

    /**
     * Messages from an adapter that hides the ids although it accepted `ATH1`.
     * Not [isComplete] when fewer bytes came than announced.
     */
    data class Payload(val messages: List<Bytes>, val isComplete: Boolean) : ElmReply

    /** Lines answered to an adapter command. Empty when only the prompt came. */
    data class Text(val lines: List<String>) : ElmReply

    /** [frames] came before the failure. They never make a complete answer. */
    data class Failure(val failure: ElmFailure, val frames: List<CanFrame> = emptyList()) : ElmReply
}
