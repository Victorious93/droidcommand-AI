package ai.droidcommand.llm.pchost

import java.net.Socket
import java.net.URI
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Checks the approved PC's TLS identity on an owner-bound socket with platform trust and the
 * independently pinned key. For a worker thread only; the result cannot authorize another socket
 * or prove model locality. No token, HTTP request, or client key is involved.
 */
fun verifyPcVoiceTlsPeer(
    address: URI,
    expectedSpkiSha256: String,
    isSelectionCurrent: () -> Boolean,
    openBoundSocket: (String, Int) -> Socket,
): Boolean {
    if (!isSelectionCurrent()) return false
    val probe = try {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        val platform = factory.trustManagers.filterIsInstance<X509ExtendedTrustManager>().singleOrNull() ?: return false
        PcVoiceTlsProbe.usingPlatformTrust(platform, expectedSpkiSha256, isSelectionCurrent, openBoundSocket)
    } catch (_: GeneralSecurityException) {
        return false
    } catch (_: IllegalArgumentException) {
        return false
    } catch (_: SecurityException) {
        return false
    }
    return probe.verify(address)
}
