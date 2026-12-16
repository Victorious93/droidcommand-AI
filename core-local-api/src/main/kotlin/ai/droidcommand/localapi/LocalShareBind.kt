package ai.droidcommand.localapi

import java.net.InetAddress

/**
 * Bind rules for the on-phone model server: loopback only, never all interfaces, never LAN.
 */
object LocalShareBind {
    const val HOST = "127.0.0.1"
    const val MIN_PORT = 1024
    const val MAX_PORT = 65535

    fun loopback(): InetAddress = InetAddress.getByName(HOST)

    fun requireLoopback(address: InetAddress): InetAddress {
        require(address.isLoopbackAddress) {
            "The on-phone model server only binds to 127.0.0.1, never to ${address.hostAddress}"
        }
        require(address.hostAddress == HOST || address.isLoopbackAddress) {
            "The on-phone model server only binds to 127.0.0.1"
        }
        return address
    }

    fun requirePort(port: Int): Int {
        require(port == 0 || port in MIN_PORT..MAX_PORT) {
            "Pick a port from $MIN_PORT to $MAX_PORT, or 0 for a random high port. Got $port."
        }
        return port
    }

    fun isLoopbackHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val name = host.substringBefore('%').substringBefore(':').trim().lowercase()
        return name == "127.0.0.1" || name == "localhost" || name == "::1" || name == "[::1]"
    }
}
