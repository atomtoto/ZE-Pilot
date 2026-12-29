package com.atom.zepilot.ui.about

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.atom.zepilot.R
import com.atom.zepilot.model.FeedbackForm
import com.atom.zepilot.model.FeedbackResult
import com.atom.zepilot.model.emailUrl
import com.atom.zepilot.model.githubIssueUrl
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.MainButton
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.components.SectionTitle
import kotlinx.coroutines.launch

/** Keeps the message, and the sending of it, while the screen turns. */
internal class FeedbackViewModel : ViewModel() {
    val form = FeedbackForm(AtomShared.formspreeEndpoint)

    fun send() {
        viewModelScope.launch { form.send() }
    }
}

/** Atom-Shared's feedback form: to Formspree, with a GitHub issue and an email as other ways. */
@Composable
fun FeedbackScreen(onBack: () -> Unit) {
    val model = viewModel { FeedbackViewModel() }
    val form = model.form
    val open = rememberLinkOpener()
    val subject = stringResource(R.string.atom_feedback_subject)
    // Leaving would cancel the sending, and lose the message.
    BackHandler(form.isSending) {}
    DetailScreen(stringResource(R.string.atom_feedback_title), onBack = { if (!form.isSending) onBack() }) {
        item(key = "message") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardColumn(padding = 16.dp, spacing = 8.dp) {
                    OutlinedTextField(
                        value = form.message,
                        onValueChange = { form.message = it },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !form.isSending,
                        label = { Text(stringResource(R.string.atom_feedback_message)) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        minLines = 5,
                        maxLines = 10,
                    )
                    OutlinedTextField(
                        value = form.email,
                        onValueChange = { form.email = it },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !form.isSending,
                        label = { Text(stringResource(R.string.atom_feedback_address)) },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email),
                        singleLine = true,
                    )
                }
                Note(stringResource(R.string.atom_feedback_sent_to))
            }
        }
        item(key = "send") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MainButton(model::send, Modifier.fillMaxWidth(), enabled = form.canSend) {
                    Icon(painterResource(R.drawable.ic_send), contentDescription = null, Modifier.padding(end = 8.dp).size(18.dp))
                    Text(stringResource(if (form.isSending) R.string.atom_feedback_sending else R.string.atom_feedback_send))
                }
                if (!form.isConfigured) Note(stringResource(R.string.atom_feedback_unconfigured))
                when (form.result) {
                    FeedbackResult.NONE -> Unit
                    FeedbackResult.SENT -> Result(R.string.atom_feedback_success)
                    FeedbackResult.FAILED -> Result(R.string.atom_feedback_failure, isError = true)
                }
            }
        }
        item(key = "other") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.atom_feedback_other))
                CardColumn {
                    // Opening an issue on a private repository only leads to a page not found.
                    val issue = githubIssueUrl(AtomShared.GITHUB_REPOSITORY, form.message)
                        .takeIf { AtomShared.GITHUB_REPOSITORY_IS_PUBLIC }
                    if (issue != null) {
                        InfoRow(
                            stringResource(R.string.atom_feedback_issue), icon = R.drawable.ic_open_in_new, trailing = {},
                            onClick = { if (!form.isSending) open(issue) },
                        )
                    }
                    val email = emailUrl(AtomShared.SUPPORT_EMAIL, subject, form.message)
                    if (email != null) {
                        InfoRow(
                            stringResource(R.string.atom_feedback_email), icon = R.drawable.ic_mail, trailing = {},
                            onClick = { if (!form.isSending) open(email) },
                        )
                    }
                }
                if (AtomShared.GITHUB_REPOSITORY_IS_PUBLIC) Note(stringResource(R.string.atom_feedback_public))
            }
        }
    }
}

@Composable
private fun Result(text: Int, isError: Boolean = false) {
    Text(
        stringResource(text),
        Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}
