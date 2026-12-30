package com.atom.zepilot.ui.about

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.atom.zepilot.R

/** Opens a link in another app, and says so when none can. */
@Composable
internal fun rememberLinkOpener(): (String) -> Unit {
    val links = LocalUriHandler.current
    var hasFailed by rememberSaveable { mutableStateOf(false) }
    if (hasFailed) {
        AlertDialog(
            onDismissRequest = { hasFailed = false },
            confirmButton = { TextButton({ hasFailed = false }) { Text(stringResource(android.R.string.ok)) } },
            title = { Text(stringResource(R.string.atom_feedback_link_title)) },
            text = { Text(stringResource(R.string.atom_feedback_link_text)) },
        )
    }
    return { url ->
        try {
            links.openUri(url)
        } catch (_: IllegalArgumentException) {
            hasFailed = true
        }
    }
}

/** The first words of a page. The [emoji] is decoration: screen readers skip it. */
@Composable
internal fun Greeting(emoji: String, text: String, modifier: Modifier = Modifier) {
    Text(
        "$emoji $text",
        modifier.semantics {
            heading()
            contentDescription = text
        },
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
    )
}
