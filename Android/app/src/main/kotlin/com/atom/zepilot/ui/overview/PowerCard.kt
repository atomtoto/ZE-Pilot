package com.atom.zepilot.ui.overview

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.DerivedValues
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.LARGE_TEXT
import com.atom.zepilot.ui.components.NO_VALUE
import com.atom.zepilot.ui.theme.appColors
import com.atom.zepilot.ui.theme.tabular
import kotlin.math.abs

private const val LOWEST = -30f
private const val HIGHEST = 50f

/** Under this, the number shown is zero: the van neither uses nor recovers. */
private const val NOTHING = 0.05

/** The power of the battery: to the left it fills, to the right it is used. */
@Composable
internal fun PowerCard(onClick: () -> Unit) {
    val formatter = LocalFormatter.current
    val power = LocalApp.current.signals[DerivedValues.POWER].value
    val isUsing = power != null && power >= NOTHING
    val isRecovering = power != null && power <= -NOTHING
    val number = power?.let { formatter.quantity(abs(it), "kW", decimals = 1).text } ?: NO_VALUE
    val description = when {
        isUsing -> stringResource(R.string.power_accessibility_using, number)
        isRecovering -> stringResource(R.string.power_accessibility_recovering, number)
        else -> "${stringResource(R.string.power_title)}${formatter.colon}$number"
    }
    CardColumn(Modifier.semantics(mergeDescendants = true) { contentDescription = description }, onClick = onClick, padding = 16.dp, spacing = 8.dp) {
        Text(
            stringResource(R.string.power_title),
            Modifier.clearAndSetSemantics { },
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            number,
            Modifier.fillMaxWidth().clearAndSetSemantics { },
            style = MaterialTheme.typography.headlineMedium.tabular(),
            textAlign = TextAlign.Center,
        )
        PowerBar(power)
        val recovering = @Composable { Side(R.string.power_recovering, R.drawable.ic_eco, isRecovering, MaterialTheme.colorScheme.tertiary) }
        val using = @Composable { Side(R.string.power_using, R.drawable.ic_bolt, isUsing, MaterialTheme.colorScheme.primary) }
        if (LocalDensity.current.fontScale > LARGE_TEXT) {
            // One line each, still on their side.
            Column(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
                recovering()
                Box(Modifier.align(Alignment.End)) { using() }
            }
        } else {
            Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, Arrangement.SpaceBetween) {
                recovering()
                using()
            }
        }
    }
}

/** The word of one side, in its color while the power is on that side. */
@Composable
private fun Side(text: Int, @DrawableRes icon: Int, isActive: Boolean, color: Color) {
    val shown = if (isActive) color else MaterialTheme.colorScheme.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp), tint = shown)
        Text(stringResource(text), color = shown, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun PowerBar(power: Double?) {
    val shown by animateFloatAsState(
        targetValue = (power ?: 0.0).toFloat().coerceIn(LOWEST, HIGHEST),
        animationSpec = spring(stiffness = 120f),
        label = "power",
    )
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val zero = MaterialTheme.colorScheme.onSurfaceVariant
    val using = MaterialTheme.appColors.line
    val recovering = MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.fillMaxWidth().height(28.dp)) {
        val margin = 4.dp.toPx()
        val bar = Rect(0f, margin, size.width, size.height - margin)
        val origin = size.width * -LOWEST / (HIGHEST - LOWEST)
        val end = size.width * (shown - LOWEST) / (HIGHEST - LOWEST)
        val outline = Path().apply { addRoundRect(RoundRect(bar, CornerRadius(bar.height / 2))) }
        clipPath(outline) {
            drawRect(track, bar.topLeft, bar.size)
            drawRect(
                if (shown < 0) recovering else using,
                Offset(minOf(origin, end), bar.top),
                Size(abs(end - origin), bar.height),
            )
        }
        val mark = 2.dp.toPx()
        drawRoundRect(zero, Offset(origin - mark / 2, 0f), Size(mark, size.height), CornerRadius(mark / 2))
    }
}
