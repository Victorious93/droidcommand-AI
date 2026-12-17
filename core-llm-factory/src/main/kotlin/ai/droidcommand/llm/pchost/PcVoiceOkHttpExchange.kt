package ai.droidcommand.llm.pchost

import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.FilterInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory

/** Cold, single-use adapter. Not wired to the app. Both binders must belong to the same selected VPN. */
internal class PcVoiceOkHttpExchange private constructor(
    private val target: PcHostTarget,
    private val binding: PcVoicePrivateBinding,
    private val routeAlive: () -> Boolean,
    private val endpoint: HttpUrl,
    private val client: OkHttpClient.Builder,
) : PcVoiceAuthenticatedExchange {
    private val used = AtomicBoolean()
    private val closed = AtomicBoolean()
    private val active = AtomicReference<Call?>()

    private fun live() = !closed.get() && routeAlive()

    override fun postOnce(
        body: ByteArray,
        authorize: (measure: () -> Pair<PcHostTarget, PcVoicePrivateBinding>?) -> String?,
    ): PcVoiceChatReply? {
        if (!used.compareAndSet(false, true) || !live()) return null
        val entered = AtomicBoolean()
        val pinnedClient = client.addNetworkInterceptor { chain ->
            if (!entered.compareAndSet(false, true) || chain.request().url != endpoint || !live()) {
                throw IOException("PC voice exchange refused")
            }
            val credential = authorize {
                val leaf = chain.connection()?.handshake()?.peerCertificates?.firstOrNull() as? X509Certificate
                val actual = leaf?.publicKey?.encoded?.let(::sha256)
                if (!live() || actual != binding.peerSpkiSha256) null else target to binding
            }
            if (!live() || credential.isNullOrBlank() || credential.any { it !in '!'..'~' }) {
                throw IOException("PC voice credential unavailable")
            }
            chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $credential").build())
        }.build()
        val request = Request.Builder().url(endpoint)
            .header("Accept-Encoding", "identity")
            .header("Connection", "close")
            .post(PcVoiceOnceBody(body)).build()
        val call = pinnedClient.newCall(request)
        active.set(call)
        if (!live()) {
            call.cancel()
            return null
        }
        val response = call.execute()
        if (!live() || response.headers("Content-Encoding").any { !it.equals("identity", ignoreCase = true) }) {
            call.cancel()
            response.close()
            return null
        }
        val stream = object : FilterInputStream(response.body.byteStream()) {
            override fun close() {
                // Closing an incomplete HTTP/1.1 body can drain it. Abort first, even on non-200 or oversize.
                call.cancel()
                response.close()
            }
        }
        return PcVoiceChatReply(response.code, stream)
    }

    override fun close() {
        closed.set(true)
        active.getAndSet(null)?.cancel()
    }

    companion object {
        fun prepare(
            target: PcHostTarget,
            binding: PcVoicePrivateBinding,
            boundSockets: SocketFactory,
            resolveOnVpn: (String) -> List<InetAddress>,
            routeAlive: () -> Boolean,
        ): PcVoiceOkHttpExchange? {
            val endpoint = pcVoiceChatEndpoint(target.address) ?: return null
            if (!binding.isWellFormed || !routeAlive()) return null
            val dns = Dns { name ->
                if (!routeAlive() || name != endpoint.host) throw UnknownHostException("PC voice route unavailable")
                val address = resolveOnVpn(name).firstOrNull()
                    ?.takeIf { routeAlive() && PcHostAddress.isPrivate(it) }
                    ?: throw UnknownHostException("PC voice route unavailable")
                listOf(address)
            }
            val client = OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .socketFactory(boundSockets)
                .dns(dns)
                .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
                .protocols(listOf(Protocol.HTTP_1_1))
                .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
                .cookieJar(CookieJar.NO_COOKIES)
                .authenticator(Authenticator.NONE)
                .proxyAuthenticator(Authenticator.NONE)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .fastFallback(false)
                .callTimeout(30, TimeUnit.SECONDS)
            return PcVoiceOkHttpExchange(target, binding, routeAlive, endpoint, client)
        }

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

private val voicePath = Regex("(?:/[A-Za-z0-9_~-]+)*")

internal fun pcVoiceChatEndpoint(address: PcHostAddress): HttpUrl? {
    val uri = runCatching { URI(address.base) }.getOrNull() ?: return null
    if (!address.https || uri.scheme != "https" || uri.rawUserInfo != null ||
        uri.rawQuery != null || uri.rawFragment != null || !voicePath.matches(uri.rawPath.orEmpty())
    ) {
        return null
    }
    val url = (address.base + "/v1/chat/completions").toHttpUrlOrNull() ?: return null
    return url.takeIf {
        it.isHttps && it.host == address.host &&
            PcHostAddress.literal(it.host)?.let(PcHostAddress::isPrivate) != false &&
            it.encodedPath == uri.rawPath.orEmpty() + "/v1/chat/completions"
    }
}

internal class PcVoiceOnceBody(bytes: ByteArray) : RequestBody() {
    private val payload = bytes.copyOf()
    private val written = AtomicBoolean()
    override fun isOneShot(): Boolean = true
    override fun contentType() = "application/json".toMediaType()
    override fun contentLength() = payload.size.toLong()
    override fun writeTo(sink: BufferedSink) {
        if (!written.compareAndSet(false, true)) throw IOException("PC voice request already consumed")
        sink.write(payload)
    }
}
