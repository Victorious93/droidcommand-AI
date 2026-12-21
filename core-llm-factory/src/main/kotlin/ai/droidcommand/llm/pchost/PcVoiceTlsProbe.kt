package ai.droidcommand.llm.pchost

import java.io.IOException
import java.net.Socket
import java.net.URI
import java.security.cert.CertificateException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager

/**
 * TLS-only preflight. It does not see a bearer, send an HTTP request, or authorize a later request.
 * The bound opener must use the selected VPN's DNS and socket with a bounded connect timeout.
 * Any later connection must enforce the same peer trust independently.
 */
internal class PcVoiceTlsProbe(
    private val isSelected: () -> Boolean,
    private val openBoundSocket: (String, Int) -> Socket,
    private val wrapTls: (Socket, String, Int) -> SSLSocket,
) {
    fun verify(address: URI): Boolean = assess(address) == TalkToPcTlsOutcome.TRUSTED

    fun assess(address: URI): TalkToPcTlsOutcome {
        if (address.scheme != "https" || address.rawUserInfo != null ||
            address.rawQuery != null || address.rawFragment != null
        ) {
            return TalkToPcTlsOutcome.REFUSED_CLEARTEXT
        }
        if (!isSelected()) return TalkToPcTlsOutcome.SELECTION_LOST
        val host = address.host?.trim('[', ']') ?: return TalkToPcTlsOutcome.UNREACHABLE
        val port = if (address.port == -1) 443 else address.port
        if (port !in 1..65535) return TalkToPcTlsOutcome.UNREACHABLE

        return try {
            openBoundSocket(host, port).use { raw ->
                if (!isSelected()) return TalkToPcTlsOutcome.SELECTION_LOST
                wrapTls(raw, host, port).use { tls ->
                    tls.useClientMode = true
                    tls.soTimeout = 5_000
                    val parameters = tls.sslParameters
                    parameters.endpointIdentificationAlgorithm = "HTTPS"
                    tls.sslParameters = parameters
                    if (!isSelected()) return TalkToPcTlsOutcome.SELECTION_LOST
                    tls.startHandshake()
                    if (isSelected()) TalkToPcTlsOutcome.TRUSTED else TalkToPcTlsOutcome.SELECTION_LOST
                }
            }
        } catch (error: CertificateException) {
            TalkToPcTlsTrust.classify(error)
        } catch (error: IOException) {
            TalkToPcTlsTrust.classify(error)
        } catch (_: SecurityException) {
            TalkToPcTlsOutcome.UNREACHABLE
        }
    }

    companion object {
        fun usingPlatformTrust(
            platformTrust: X509ExtendedTrustManager,
            expectedSpkiSha256: String,
            isSelected: () -> Boolean,
            openBoundSocket: (String, Int) -> Socket,
        ): PcVoiceTlsProbe {
            val trust = PcVoicePinnedTrustManager(platformTrust, expectedSpkiSha256)
            val context = SSLContext.getInstance("TLS")
            context.init(emptyArray(), arrayOf(trust), null) // no client keys, including platform defaults
            val factory = context.socketFactory
            return PcVoiceTlsProbe(isSelected, openBoundSocket) { raw, host, port ->
                factory.createSocket(raw, host, port, true) as SSLSocket
            }
        }
    }
}
