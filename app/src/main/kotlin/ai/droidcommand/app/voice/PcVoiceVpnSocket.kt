package ai.droidcommand.app.voice

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Opens one raw socket on the selected network. Callers still need to authenticate the TLS peer. */
internal class PcVoiceVpnSocket(
    private val isSelected: () -> Boolean,
    private val resolveOnSelectedNetwork: (String) -> Array<InetAddress>,
    private val createOnSelectedNetwork: () -> Socket,
) {
    fun open(host: String, port: Int): Socket {
        if (host.isBlank() || port !in 1..65535) throw IOException("Invalid PC endpoint")
        requireSelected()
        val address = resolveOnSelectedNetwork(host).firstOrNull() ?: throw IOException("PC endpoint did not resolve")
        requireSelected()
        val socket = createOnSelectedNetwork()
        try {
            requireSelected()
            socket.connect(InetSocketAddress(address, port), 5_000)
            requireSelected()
            return socket
        } catch (e: Exception) {
            runCatching { socket.close() }.onFailure { e.addSuppressed(it) }
            throw e
        }
    }

    private fun requireSelected() {
        if (!isSelected()) throw IOException("Selected PC VPN is no longer available")
    }
}
