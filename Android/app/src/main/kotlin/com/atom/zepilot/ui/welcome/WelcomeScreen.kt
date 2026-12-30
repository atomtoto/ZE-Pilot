package com.atom.zepilot.ui.welcome

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.atom.zepilot.R
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.MainButton
import com.atom.zepilot.ui.settings.VanChoice
import com.atom.zepilot.ui.theme.appColors

/** Shown once: which van it is, and how to plug the adapter in. */
@Composable
fun WelcomeScreen(onSkip: () -> Unit, onConnect: () -> Unit, onDemo: () -> Unit) {
    var isPluggingIn by rememberSaveable { mutableStateOf(false) }
    BackHandler(isPluggingIn) { isPluggingIn = false }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
            TextButton(onSkip, Modifier.align(Alignment.End).padding(horizontal = 8.dp)) { Text(stringResource(R.string.skip)) }
            AnimatedContent(isPluggingIn, Modifier.weight(1f), label = "page") { isSecond ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(Modifier.widthIn(max = 560.dp), Arrangement.spacedBy(16.dp)) {
                        if (isSecond) PlugIn() else WhichVan()
                    }
                }
            }
            Column(Modifier.widthIn(max = 560.dp).padding(24.dp), Arrangement.spacedBy(8.dp)) {
                if (isPluggingIn) {
                    MainButton(onConnect, Modifier.fillMaxWidth()) { Text(stringResource(R.string.welcome_connect)) }
                    OutlinedButton(onDemo, Modifier.fillMaxWidth()) { Text(stringResource(R.string.welcome_demo)) }
                } else {
                    MainButton({ isPluggingIn = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.continue_)) }
                }
            }
        }
    }
}

@Composable
private fun WhichVan() {
    Box(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.appColors.hero),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(R.drawable.van),
            contentDescription = null,
            modifier = Modifier.padding(20.dp).widthIn(max = 340.dp).fillMaxWidth(0.8f),
            contentScale = ContentScale.FillWidth,
        )
    }
    Title(stringResource(R.string.welcome_title))
    Text(stringResource(R.string.welcome_text), style = MaterialTheme.typography.bodyLarge)
    Text(
        stringResource(R.string.welcome_which),
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
    CardColumn { VanChoice() }
}

@Composable
private fun PlugIn() {
    Title(stringResource(R.string.welcome_plug))
    var showSource by rememberSaveable { mutableStateOf(false) }
    CardColumn {
        InfoRow(stringResource(R.string.welcome_plug_1), icon = R.drawable.ic_search)
        Image(
            painterResource(R.drawable.diagnostic_socket),
            contentDescription = stringResource(R.string.welcome_plug_photo),
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(horizontal = 16.dp)
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.welcome_plug_photo_open)) { showSource = true },
            contentScale = ContentScale.FillWidth,
        )
        InfoRow(stringResource(R.string.welcome_plug_2), icon = R.drawable.ic_electrical_services)
        InfoRow(stringResource(R.string.welcome_plug_3), icon = R.drawable.ic_usb_off)
    }
    if (showSource) SourcePhoto(onDismiss = { showSource = false })
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_health_and_safety), contentDescription = null)
            Text(stringResource(R.string.welcome_safe), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
}

/** The photo as it was taken, uncropped, on a full black screen. */
@Composable
private fun SourcePhoto(onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Image(
                painterResource(R.drawable.diagnostic_socket_source),
                contentDescription = stringResource(R.string.welcome_plug_photo),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.close), tint = Color.White)
            }
        }
    }
}
