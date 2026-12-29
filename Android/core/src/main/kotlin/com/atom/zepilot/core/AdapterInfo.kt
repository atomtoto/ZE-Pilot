package com.atom.zepilot.core

/** What the adapter said about itself and what it turned out to support. */
data class AdapterInfo(
    /** Answer to `ATI`, such as `ELM327 v2.3`. */
    val elmVersion: String = "",
    /** The maker's description, when the adapter gives one. */
    val deviceDescription: String? = null,
    /** Version of the STN chip, on the adapters that have one. */
    val stn: String? = null,
    /** 12 V battery voltage measured at the socket. */
    val voltage: Double? = null,
    val refusedCommands: List<String> = emptyList(),
    /** Without it, long answers from most computers stop after their first frame. */
    val supportsFlowControlSetup: Boolean = true,
    /** Without it, nothing can be listened to and a sleeping van is found by asking. */
    val supportsMonitoring: Boolean = true,
    /** The adapter puts the ISO-TP length in front of requests by itself. */
    val addsLengthByte: Boolean = false,
)
