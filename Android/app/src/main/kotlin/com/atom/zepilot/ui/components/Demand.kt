package com.atom.zepilot.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.atom.zepilot.ui.LocalApp

/** Asks the van for these values as long as the caller is on screen. */
@Composable
fun Demand(signalIds: Set<String>) {
    val demand = LocalApp.current.demand
    val owner = remember { Any() }
    DisposableEffect(demand, signalIds) {
        demand.set(owner, signalIds)
        onDispose { demand.remove(owner) }
    }
}
