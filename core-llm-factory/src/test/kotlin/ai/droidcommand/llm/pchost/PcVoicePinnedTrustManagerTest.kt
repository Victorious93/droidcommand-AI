package ai.droidcommand.llm.pchost

import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class PcVoicePinnedTrustManagerTest {
    private class FakePlatform : X509ExtendedTrustManager() {
        var seen = ""
        var context: Any? = null
        var error: CertificateException? = null

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            seen = "chain"
            error?.let { throw it }
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) {
            seen = "socket"
            context = socket
            error?.let { throw it }
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) {
            seen = "engine"
            context = engine
            error?.let { throw it }
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) = Unit

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) = Unit

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    @Test
    fun `matching leaf retains platform checks for socket and engine overloads`() {
        val platform = FakePlatform()
        val trust = PcVoicePinnedTrustManager(platform, pin(peer))
        Socket().use { socket ->
            trust.checkServerTrusted(arrayOf(peer), "RSA", socket)
            assertEquals("socket", platform.seen)
            assertSame(socket, platform.context)
        }
        val engine = SSLContext.getDefault().createSSLEngine()
        trust.checkServerTrusted(arrayOf(peer), "RSA", engine)
        assertEquals("engine", platform.seen)
        assertSame(engine, platform.context)
    }

    @Test
    fun `ordinary trust rejection cannot be overridden by a matching pin`() {
        val failed = CertificateException("fixture trust rejection")
        val platform = FakePlatform().apply { error = failed }
        val trust = PcVoicePinnedTrustManager(platform, pin(peer))
        val denied = assertFailsWith<CertificateException> {
            trust.checkServerTrusted(arrayOf(peer), "RSA")
        }
        assertSame(failed, denied)
    }

    @Test
    fun `trusted but unpinned leaf or missing certificate is rejected`() {
        val trust = PcVoicePinnedTrustManager(FakePlatform(), pin(peer))
        trust.checkServerTrusted(arrayOf(peer), "RSA")
        assertFailsWith<CertificateException> { trust.checkServerTrusted(arrayOf(other, peer), "RSA") }
        assertFailsWith<CertificateException> { trust.checkServerTrusted(emptyArray(), "RSA") }
        assertFailsWith<IllegalArgumentException> { PcVoicePinnedTrustManager(FakePlatform(), "invalid") }
    }

    private companion object {
        val peer by lazy { certificate("first-fixture") }
        val other by lazy { certificate("second-fixture") }

        fun pin(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded).joinToString("") { "%02x".format(it) }

        private fun certificate(name: String): X509Certificate {
            val dir = Files.createTempDirectory("pc-voice-cert")
            try {
                val store = dir.resolve("key.p12")
                val cert = dir.resolve("leaf.der")
                keytool(
                    "-genkeypair", "-alias", name, "-dname", "CN=$name", "-keyalg", "RSA", "-keysize", "2048",
                    "-keystore", store.toString(), "-storetype", "PKCS12", "-storepass", "fixture-password",
                    "-validity", "1",
                )
                keytool(
                    "-exportcert", "-alias", name, "-keystore", store.toString(), "-storepass", "fixture-password",
                    "-file", cert.toString(),
                )
                return Files.newInputStream(cert).use {
                    CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
                }
            } finally {
                dir.toFile().deleteRecursively()
            }
        }

        private fun keytool(vararg args: String) {
            val exe = Path.of(System.getProperty("java.home"), "bin", "keytool").toString()
            val out = ProcessBuilder(exe, *args).redirectErrorStream(true).start()
            if (!out.waitFor(20, TimeUnit.SECONDS)) {
                out.destroyForcibly()
                error("Could not generate offline certificate fixture")
            }
            check(out.exitValue() == 0) { "Could not generate offline certificate fixture" }
        }
    }
}
