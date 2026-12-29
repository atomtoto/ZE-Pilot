package com.atom.zepilot.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.ui.theme.appColors

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(start = 4.dp, top = 12.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.titleMedium,
    )
}

/** A remark about what is above or below it. Outside a card, it is [inset] like the titles. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, inset: Dp = 4.dp) {
    Text(
        text,
        modifier.padding(horizontal = inset),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
}

/** Things that belong together, on a surface that stands out. */
@Composable
fun CardColumn(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = 0.dp,
    spacing: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    val color = MaterialTheme.appColors.card
    val column = @Composable { Column(Modifier.padding(padding), Arrangement.spacedBy(spacing), content = content) }
    if (onClick == null) {
        Surface(modifier.fillMaxWidth(), shape, color, content = column)
    } else {
        Surface(onClick, modifier.fillMaxWidth(), shape = shape, color = color, content = column)
    }
}

@Composable
fun RowDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

/** A row of a card. With [onClick] it opens something. */
@Composable
fun InfoRow(
    title: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    supporting: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        modifier = if (onClick == null) modifier else modifier.clickable(role = Role.Button, onClick = onClick),
        supportingContent = supporting?.let { { Text(it) } },
        leadingContent = icon?.let { { Icon(painterResource(it), contentDescription = null, tint = iconTint) } },
        trailingContent = trailing ?: onClick?.let { { Chevron() } },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** A name and what it is, one above the other: long texts keep the whole width. */
@Composable
fun FactRow(name: String, value: String, modifier: Modifier = Modifier) {
    ListItem(
        headlineContent = { Text(value) },
        modifier = modifier,
        overlineContent = { Text(name) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
fun Chevron() = Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null)

/** For a row that opens more right below it. */
@Composable
fun ExpandIcon(isExpanded: Boolean) {
    val angle by animateFloatAsState(if (isExpanded) 180f else 0f, label = "expand")
    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, Modifier.rotate(angle))
}

/** Says that there is nothing to show, why, and what can be done. */
@Composable
fun Message(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    text: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(40.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (text != null) {
            Text(
                text,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        action?.invoke()
    }
}

/** Cards of the same size, as many side by side as their text allows. They widen with it, up to [maxScale] times. */
@Composable
fun <T> TileGrid(
    items: List<T>,
    modifier: Modifier = Modifier,
    tileWidth: Dp = 156.dp,
    maxScale: Float = Float.MAX_VALUE,
    tile: @Composable (T, Modifier) -> Unit,
) {
    val gap = 12.dp
    val width = tileWidth * LocalDensity.current.fontScale.coerceIn(1f, maxScale)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // A single row takes the whole width.
        val columns = ((maxWidth + gap) / (width + gap)).toInt().coerceAtMost(minOf(items.size, 5)).coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            for (row in items.chunked(columns)) {
                Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(gap)) {
                    for (item in row) tile(item, Modifier.weight(1f).fillMaxHeight())
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
