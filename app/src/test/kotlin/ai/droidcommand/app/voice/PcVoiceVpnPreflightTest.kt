package ai.droidcommand.app.voice

import ai.droidcommand.llm.pchost.verifyPcVoiceTlsPeer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.URI

class PcVoiceVpnPreflightTest {
    private val endpoint = URI("https://pc.example.test:8443")
    private val pin = "01".repeat(32)
    private val resolved = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))
    private val targets = mutableListOf<SocketAddress>()
    private var selected = true
    private var resolutions = 0
    private val socket = object : Socket() {
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            targets += endpoint
            // Do not perform real I/O. The platform TLS wrapper will refuse an unconnected socket.
        }
    }

    private fun check(address: URI = endpoint, expectedPin: String = pin): Boolean {
        val bound = PcVoiceVpnSocket(
            isSelected = { selected },
            resolveOnSelectedNetwork = { host ->
                assertEquals("pc.example.test", host)
                resolutions++
                arrayOf(resolved)
            },
            createOnSelectedNetwork = { socket },
        )
        return verifyPcVoiceTlsPeer(address, expectedPin, { selected }, bound::open)
    }

    @Test
    fun usesBoundSocketOnceAndClosesAfterTlsRefusal() {
        assertFalse(check())
        assertEquals(1, resolutions)
        assertEquals(listOf(InetSocketAddress(resolved, 8443)), targets)
        assertTrue(socket.isClosed)
    }

    @Test
    fun missingSelectionInvalidPinAndCleartextNeverReachDns() {
        assertFalse(check(expectedPin = ""))
        assertFalse(check(address = URI("http://pc.example.test:8443")))
        selected = false
        assertFalse(check())
        assertEquals(0, resolutions)
        assertTrue(targets.isEmpty())
    }
}
