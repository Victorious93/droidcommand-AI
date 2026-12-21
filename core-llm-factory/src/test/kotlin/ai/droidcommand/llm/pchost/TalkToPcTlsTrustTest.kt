package ai.droidcommand.llm.pchost

import java.net.ConnectException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TalkToPcTlsTrustTest {
    @Test
    fun `a pin is a 64-character public-key hash not a password`() {
        assertEquals("ab".repeat(32), TalkToPcPin.normalize("AB".repeat(32)))
        assertEquals("ab".repeat(32), TalkToPcPin.normalize("sha256/" + "ab:".repeat(32).dropLast(1)))
        assertNull(TalkToPcPin.normalize("password"))
        assertNull(TalkToPcPin.normalize("-----BEGIN CERTIFICATE-----"))
        assertNull(TalkToPcPin.normalize("sk-secret"))
        assertFalse(TalkToPcPin.isValid("not-a-pin"))
        assertTrue(TalkToPcPin.isValid("0".repeat(64)))
    }

    @Test
    fun `classify maps pin mismatch separately from an unreachable host`() {
        val pin = CertificateException("PC public-key pin mismatch")
        assertEquals(TalkToPcTlsOutcome.PIN_MISMATCH, TalkToPcTlsTrust.classify(SSLHandshakeException("wrapped", pin)))
        assertEquals(TalkToPcTlsOutcome.UNTRUSTED_CERTIFICATE, TalkToPcTlsTrust.classify(CertificateException("path")))
        assertEquals(TalkToPcTlsOutcome.UNREACHABLE, TalkToPcTlsTrust.classify(ConnectException("refused")))
        assertEquals(
            TalkToPcTlsOutcome.INVALID_PIN,
            TalkToPcTlsTrust.classify(IllegalArgumentException("Invalid PC public-key pin")),
        )
    }
}
