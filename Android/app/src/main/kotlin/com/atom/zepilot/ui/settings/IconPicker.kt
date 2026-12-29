package com.atom.zepilot.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import com.atom.zepilot.R
import com.atom.zepilot.model.Accent
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.TileGrid

/** The color of the app, and its icons in that color, as the launcher of this phone cuts them. */
@Composable
internal fun IconPicker() {
    val context = LocalContext.current
    var current by remember { mutableStateOf(AppIcon.current(context)) }
    val settings = LocalApp.current.settings
    CardColumn(padding = 16.dp, spacing = 12.dp) {
        // The color changes at once in the whole app, the icon of the launcher only when one is chosen.
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            for (accent in Accent.entries) {
                SegmentedButton(
                    selected = settings.accent == accent,
                    onClick = { settings.accent = accent },
                    shape = SegmentedButtonDefaults.itemShape(accent.ordinal, Accent.entries.size),
                ) {
                    Text(stringResource(if (accent == Accent.BLUE) R.string.set_icon_blue else R.string.set_icon_yellow))
                }
            }
        }
        TileGrid(AppIcon.entries.filter { it.accent == settings.accent }, tileWidth = 88.dp, maxScale = 1.4f) { icon, modifier ->
            IconTile(icon, icon == current, modifier) {
                AppIcon.choose(icon, context)
                current = icon
            }
        }
    }
}

@Composable
private fun IconTile(icon: AppIcon, isSelected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val resources = LocalResources.current
    val size = with(LocalDensity.current) { 64.dp.roundToPx() }
    val image = remember(icon, size, resources) {
        ResourcesCompat.getDrawable(resources, icon.image, null)?.toBitmap(size, size)?.asImageBitmap()
    }
    Surface(
        modifier = modifier.selectable(isSelected, role = Role.RadioButton, onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(Modifier.padding(8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            if (image != null) Image(image, contentDescription = null, modifier = Modifier.size(64.dp))
            Text(stringResource(icon.label), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
    }
}
