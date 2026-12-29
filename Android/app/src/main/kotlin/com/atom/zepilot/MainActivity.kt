package com.atom.zepilot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.atom.zepilot.ui.ZePilotApp
import com.atom.zepilot.ui.theme.AppTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val options = LaunchOptions.of(intent::getStringExtra)
        viewModel.start(options)
        setContent {
            AppTheme(viewModel.accent) { ZePilotApp(viewModel.state, options.tab) }
        }
    }
}
