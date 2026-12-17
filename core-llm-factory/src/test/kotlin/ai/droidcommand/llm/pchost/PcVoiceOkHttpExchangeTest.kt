package ai.droidcommand.llm.pchost

import okio.Buffer
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import javax.net.SocketFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcVoiceOkHttpExchangeTest {
    private val address = PcHostAddress("https://pc.example.test:8443/ollama", "pc.example.test", true)
    private val target = PcHostTarget(PcHostKind.OLLAMA, address, "fixture", PcModelLocation.SERVER_LOCAL)
    private val binding = PcVoicePrivateBinding("a".repeat(64), "vpn")
    private val noSockets = object : SocketFactory() {
        override fun createSocket(): Socket = error("unexpected socket")
        override fun createSocket(host: String, port: Int): Socket = error("unexpected socket")
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            error("unexpected socket")
        override fun createSocket(host: InetAddress, port: Int): Socket = error("unexpected socket")
        override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress, localPort: Int): Socket =
            error("unexpected socket")
    }

    @Test
    fun onlyTheApprovedHttpsEndpointIsAccepted() {
        assertEquals("https://pc.example.test:8443/ollama/v1/chat/completions", pcVoiceChatEndpoint(address).toString())
        for (bad in listOf(
            address.copy(host = "other.example.test"),
            PcHostAddress("https://8.8.8.8", "8.8.8.8", true),
            address.copy(base = "http://pc.example.test"),
            address.copy(base = "https://user:secret@pc.example.test"),
            address.copy(base = "https://pc.example.test/x/../test"),
            address.copy(base = "https://pc.example.test/%2f"),
            address.copy(base = "https://pc.example.test?other=1"),
        )) {
            assertNull(pcVoiceChatEndpoint(bad))
        }
    }

    @Test
    fun constructingAndClosingNeverResolvesOrConnects() {
        val exchange = assertNotNull(PcVoiceOkHttpExchange.prepare(target, binding, noSockets, { error("unexpected DNS") }, { true }))
        exchange.close()
        assertNull(exchange.postOnce(byteArrayOf(1)) { error("unexpected credential lookup") })
        exchange.close()
    }

    @Test
    fun endedRouteDoesNotStartTheExchange() {
        var available = true
        val exchange = assertNotNull(PcVoiceOkHttpExchange.prepare(target, binding, noSockets, { error("unexpected DNS") }, { available }))
        available = false
        assertNull(exchange.postOnce(byteArrayOf(1)) { error("unexpected credential lookup") })
    }

    @Test
    fun requestBodyNeverWritesTwice() {
        val sink = Buffer()
        val bytes = "reviewed".encodeToByteArray()
        val body = PcVoiceOnceBody(bytes)
        bytes[0] = 0
        assertTrue(body.isOneShot())
        body.writeTo(sink)
        assertFailsWith<IOException> { body.writeTo(sink) }
        assertEquals("reviewed", sink.readUtf8())
    }
}
