package ai.droidcommand.llm.pchost

import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Result of the Talk to PC TLS identity check. This is not model listing and not
 * model execution. [TRUSTED] only means the approved public-key pin matched on
 * this handshake.
 */
enum class TalkToPcTlsOutcome {
    TRUSTED,
    REFUSED_CLEARTEXT,
    SELECTION_LOST,
    UNREACHABLE,
    PIN_MISMATCH,
    UNTRUSTED_CERTIFICATE,
    INVALID_PIN,
}

/** Owner-approved PC public-key pin: lowercase hex SHA-256 of the leaf SubjectPublicKeyInfo. Not a secret. */
object TalkToPcPin {
    private val SHA256_HEX = Regex("[0-9a-f]{64}")

    fun isValid(value: String): Boolean = SHA256_HEX.matches(value)

    /**
     * Accepts a 64-character hex fingerprint, with optional spaces, colons, or a `sha256/` prefix.
     * Rejects PEM, passwords, and anything else. Never stores the raw typed string if it does not match.
     */
    fun normalize(raw: String): String? {
        val trimmed = raw.trim().lowercase()
            .removePrefix("sha256/")
            .removePrefix("sha256:")
            .filter { it in '0'..'9' || it in 'a'..'f' }
        return trimmed.takeIf(::isValid)
    }
}

fun interface TalkToPcPeerVerifier {
    fun assess(address: URI, expectedSpkiSha256: String): TalkToPcTlsOutcome
}

/**
 * Credential-free TLS identity check using the existing Talk to PC pin + platform trust
 * ([PcVoicePinnedTrustManager] / [verifyPcVoiceTlsPeer]). No bearer, no HTTP, no model run.
 */
object TalkToPcTlsTrust {
    fun classify(error: Throwable): TalkToPcTlsOutcome {
        val chain = generateSequence(error) { it.cause }.toList()
        if (chain.any { it is IllegalArgumentException && it.message?.contains("public-key pin") == true }) {
            return TalkToPcTlsOutcome.INVALID_PIN
        }
        if (chain.any { it is CertificateException && it.message?.contains("pin mismatch") == true }) {
            return TalkToPcTlsOutcome.PIN_MISMATCH
        }
        if (chain.any { it is CertificateException || it is SSLHandshakeException || it is SSLPeerUnverifiedException }) {
            return TalkToPcTlsOutcome.UNTRUSTED_CERTIFICATE
        }
        if (chain.any {
                it is ConnectException || it is SocketTimeoutException ||
                    it is UnknownHostException || it is NoRouteToHostException
            }
        ) {
            return TalkToPcTlsOutcome.UNREACHABLE
        }
        return TalkToPcTlsOutcome.UNREACHABLE
    }

    fun assess(
        address: URI,
        expectedSpkiSha256: String,
        isSelectionCurrent: () -> Boolean,
        openBoundSocket: (String, Int) -> Socket,
    ): TalkToPcTlsOutcome {
        if (address.scheme != "https") return TalkToPcTlsOutcome.REFUSED_CLEARTEXT
        if (!TalkToPcPin.isValid(expectedSpkiSha256)) return TalkToPcTlsOutcome.INVALID_PIN
        if (!isSelectionCurrent()) return TalkToPcTlsOutcome.SELECTION_LOST
        val probe = try {
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            factory.init(null as KeyStore?)
            val platform = factory.trustManagers.filterIsInstance<X509ExtendedTrustManager>().singleOrNull()
                ?: return TalkToPcTlsOutcome.UNTRUSTED_CERTIFICATE
            PcVoiceTlsProbe.usingPlatformTrust(platform, expectedSpkiSha256, isSelectionCurrent, openBoundSocket)
        } catch (error: IllegalArgumentException) {
            return TalkToPcTlsOutcome.INVALID_PIN
        } catch (_: GeneralSecurityException) {
            return TalkToPcTlsOutcome.UNTRUSTED_CERTIFICATE
        } catch (_: SecurityException) {
            return TalkToPcTlsOutcome.UNREACHABLE
        }
        return probe.assess(address)
    }

    /**
     * Default verifier: process sockets, platform trust, owner pin. Not the Android VPN binder
     * ([verifyPcVoiceOnSelectedVpn]); that path stays separate and is not claimed here.
     */
    fun platformVerifier(
        isSelectionCurrent: () -> Boolean = { true },
        openBoundSocket: (String, Int) -> Socket = { host, port ->
            Socket().also { socket ->
                socket.soTimeout = 5_000
                socket.connect(InetSocketAddress(host, port), 5_000)
            }
        },
    ): TalkToPcPeerVerifier = TalkToPcPeerVerifier { address, pin ->
        assess(address, pin, isSelectionCurrent, openBoundSocket)
    }
}
