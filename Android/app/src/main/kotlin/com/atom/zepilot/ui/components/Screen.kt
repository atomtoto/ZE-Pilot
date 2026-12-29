package com.atom.zepilot.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.ConnectionState
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.icon
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.name
import com.atom.zepilot.ui.theme.appColors
import com.atom.zepilot.ui.theme.tabular

/** Lines longer than this are tiring to read: on a tablet, the content stays in the middle. */
private val ContentWidth = 840.dp

/** One of the four tabs. Under its title, the state of the connection opens the connection sheet. */
@Composable
fun TabScreen(
    title: String,
    onConnection: () -> Unit,
    namesAdapter: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    Screen(
        title = { ConnectionTitle(title, namesAdapter, onConnection) },
        titleHeight = height(MaterialTheme.typography.titleLarge.lineHeight, MaterialTheme.typography.bodyMedium.lineHeight),
        actions = {
            if (LocalApp.current.recorder.isRecording) RecordingButton()
            actions()
        },
        content = content,
    )
}

/** A screen opened from another one. */
@Composable
fun DetailScreen(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    header: (@Composable () -> Unit)? = null,
    spacing: Dp = 12.dp,
    content: LazyListScope.() -> Unit,
) {
    Screen(
        title = {
            Text(title, Modifier.semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        titleHeight = height(MaterialTheme.typography.titleLarge.lineHeight, MaterialTheme.typography.titleLarge.lineHeight),
        navigation = {
            IconButton(onBack) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) }
        },
        actions = {
            if (LocalApp.current.recorder.isRecording) RecordingButton()
            actions()
        },
        header = header,
        spacing = spacing,
        content = content,
    )
}

/** The bar grows with the size of the text, which it would cut otherwise. */
@Composable
private fun height(firstLine: TextUnit, secondLine: TextUnit): Dp = with(LocalDensity.current) {
    maxOf(64.dp, firstLine.toDp() + secondLine.toDp() + 16.dp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Screen(
    title: @Composable () -> Unit,
    titleHeight: Dp,
    navigation: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
    header: (@Composable () -> Unit)? = null,
    spacing: Dp = 12.dp,
    content: LazyListScope.() -> Unit,
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val background = MaterialTheme.colorScheme.background
    val isScrolled by remember(scroll) { derivedStateOf { scroll.state.overlappedFraction > 0.01f } }
    val barColor by animateColorAsState(
        if (isScrolled) MaterialTheme.appColors.bar else background,
        label = "bar",
    )
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            // What is pinned under the bar belongs to it, and changes color with it.
            Column(Modifier.background(barColor)) {
                TopAppBar(
                    title = title,
                    navigationIcon = navigation,
                    actions = actions,
                    expandedHeight = titleHeight,
                    windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent,
                    ),
                    scrollBehavior = scroll,
                )
                if (header != null) {
                    BoxWithConstraints(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                        Column(Modifier.padding(horizontal = margin(maxWidth))) { header() }
                    }
                }
            }
        },
        containerColor = background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val direction = LocalLayoutDirection.current
            val start = insets.calculateStartPadding(direction)
            val end = insets.calculateEndPadding(direction)
            val margin = margin(maxWidth - start - end)
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(top = insets.calculateTopPadding()),
                contentPadding = PaddingValues(start + margin, 8.dp, end + margin, insets.calculateBottomPadding() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(spacing),
                content = content,
            )
        }
    }
}

/** On each side of the content, in a place this [width]. */
private fun margin(width: Dp): Dp = maxOf(16.dp, (width - ContentWidth) / 2)

@Composable
private fun ConnectionTitle(title: String, namesAdapter: Boolean, onClick: () -> Unit) {
    val app = LocalApp.current
    val state = app.connection
    val choice = app.choice
    Column(
        Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(
                onClickLabel = stringResource(R.string.connection),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp),
    ) {
        Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (app.isDemo) DemoBadge()
            Icon(
                painterResource(icon(state, choice)),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = when (state) {
                    is ConnectionState.Connected -> MaterialTheme.colorScheme.primary
                    is ConnectionState.Failed -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            val showsName = namesAdapter && state is ConnectionState.Connected && choice != null
            Text(
                if (showsName) name(choice) else label(state),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Simulated values must never be taken for real ones. */
@Composable
fun DemoBadge() {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.extraSmall) {
        Text(
            stringResource(R.string.demo_badge),
            Modifier.padding(horizontal = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

/** On every screen while a recording runs: how long it has lasted, and the way to stop it. */
@Composable
private fun RecordingButton() {
    val recorder = LocalApp.current.recorder
    val time = LocalFormatter.current.stopwatch(recorder.progress?.elapsedSeconds ?: 0)
    Surface(
        onClick = recorder::stop,
        modifier = Modifier.padding(horizontal = 4.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_stop), stringResource(R.string.rec_stop), Modifier.size(20.dp))
            Text(time, style = MaterialTheme.typography.labelLarge.tabular(), maxLines = 1)
        }
    }
}
