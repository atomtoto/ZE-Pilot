package com.atom.zepilot.ui.values

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.BroadcastDefinition
import com.atom.zepilot.core.RequestDefinition
import com.atom.zepilot.model.AppModel
import com.atom.zepilot.model.ValueInfo
import com.atom.zepilot.model.ValueOrigin
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.Demand
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.FactRow
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.components.Shown
import com.atom.zepilot.ui.components.ValueRow
import com.atom.zepilot.ui.components.name
import com.atom.zepilot.ui.components.shown
import com.atom.zepilot.ui.help
import com.atom.zepilot.ui.icon
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.textOf
import com.atom.zepilot.ui.theme.tabular

/** All that is known about the value [id], which can be one element of an array. */
@Composable
fun ValueScreen(id: String, onBack: () -> Unit, onValue: (String) -> Unit) {
    val app = LocalApp.current
    val info = app.values[id] ?: return
    Demand(remember(id) { setOf(id) })
    val isWholeArray = info.isArray && info.number(id) == null
    val elements = if (isWholeArray) info.elementIds(app.layouts) else emptyList()
    DetailScreen(name(info, id), onBack) {
        if (!isWholeArray) {
            item(key = "now") { Now(info, id) }
            item(key = "history") { HistoryCard(info, id) }
        }
        val texts = listOfNotNull(info.help, info.note(app.layouts))
        if (texts.isNotEmpty()) {
            item(key = "help") { CardColumn(padding = 16.dp, spacing = 8.dp) { for (text in texts) Text(textOf(text)) } }
        }
        item(key = "reliability") { ReliabilityCard(info) }
        elements(info, elements, onValue)
        origins(app, info, id)
    }
}

@Composable
private fun Now(info: ValueInfo, id: String) {
    val shown = shown(info, id)
    val reading = LocalApp.current.signals[id].reading
    CardColumn(padding = 16.dp, spacing = 4.dp) {
        Text(stringResource(R.string.value_now), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        Text(shown.text, style = MaterialTheme.typography.displaySmall.tabular())
        val details = when {
            shown is Shown.Missing -> stringResource(shown.reason)
            reading != null -> "${stringResource(R.string.value_updated)} ${LocalFormatter.current.time(reading.date)}"
            else -> ""
        }
        Text(details, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium.tabular())
    }
}

/** What proves the value on the owner's van. */
@Composable
private fun ReliabilityCard(info: ValueInfo) {
    val app = LocalApp.current
    val evidence = info.evidence(app.variant, app.layouts)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.value_reliability))
        CardColumn {
            if (info.isCalculated) {
                InfoRow(stringResource(R.string.value_calculated), icon = R.drawable.ic_functions)
            } else {
                InfoRow(
                    label(evidence, app.variant.name),
                    icon = evidence.icon,
                    supporting = evidence?.let { stringResource(it.help) },
                )
            }
        }
    }
}

private fun LazyListScope.elements(info: ValueInfo, elements: List<String>, onValue: (String) -> Unit) {
    if (elements.isEmpty()) return
    item(key = "elements") {
        CardColumn { for (element in elements) ValueRow(info, id = element) { onValue(element) } }
    }
}

private fun LazyListScope.origins(app: AppModel, info: ValueInfo, id: String) {
    val origins = info.origins(app.layouts)
    if (origins.isEmpty()) return
    item(key = "originTitle") { SectionTitle(stringResource(R.string.value_origin)) }
    items(origins.size) { index -> OriginCard(app, origins[index]) }
    item(key = "raw") { RawReply(id) }
    val used = origins.flatMap { it.signal.sources }.toSet()
    val sources = app.definition.sources.filter { it.id in used }
    if (sources.isEmpty()) return
    item(key = "sourcesTitle") { SectionTitle(stringResource(R.string.value_sources)) }
    item(key = "sources") {
        val links = LocalUriHandler.current
        CardColumn {
            for (source in sources) {
                InfoRow(source.title, icon = R.drawable.ic_open_in_new, trailing = {}, onClick = { links.openUri(source.url) })
            }
        }
    }
}

@Composable
private fun OriginCard(app: AppModel, origin: ValueOrigin) {
    CardColumn {
        when (val source = origin.source) {
            is RequestDefinition -> {
                val ecu = app.definition.ecu(source.ecu)
                val layout = ecu?.layout(source.layout)
                if (ecu != null) {
                    FactRow(stringResource(R.string.value_computer), listOfNotNull(ecu.name, layout?.name).map { textOf(it) }.joinToString(", "))
                }
                FactRow(stringResource(R.string.value_request), source.send.hex.spaced())
            }
            is BroadcastDefinition -> FactRow(stringResource(R.string.value_frame), source.frame)
        }
    }
}

/** What the van sent, to check how the value was read. */
@Composable
private fun RawReply(id: String) {
    val reading = LocalApp.current.signals[id].reading ?: return
    if (reading.raw.isEmpty()) return
    CardColumn {
        FactRow(stringResource(R.string.value_raw), reading.raw.hex.spaced())
        FactRow(stringResource(R.string.value_updated), LocalFormatter.current.time(reading.date))
    }
}

/** Bytes are easier to read apart. */
private fun String.spaced(): String = chunked(2).joinToString(" ")
