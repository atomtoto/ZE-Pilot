package com.atom.zepilot.ui.about

import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import com.atom.zepilot.R
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.Chevron
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.SectionTitle

/** Who makes the app: Atom-Shared's About Me page. */
@Composable
fun AboutMeScreen(onBack: () -> Unit, onFeedback: () -> Unit) {
    val open = rememberLinkOpener()
    val isDark = isSystemInDarkTheme()
    DetailScreen(stringResource(R.string.atom_about_title), onBack) {
        item(key = "hello") {
            CardColumn {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                    Greeting(AtomShared.ABOUT_EMOJI, stringResource(R.string.atom_about_greeting))
                    Text(stringResource(R.string.atom_about_intro))
                }
                // Keep the night skyline in frame and centre the clouds on the ridge.
                Image(
                    painterResource(R.drawable.atom_about_landscape),
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth().aspectRatio(3f),
                    alignment = if (isDark) Alignment.BottomCenter else Alignment.Center,
                    contentScale = ContentScale.Crop,
                )
            }
        }
        item(key = "links") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.atom_about_links))
                CardColumn {
                    for (link in AtomShared.links) {
                        val url = stringResource(link.url)
                        InfoRow(stringResource(link.label), icon = link.icon, trailing = {}, onClick = { open(url) })
                    }
                }
            }
        }
        item(key = "apps") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.atom_about_apps))
                CardColumn {
                    for (other in AtomShared.apps) AppRow(other) { open(other.url) }
                }
            }
        }
        item(key = "thanks") {
            CardColumn {
                Text(stringResource(R.string.atom_about_thanks), Modifier.padding(16.dp))
                InfoRow(stringResource(R.string.atom_about_feedback), icon = R.drawable.ic_chat, onClick = onFeedback)
            }
        }
    }
}

@Composable
private fun AppRow(app: AtomApp, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(app.name) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        supportingContent = { Text(stringResource(app.description)) },
        // The picture of the icon has its own shape.
        leadingContent = { Image(painterResource(app.icon), contentDescription = null, Modifier.size(40.dp)) },
        trailingContent = { Chevron() },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
