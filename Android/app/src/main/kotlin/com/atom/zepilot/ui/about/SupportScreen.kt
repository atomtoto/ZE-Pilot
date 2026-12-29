package com.atom.zepilot.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.shareText

/** Ways to help: Atom-Shared's support page, without the donation that no store accepts. */
@Composable
fun SupportScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val open = rememberLinkOpener()
    val share = stringResource(R.string.atom_support_share)
    DetailScreen(stringResource(R.string.atom_support_title), onBack) {
        item(key = "thanks") {
            CardColumn(padding = 16.dp, spacing = 8.dp) {
                Greeting(AtomShared.SUPPORT_EMOJI, stringResource(R.string.atom_support_greeting))
                Text(stringResource(R.string.atom_support_intro))
            }
        }
        item(key = "spread") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.atom_support_spread))
                CardColumn {
                    InfoRow(
                        share, icon = R.drawable.ic_share, trailing = {},
                        onClick = { context.shareText(AtomShared.APP_NAME, AtomShared.PAGE) },
                    )
                    AtomShared.repository?.let { repository ->
                        InfoRow(
                            stringResource(R.string.atom_support_star), icon = R.drawable.ic_star, trailing = {},
                            onClick = { open(repository) },
                        )
                    }
                }
                Note(stringResource(R.string.atom_support_free), Modifier.padding(top = 2.dp))
            }
        }
    }
}
