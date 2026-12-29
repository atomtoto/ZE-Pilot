package com.atom.zepilot.model

import androidx.compose.runtime.mutableStateMapOf
import com.atom.zepilot.core.EcuDefinition
import com.atom.zepilot.core.EcuIdentification
import com.atom.zepilot.core.IdentificationReader
import com.atom.zepilot.core.VehicleDefinition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the computers say about themselves, read when the owner asks. */
class IdentificationsModel(
    private val van: VanAccess,
    private val definition: VehicleDefinition,
    private val scope: CoroutineScope,
) {
    sealed interface State {
        data object Reading : State
        data class Known(val identification: EcuIdentification) : State
        data class Failed(val problem: VanProblem) : State
    }

    private val states = mutableStateMapOf<String, State>()

    /** Null when it was not asked. */
    fun state(ecu: EcuDefinition): State? = states[ecu.id]

    fun read(ecu: EcuDefinition) {
        if (states[ecu.id] == State.Reading) return
        states[ecu.id] = State.Reading
        scope.launch {
            val answer = van.ask { IdentificationReader(it, definition).read(ecu) }
            // Forgotten meanwhile: the answer is about another connection.
            if (states[ecu.id] != State.Reading) return@launch
            states[ecu.id] = when (answer) {
                is VanAnswer.Success -> answer.value?.let(State::Known) ?: State.Failed(VanProblem.NO_ANSWER)
                is VanAnswer.Failure -> State.Failed(answer.problem)
            }
        }
    }

    internal fun forget() = states.clear()
}
