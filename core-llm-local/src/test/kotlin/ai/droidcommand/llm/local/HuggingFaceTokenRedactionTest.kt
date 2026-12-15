package ai.droidcommand.llm.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HuggingFaceTokenRedactionTest {
    @Test
    fun `hf_ tokens and Bearer values are stripped from log text`() {
        val token = "hf_AbCdEfGhIjKlMnOpQr123"
        val leaked = "Hugging Face request failed: Bearer $token from https://huggingface.co/api"
        val redacted = HuggingFaceTokenRedaction.redact(leaked, token)
        assertFalse(redacted.contains(token))
        assertFalse(redacted.contains("hf_AbCd"))
        assertTrue(redacted.contains(HuggingFaceTokenRedaction.PLACEHOLDER))
    }

    @Test
    fun `authorization headers never keep the secret`() {
        val token = "hf_SECRETVALUE999"
        val headers = mapOf(
            "Authorization" to "Bearer $token",
            "Accept" to "application/json",
        )
        val redacted = HuggingFaceTokenRedaction.redactHeaders(headers, token)
        assertEquals("Bearer ${HuggingFaceTokenRedaction.PLACEHOLDER}", redacted.getValue("Authorization"))
        assertEquals("application/json", redacted.getValue("Accept"))
        assertFalse(redacted.values.any { it.contains(token) })
    }

    @Test
    fun `a settings backup blob that names the token is flagged`() {
        assertTrue(HuggingFaceTokenRedaction.backupMentionsToken("huggingface.hub.token=hf_abc"))
        assertTrue(HuggingFaceTokenRedaction.backupMentionsToken("""{"hf_token":"hf_abc"}"""))
        assertFalse(HuggingFaceTokenRedaction.backupMentionsToken("modelShelfEnabled=true\nbrainEnabled=false\n"))
    }

    @Test
    fun `client error text never repeats a supplied token`() {
        val token = "hf_LIVELOOKALIKE123456"
        val http = HuggingFaceHttp { _, _ ->
            throw java.io.IOException("upstream said Bearer $token")
        }
        val client = HuggingFaceGgufClient(http) { token }
        val failed = assertIs<HuggingFaceSearchResult.Failed>(client.search("qwen"))
        assertFalse(failed.reason.contains(token))
        assertTrue(failed.reason.contains(HuggingFaceTokenRedaction.PLACEHOLDER))
    }
}
