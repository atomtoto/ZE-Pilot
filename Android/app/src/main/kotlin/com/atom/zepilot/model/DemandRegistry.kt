package com.atom.zepilot.model

/** Adds up what the visible screens and the recording want to know from the van. */
class DemandRegistry(private val onChange: (Set<String>) -> Unit) {
    private val wanted = mutableMapOf<Any, Set<String>>()

    val all: Set<String> get() = wanted.values.flatten().toSet()

    fun set(owner: Any, signalIds: Set<String>) {
        wanted[owner] = signalIds
        onChange(all)
    }

    fun remove(owner: Any) {
        if (wanted.remove(owner) != null) onChange(all)
    }
}
