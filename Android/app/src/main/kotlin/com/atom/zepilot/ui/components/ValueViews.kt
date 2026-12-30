package com.atom.zepilot.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.ReadingStatus
import com.atom.zepilot.core.SignalIds
import com.atom.zepilot.model.AppModel
import com.atom.zepilot.model.Quantity
import com.atom.zepilot.model.SignalStore
import com.atom.zepilot.model.ValueIds
import com.atom.zepilot.model.ValueInfo
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.icon
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.textOf
import com.atom.zepilot.ui.theme.appColors
import com.atom.zepilot.ui.theme.tabular
import kotlin.math.roundToInt

/** Shown in place of a value that is not known now. */
const val NO_VALUE = "—"

/** What a value is right now, or why it is not known. */
sealed interface Shown {
    data class Known(override val quantity: Quantity) : Shown
    data class Missing(@param:StringRes val reason: Int) : Shown {
        override val quantity: Quantity? get() = null
    }

    val quantity: Quantity?
    val text: String get() = quantity?.text ?: NO_VALUE
}

/** Follows the value [id]: [info] itself, or one element of it. */
@Composable
fun shown(info: ValueInfo, id: String = info.id): Shown {
    val app = LocalApp.current
    val store = app.signals[id]
    val value = store.value
    return when {
        value != null -> Shown.Known(quantity(info, value))
        store.text != null -> Shown.Known(Quantity(store.text.orEmpty()))
        else -> Shown.Missing(app.absence(info, store))
    }
}

/** [value] as this van means it: a state has a name, a number has a unit. */
@Composable
fun quantity(info: ValueInfo, value: Double): Quantity {
    val app = LocalApp.current
    val formatter = LocalFormatter.current
    val state = info.stateName(value, app.layouts)
    return if (state != null) Quantity(formatter.text(state)) else formatter.quantity(value, info.unit, info.decimals(app.layouts))
}

/** The present number of a signal, for the screens that place it themselves. */
@Composable
fun shown(id: String): Shown {
    val info = LocalApp.current.values[id] ?: return Shown.Missing(R.string.value_unsupported)
    return shown(info, id)
}

@StringRes
private fun AppModel.absence(info: ValueInfo, store: SignalStore): Int {
    val reading = store.reading
    return when {
        !isLive -> R.string.value_not_connected
        reading == null -> if (info.isProvided(layouts)) R.string.value_not_read else R.string.value_unsupported
        reading.status == ReadingStatus.INVALID -> R.string.value_invalid
        reading.status == ReadingStatus.UNSUPPORTED -> R.string.value_unsupported
        else -> R.string.value_old
    }
}

/** The name of a value, or of one element of an array. */
@Composable
fun name(info: ValueInfo, id: String = info.id): String {
    val number = info.number(id) ?: return textOf(info.name)
    return when (info.id) {
        SignalIds.CELL -> stringResource(R.string.battery_cell_n, number)
        ValueIds.MODULE -> stringResource(R.string.battery_module_n, number)
        else -> "${textOf(info.name)} $number"
    }
}

/** A key value in a card of its own. */
@Composable
fun ValueTile(info: ValueInfo, @DrawableRes icon: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shown = shown(info)
    Surface(onClick, modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.appColors.card) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                name(info),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
            )
            Text(emphasized(shown.quantity), style = MaterialTheme.typography.titleLarge.tabular())
            if (shown is Shown.Missing) Reason(shown)
        }
    }
}

/** The number is what is read first. A smaller unit also keeps the longest ones on one line. */
@Composable
private fun emphasized(quantity: Quantity?): AnnotatedString = buildAnnotatedString {
    val unit = quantity?.unit
    if (unit == null || unit == "%") {
        append(quantity?.text ?: NO_VALUE)
    } else {
        append(quantity.number + quantity.separator)
        withStyle(SpanStyle(fontSize = MaterialTheme.typography.titleMedium.fontSize)) { append(unit) }
    }
}

@Composable
private fun Reason(missing: Shown.Missing) {
    Text(
        stringResource(missing.reason),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
}

/** A value in a list: its name, what it is now, and how well it is known. [detail] goes under the name. */
@Composable
fun ValueRow(
    info: ValueInfo,
    modifier: Modifier = Modifier,
    id: String = info.id,
    detail: String? = null,
    onClick: () -> Unit,
) {
    val app = LocalApp.current
    val shown = shown(info, id)
    val clickable = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
    val value = when {
        // An array has no value of its own: its elements are on the next screen.
        info.isArray && id == info.id -> ""
        else -> shown.text
    }
    Row(
        clickable.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NameAndValue(
            name = {
                Text(name(info, id), style = MaterialTheme.typography.bodyLarge)
                if (detail != null) {
                    Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            },
            reason = { if (value.isNotEmpty() && shown is Shown.Missing) Reason(shown) },
            value = value,
            modifier = Modifier.weight(1f),
        )
        EvidenceIcon(info, app)
    }
}

/** Side by side, or one above the other when the text is large. */
@Composable
private fun NameAndValue(
    name: @Composable () -> Unit,
    reason: @Composable () -> Unit,
    value: String,
    modifier: Modifier = Modifier,
) {
    val style = MaterialTheme.typography.bodyLarge.tabular()
    if (LocalDensity.current.fontScale > LARGE_TEXT) {
        Column(modifier) {
            name()
            if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.titleMedium.tabular())
            reason()
        }
    } else {
        Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                name()
                reason()
            }
            if (value.isNotEmpty()) Text(value, Modifier.atMost(0.55f), style = style, textAlign = TextAlign.End)
        }
    }
}

/** As wide as it needs, up to this [share] of the row: the name has the rest. */
private fun Modifier.atMost(share: Float) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = (constraints.maxWidth * share).roundToInt()))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** From this size of text on, what is side by side no longer fits. */
const val LARGE_TEXT = 1.4f

@Composable
fun EvidenceIcon(info: ValueInfo, app: AppModel = LocalApp.current) {
    val evidence = info.evidence(app.variant, app.layouts)
    Icon(
        painterResource(if (info.isCalculated) R.drawable.ic_functions else evidence.icon),
        contentDescription = if (info.isCalculated) stringResource(R.string.value_calculated) else label(evidence, app.variant.name),
        modifier = Modifier.size(18.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A name and a number that is not one of the van's own values. */
@Composable
fun FigureRow(name: String, value: String, reason: String? = null, onClick: (() -> Unit)? = null) {
    NameAndValue(
        name = { Text(name, style = MaterialTheme.typography.bodyLarge) },
        reason = {
            if (reason != null) {
                Text(reason, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        },
        value = value,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
