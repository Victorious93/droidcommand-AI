package ai.droidcommand.llm.pchost

import java.net.Socket
import java.net.URI
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PcVoiceTlsProbeTest {
    private val address = URI("https://home.example.test:8443")
    private val raw = Socket()
    private val tls = ProbeSocket()
    private var selected = true
    private var openings = 0

    private fun probe() = PcVoiceTlsProbe(
        isSelected = { selected },
        openBoundSocket = { host, port ->
            assertEquals("home.example.test", host)
            assertEquals(8443, port)
            openings++
            raw
        },
        wrapTls = { socket, host, port ->
            assertTrue(socket === raw)
            assertEquals("home.example.test", host)
            assertEquals(8443, port)
            tls
        },
    )

    @Test
    fun checksHttpsIdentityBeforeHandshakeAndClosesSockets() {
        assertTrue(probe().verify(address))
        assertEquals(1, tls.handshakes)
        assertEquals(1, openings)
        assertTrue(raw.isClosed)
        assertTrue(tls.isClosed)
    }

    @Test
    fun refusesABrokenHandshakeWithoutAnotherAttempt() {
        tls.onHandshake = { throw SSLException("synthetic identity refusal") }
        assertFalse(probe().verify(address))
        assertEquals(1, openings)
        assertTrue(raw.isClosed)
        assertTrue(tls.isClosed)
    }

    @Test
    fun changedSelectionDuringHandshakeRefusesEvenWithTlsSuccess() {
        tls.onHandshake = { selected = false }
        assertFalse(probe().verify(address))
        assertEquals(1, tls.handshakes)
        assertTrue(tls.isClosed)
    }

    @Test
    fun noSocketForCleartextOrRevokedSelection() {
        assertFalse(probe().verify(URI("http://home.example.test:8443")))
        selected = false
        assertFalse(probe().verify(address))
        assertEquals(0, openings)
        selected = true
        assertEquals(TalkToPcTlsOutcome.REFUSED_CLEARTEXT, probe().assess(URI("http://home.example.test:8443")))
        assertEquals(0, openings)
    }

    @Test
    fun assessReportsPinMismatchFromHandshake() {
        tls.onHandshake = {
            throw SSLHandshakeException("identity").also {
                it.initCause(java.security.cert.CertificateException("PC public-key pin mismatch"))
            }
        }
        assertEquals(TalkToPcTlsOutcome.PIN_MISMATCH, probe().assess(address))
        assertEquals(1, openings)
        assertTrue(tls.isClosed)
        assertTrue(raw.isClosed)
    }

    private class ProbeSocket : SSLSocket() {
        private var params = SSLParameters()
        private var client = false
        var handshakes = 0
        var onHandshake: () -> Unit = {}

        override fun getSSLParameters() = params
        override fun setSSLParameters(value: SSLParameters) {
            params = value
        }

        override fun startHandshake() {
            assertTrue(client)
            assertEquals("HTTPS", params.endpointIdentificationAlgorithm)
            assertEquals(5_000, soTimeout)
            handshakes++
            onHandshake()
        }

        override fun getInputStream() = error("TLS probe must not read application data")
        override fun getOutputStream() = error("TLS probe must not write application data")
        override fun getSupportedCipherSuites() = emptyArray<String>()
        override fun getEnabledCipherSuites() = emptyArray<String>()
        override fun setEnabledCipherSuites(suites: Array<out String>) = Unit
        override fun getSupportedProtocols() = emptyArray<String>()
        override fun getEnabledProtocols() = emptyArray<String>()
        override fun setEnabledProtocols(protocols: Array<out String>) = Unit
        override fun getSession(): SSLSession = error("Probe does not rely on session getters")
        override fun addHandshakeCompletedListener(listener: javax.net.ssl.HandshakeCompletedListener) = Unit
        override fun removeHandshakeCompletedListener(listener: javax.net.ssl.HandshakeCompletedListener) = Unit
        override fun setUseClientMode(mode: Boolean) {
            client = mode
        }

        override fun getUseClientMode() = client
        override fun setNeedClientAuth(need: Boolean) = Unit
        override fun getNeedClientAuth() = false
        override fun setWantClientAuth(want: Boolean) = Unit
        override fun getWantClientAuth() = false
        override fun setEnableSessionCreation(flag: Boolean) = Unit
        override fun getEnableSessionCreation() = true
    }
}
