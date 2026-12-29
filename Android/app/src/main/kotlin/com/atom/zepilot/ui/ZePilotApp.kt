package com.atom.zepilot.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.res.stringResource
import com.atom.zepilot.AppViewModel
import com.atom.zepilot.R
import com.atom.zepilot.core.SimulatedScenario
import com.atom.zepilot.model.AdapterChoice
import com.atom.zepilot.model.AppModel
import com.atom.zepilot.transport.BluetoothRadio
import com.atom.zepilot.ui.components.Message
import com.atom.zepilot.ui.recordings.RecordingFailureDialog
import com.atom.zepilot.ui.welcome.WelcomeScreen

@Composable
fun ZePilotApp(state: AppViewModel.State, firstTab: Tab) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (state) {
            // Too short for anything but the background.
            AppViewModel.State.Loading -> Unit
            AppViewModel.State.Damaged -> Box(contentAlignment = Alignment.Center) {
                Message(R.drawable.ic_error, stringResource(R.string.error_definition))
            }
            is AppViewModel.State.Ready -> ReadyApp(state.model, state.radio, firstTab)
        }
    }
}

@Composable
private fun ReadyApp(app: AppModel, radio: BluetoothRadio, firstTab: Tab) {
    CompositionLocalProvider(LocalApp provides app, LocalFormatter provides rememberFormatter(app.settings)) {
        var isConnecting by rememberSaveable { mutableStateOf(false) }
        if (app.showsWelcome) {
            WelcomeScreen(
                onSkip = app::finishWelcome,
                onConnect = {
                    app.finishWelcome()
                    isConnecting = true
                },
                onDemo = {
                    app.finishWelcome()
                    app.connect(AdapterChoice.Demo(SimulatedScenario.DRIVING))
                },
            )
        } else {
            val isAwake = app.recorder.isRecording || (app.settings.keepsScreenOn && app.isConnected)
            Box(if (isAwake) Modifier.keepScreenOn() else Modifier) {
                MainScreen(radio, firstTab, isConnecting) { isConnecting = it }
            }
            if (app.recorder.hasFailed) RecordingFailureDialog(app.recorder::forgetFailure)
        }
    }
}
