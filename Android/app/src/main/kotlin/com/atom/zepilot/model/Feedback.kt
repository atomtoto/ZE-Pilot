package com.atom.zepilot.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/* The feedback form of Atom's apps: the same rules as Atom-Shared's `FeedbackModel` on iOS. */

enum class FeedbackResult { NONE, SENT, FAILED }

class FeedbackForm(
    private val endpoint: String?,
    /** Posts a JSON body and gives back the status of the answer. */
    private val post: suspend (url: String, body: String) -> Int = ::postJson,
) {
    var message by mutableStateOf("")
    var email by mutableStateOf("")
    var isSending by mutableStateOf(false)
        private set
    var result by mutableStateOf(FeedbackResult.NONE)
        private set

    val isConfigured = isFormspree(endpoint)
    val canSend get() = isConfigured && !isSending && message.isNotBlank()

    /** A message that could not be sent stays, for another try. */
    suspend fun send() {
        if (!canSend) return
        val url = endpoint ?: return
        val sent = message
        val replyTo = email.trim()
        val fields = buildMap {
            put("message", JsonPrimitive(sent))
            if (replyTo.isNotEmpty()) put("email", JsonPrimitive(replyTo))
        }
        isSending = true
        result = FeedbackResult.NONE
        try {
            if (post(url, JsonObject(fields).toString()) in 200..299) {
                if (message == sent) message = ""
                result = FeedbackResult.SENT
            } else {
                result = FeedbackResult.FAILED
            }
        } catch (_: IOException) {
            result = FeedbackResult.FAILED
        } finally {
            isSending = false
        }
    }
}

/** Only a form of Formspree, over HTTPS, is ever sent to. */
private fun isFormspree(endpoint: String?): Boolean {
    val uri = endpoint?.let { runCatching { URI(it) }.getOrNull() } ?: return false
    val path = uri.rawPath.orEmpty()
    return uri.scheme.equals("https", ignoreCase = true) && uri.host.equals("formspree.io", ignoreCase = true) &&
        uri.rawUserInfo == null && path.startsWith("/f/") && path.length > 3
}

private suspend fun postJson(url: String, body: String): Int = withContext(Dispatchers.IO) {
    val data = body.encodeToByteArray()
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = TIMEOUT
        connection.readTimeout = TIMEOUT
        connection.instanceFollowRedirects = false
        connection.doOutput = true
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setFixedLengthStreamingMode(data.size)
        connection.outputStream.use { it.write(data) }
        connection.responseCode
    } finally {
        connection.disconnect()
    }
}

private const val TIMEOUT = 15_000

/** A new issue of `owner/name` with the message in it, or null when that is not a repository. */
fun githubIssueUrl(repository: String, message: String): String? {
    val parts = repository.split('/')
    val isName = { part: String ->
        part.isNotEmpty() && part != "." && part != ".." && part.all { it.isAsciiLetterOrDigit() || it in "-_." }
    }
    if (parts.size != 2 || !parts.all(isName)) return null
    return "https://github.com/$repository/issues/new?title=Feedback&body=${percentEncode(message)}"
}

/** A `mailto:` link with the message in it, or null when the address cannot be one. */
fun emailUrl(address: String, subject: String, message: String): String? {
    if (address.any { it.isWhitespace() } || address.count { it == '@' } != 1) return null
    if (address.startsWith('@') || address.endsWith('@')) return null
    return "mailto:$address?subject=${percentEncode(subject)}&body=${percentEncode(message)}"
}

private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

/** Encodes '+', '&' and '=' too, so that neither GitHub nor a mail app reads them as something else. */
private fun percentEncode(text: String): String = buildString {
    for (byte in text.encodeToByteArray()) {
        val character = byte.toInt().toChar()
        if (character.isAsciiLetterOrDigit() || character in "-._~") {
            append(character)
        } else {
            append('%').append("%02X".format(byte.toInt() and 0xFF))
        }
    }
}
