package com.atom.zepilot.model

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

private const val ENDPOINT = "https://formspree.io/f/abcdefgh"

class FeedbackTest {
    private val sent = mutableListOf<Pair<String, Map<String, String>>>()

    private fun form(endpoint: String? = ENDPOINT, status: () -> Int = { 200 }) =
        FeedbackForm(endpoint) { url, body ->
            sent += url to Json.parseToJsonElement(body).jsonObject.mapValues { it.value.jsonPrimitive.content }
            status()
        }

    @Test
    fun sendsTheMessageAndTheAddressAndThenForgetsTheMessage() = runTest {
        val form = form()
        form.message = "The range is \"wrong\"\nsince yesterday."
        form.email = "  owner@example.com "
        form.send()
        assertEquals(
            listOf(ENDPOINT to mapOf("message" to "The range is \"wrong\"\nsince yesterday.", "email" to "owner@example.com")),
            sent,
        )
        assertEquals(FeedbackResult.SENT, form.result)
        assertEquals("", form.message)
        assertFalse(form.isSending)
    }

    @Test
    fun leavesOutAnEmptyAddress() = runTest {
        val form = form()
        form.message = "Hello"
        form.email = "   "
        form.send()
        assertEquals(mapOf("message" to "Hello"), sent.single().second)
    }

    @Test
    fun keepsTheMessageThatCouldNotBeSent() = runTest {
        for (status in listOf<() -> Int>({ 422 }, { 302 }, { throw IOException("no network") })) {
            val form = form(status = status)
            form.message = "Hello"
            form.send()
            assertEquals(FeedbackResult.FAILED, form.result)
            assertEquals("Hello", form.message)
            assertTrue(form.canSend)
        }
    }

    @Test
    fun sendsNothingWithoutAMessageOrAFormspreeForm() = runTest {
        val empty = form()
        empty.message = " \n"
        assertFalse(empty.canSend)
        empty.send()
        for (endpoint in listOf(
            null, "", "http://formspree.io/f/abc", "https://example.com/f/abc", "https://formspree.io/forms/abc",
            "https://formspree.io/f/", "https://me@formspree.io/f/abc", "not a url",
        )) {
            val form = form(endpoint)
            form.message = "Hello"
            assertFalse(endpoint.orEmpty(), form.isConfigured)
            form.send()
        }
        assertTrue(sent.isEmpty())
    }

    @Test
    fun putsTheMessageInAnIssueAndInAnEmail() {
        assertEquals(
            "https://github.com/atomtoto/ZE-Pilot/issues/new?title=Feedback&body=1%2B1%3D2%20%26%20%C3%A9",
            githubIssueUrl("atomtoto/ZE-Pilot", "1+1=2 & é"),
        )
        assertEquals(
            "mailto:owner@example.com?subject=ZE%20Pilot%20feedback&body=a%0Ab%3F",
            emailUrl("owner@example.com", "ZE Pilot feedback", "a\nb?"),
        )
        for (repository in listOf("", "atomtoto", "atomtoto/", "a/b/c", "../b", "a b/c")) {
            assertNull(repository, githubIssueUrl(repository, ""))
        }
        for (address in listOf("", "owner", "@example.com", "owner@", "a@b@c", "a b@example.com")) {
            assertNull(address, emailUrl(address, "", ""))
        }
    }
}
