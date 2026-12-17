package ai.droidcommand.llm.pchost

import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Adds an owner-pinned leaf public key to ordinary platform trust. It must be installed only on
 * the dedicated private-PC HTTPS connections, retaining the platform hostname verifier.
 * A matching key is never an override for a rejected certificate chain.
 */
internal class PcVoicePinnedTrustManager(
    private val platform: X509ExtendedTrustManager,
    expectedSpkiSha256: String,
) : X509ExtendedTrustManager() {
    private val expected: ByteArray

    init {
        require(Regex("[0-9a-f]{64}").matches(expectedSpkiSha256)) { "Invalid PC public-key pin" }
        expected = expectedSpkiSha256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        platform.checkServerTrusted(chain, authType)
        checkPin(chain)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) {
        platform.checkServerTrusted(chain, authType, socket)
        checkPin(chain)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) {
        platform.checkServerTrusted(chain, authType, engine)
        checkPin(chain)
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = platform.checkClientTrusted(chain, authType)

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) =
        platform.checkClientTrusted(chain, authType, socket)

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) =
        platform.checkClientTrusted(chain, authType, engine)

    override fun getAcceptedIssuers(): Array<X509Certificate> = platform.acceptedIssuers

    private fun checkPin(chain: Array<X509Certificate>) {
        val key = chain.firstOrNull()?.publicKey?.encoded ?: throw CertificateException("No certificate public key for the PC peer")
        val received = MessageDigest.getInstance("SHA-256").digest(key)
        if (!MessageDigest.isEqual(expected, received)) throw CertificateException("PC public-key pin mismatch")
    }
}
