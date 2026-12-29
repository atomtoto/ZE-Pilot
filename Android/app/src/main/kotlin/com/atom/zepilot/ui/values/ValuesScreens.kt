package com.atom.zepilot.ui.values

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.model.AppModel
import com.atom.zepilot.model.ValueCategory
import com.atom.zepilot.model.ValueInfo
import com.atom.zepilot.model.matches
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.Demand
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.Message
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.components.ValueRow
import com.atom.zepilot.ui.label
import com.atom.zepilot.ui.theme.appColors

/** The values of one category. */
@Composable
fun CategoryScreen(category: ValueCategory, onBack: () -> Unit, onValue: (String) -> Unit) {
    val app = LocalApp.current
    val values = remember(category) { app.values.of(category) }
    DetailScreen(stringResource(category.label), onBack, spacing = ROW_GAP) { values(values, onValue) }
}

private enum class Filter(@param:StringRes val label: Int) {
    ALL(R.string.filter_all),
    ANSWERED(R.string.filter_answered),
}

/** Every value of the van, to search in. */
@Composable
fun AllValuesScreen(onBack: () -> Unit, onValue: (String) -> Unit) {
    val app = LocalApp.current
    val language = LocalFormatter.current.language
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    val found = app.values.all.filter { it.matches(search, language) && (filter == Filter.ALL || app.hasAnswered(it)) }
    if (filter == Filter.ANSWERED) {
        // Nothing would ever answer if only what already did were asked.
        Demand(app.values.all.filterNot(app::hasAnswered).map { it.id }.toSet())
    }
    DetailScreen(
        title = stringResource(R.string.overview_more),
        onBack = onBack,
        header = {
            SearchField(search) { search = it }
            Row(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
                for (choice in Filter.entries) {
                    FilterChip(filter == choice, { filter = choice }, { Text(stringResource(choice.label)) })
                }
            }
        },
        spacing = ROW_GAP,
    ) {
        if (found.isEmpty()) item { Message(R.drawable.ic_search, stringResource(R.string.values_none)) }
        for ((category, values) in found.groupBy { it.category }) {
            item(key = category) { SectionTitle(stringResource(category.label), Modifier.padding(top = 8.dp, bottom = 6.dp)) }
            values(values, onValue)
        }
    }
}

private fun AppModel.hasAnswered(info: ValueInfo): Boolean =
    info.elementIds(layouts).any { signals[it].hasAnswered }

@Composable
private fun SearchField(text: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.search)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            if (text.isNotEmpty()) {
                IconButton({ onChange("") }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cancel)) }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
    )
}

/** Each row asks for its own value: only what is on screen takes time on the bus. */
private fun LazyListScope.values(values: List<ValueInfo>, onValue: (String) -> Unit) {
    items(values.size, key = { values[it].id }) { index ->
        val info = values[index]
        Demand(remember(info) { setOf(info.id) })
        Surface(shape = shape(isFirst = index == 0, isLast = index == values.lastIndex), color = MaterialTheme.appColors.card) {
            ValueRow(info) { onValue(info.id) }
        }
    }
}

/** Rows this close make one card, although each is an item of its own. */
private val ROW_GAP = 2.dp

private fun shape(isFirst: Boolean, isLast: Boolean): Shape {
    val top = if (isFirst) 16.dp else 4.dp
    val bottom = if (isLast) 16.dp else 4.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}
