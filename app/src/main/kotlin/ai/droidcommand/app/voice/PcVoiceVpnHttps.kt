package ai.droidcommand.app.voice

import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.net.URLConnection
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

/**
 * Prepares one unconnected HTTPS request on an already selected VPN. No credential is accepted
 * here. This is not peer proof: a caller still needs the additive pinned trust manager, normal
 * hostname verification and a successful credential-free preflight before using credentials.
 */
internal class PcVoiceVpnHttps(
    private val isSelectedVpnAvailable: () -> Boolean,
    private val openOnSelectedNetwork: (URL, Proxy) -> URLConnection,
) {
    fun prepare(endpoint: URI, pinnedTls: SSLSocketFactory): HttpsURLConnection? {
        if (endpoint.scheme != "https" || endpoint.host == null || endpoint.rawUserInfo != null ||
            endpoint.rawFragment != null || !isSelectedVpnAvailable()
        ) {
            return null
        }
        val connection = try {
            openOnSelectedNetwork(endpoint.toURL(), Proxy.NO_PROXY)
        } catch (_: IOException) {
            return null
        }
        if (connection !is HttpsURLConnection) return null
        if (!isSelectedVpnAvailable()) {
            connection.disconnect()
            return null
        }
        return connection.apply {
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = 5_000
            readTimeout = 5_000
            sslSocketFactory = pinnedTls
            // Retain the platform hostname verifier; the pin does not replace it.
        }
    }
}
