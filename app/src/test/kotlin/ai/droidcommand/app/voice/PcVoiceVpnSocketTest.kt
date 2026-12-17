package ai.droidcommand.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress

class PcVoiceVpnSocketTest {
    private val first = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))
    private val next = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 2))
    private val sock = RecordedSocket()
    private var selected = true
    private var opens = 0
    private var resolutions = 0

    private fun opener(resolve: () -> Array<InetAddress> = { arrayOf(first, next) }) = PcVoiceVpnSocket(
        isSelected = { selected },
        resolveOnSelectedNetwork = {
            assertEquals("pc.example.test", it)
            resolutions++
            resolve()
        },
        createOnSelectedNetwork = {
            opens++
            sock
        },
    )

    @Test
    fun connectsOnceToTheFirstAddressWithABoundedTimeout() {
        assertSame(sock, opener().open("pc.example.test", 443))
        assertEquals(listOf(InetSocketAddress(first, 443)), sock.targets)
        assertEquals(5_000, sock.deadline)
        assertEquals(1, opens)
    }

    @Test
    fun failedConnectClosesWithoutTryingAnotherAddress() {
        sock.afterConnect = { throw IOException("fixture connection failure") }
        refuse { opener().open("pc.example.test", 443) }
        assertEquals(listOf(InetSocketAddress(first, 443)), sock.targets)
        assertEquals(1, opens)
        assertTrue(sock.isClosed)
    }

    @Test
    fun lostSelectionAfterDnsOrDuringConnectionRefuses() {
        val dnsLoss = opener {
            selected = false
            arrayOf(first)
        }
        refuse { dnsLoss.open("pc.example.test", 443) }
        assertEquals(0, opens)

        selected = true
        sock.afterConnect = { selected = false }
        refuse { opener().open("pc.example.test", 443) }
        assertEquals(1, opens)
        assertTrue(sock.isClosed)
    }

    @Test
    fun unavailableSelectionNeverResolvesOrOpens() {
        selected = false
        refuse { opener().open("pc.example.test", 443) }
        assertEquals(0, resolutions)
        assertEquals(0, opens)
    }

    private fun refuse(block: () -> Socket) {
        assertThrows(IOException::class.java) { block() }
    }

    private class RecordedSocket : Socket() {
        val targets = mutableListOf<SocketAddress>()
        var deadline = 0
        var afterConnect: () -> Unit = {}

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            targets += endpoint
            deadline = timeout
            afterConnect()
        }
    }
}
