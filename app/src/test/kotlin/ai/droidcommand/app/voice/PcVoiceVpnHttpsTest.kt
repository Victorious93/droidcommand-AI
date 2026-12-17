package ai.droidcommand.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

class PcVoiceVpnHttpsTest {
    private val endpoint = URI("https://home.example.test:8443/model")
    private val tls = SSLSocketFactory.getDefault() as SSLSocketFactory

    @Test
    fun selectedVpnPreparesUnconnectedHttpsWithoutProxyRedirectsOrCache() {
        val fake = FakeHttps(endpoint.toURL()).apply { instanceFollowRedirects = true }
        val hostnameVerifier = fake.hostnameVerifier
        val resolve = PcVoiceVpnHttps({ true }) { url, proxy ->
            assertEquals(endpoint.toASCIIString(), url.toExternalForm())
            assertSame(Proxy.NO_PROXY, proxy)
            fake
        }

        assertSame(fake, resolve.prepare(endpoint, tls))
        assertSame(hostnameVerifier, fake.hostnameVerifier)
        assertSame(tls, fake.sslSocketFactory)
        assertFalse(fake.instanceFollowRedirects)
        assertFalse(fake.useCaches)
        assertFalse(fake.connectCalled)
    }

    @Test
    fun absentSelectedVpnOrInvalidEndpointNeverOpens() {
        val noVpn = PcVoiceVpnHttps({ false }) { _, _ -> error("must not open") }
        assertNull(noVpn.prepare(endpoint, tls))
        val available = PcVoiceVpnHttps({ true }) { _, _ -> error("must not open") }
        val invalid = listOf("http://home.example.test", "https://user@home.example.test", "https://home.example.test/#id")
        for (address in invalid) {
            assertNull(available.prepare(URI(address), tls))
        }
    }

    @Test
    fun selectionLostDuringPreparationClosesTheConnection() {
        var selected = true
        val fake = FakeHttps(endpoint.toURL())
        val resolve = PcVoiceVpnHttps({ selected }) { _, _ ->
            selected = false
            fake
        }

        assertNull(resolve.prepare(endpoint, tls))
        assertTrue(fake.closed)
        assertFalse(fake.connectCalled)
    }

    @Test
    fun vpnOpenFailureIsNotRetried() {
        var opened = 0
        val resolve = PcVoiceVpnHttps({ true }) { _, _ ->
            opened++
            throw IOException("unavailable")
        }

        assertNull(resolve.prepare(endpoint, tls))
        assertEquals(1, opened)
    }

    private class FakeHttps(url: URL) : HttpsURLConnection(url) {
        var closed = false
        var connectCalled = false

        override fun disconnect() {
            closed = true
        }

        override fun usingProxy() = false

        override fun connect() {
            connectCalled = true
        }

        override fun getCipherSuite(): String = error("no handshake")

        override fun getLocalCertificates(): Array<Certificate>? = null

        override fun getServerCertificates(): Array<Certificate> = error("no handshake")
    }
}
