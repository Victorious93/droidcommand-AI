package ai.droidcommand.llm.pchost

import ai.droidcommand.remote.HttpUrlConnectionTransport
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Talk to PC screen wiring: HTTPS + pin + TLS first, then metadata listing.
 * A check never runs a model and never falls back to plain HTTP or an unverified certificate.
 */
class TalkToPcSecureCheckTest {
    private val client = PcHostClient(HttpUrlConnectionTransport(), connectTimeoutMillis = 2_000, requestTimeoutMillis = 1_000)
    private val pin = "ab".repeat(32)
    private val https = address("https://192.168.1.20:11434")

    private val tags = """{"models":[
        {"name":"gemma4:latest","model":"gemma4:latest","size":100,"details":{"parameter_size":"8.0B"}}
    ]}"""

    @Test
    fun `Talk to PC off does not open a socket or list models`() {
        var tls = 0
        var metadata = 0
        val report = checker(
            peer = { _, _ ->
                tls++
                TalkToPcTlsOutcome.TRUSTED
            },
            metadata = { _, _, _, _ ->
                metadata++
                error("must not list models")
            },
        ).check(false, PcHostKind.OLLAMA, https, "gemma4:latest", key = null, expectedSpkiSha256 = pin)
        assertTrue(report.allUnknown)
        assertEquals(PcCheckState.UNKNOWN, report.certificate.state)
        assertFalse(report.modelExecuted)
        assertEquals(0, tls)
        assertEquals(0, metadata)
        assertTrue(report.execution.message.contains("never runs a model"))
    }

    @Test
    fun `a password or PEM is not accepted as a pin and never opens TLS`() {
        var tls = 0
        var metadata = 0
        val report = checker(
            peer = { _, _ ->
                tls++
                TalkToPcTlsOutcome.TRUSTED
            },
            metadata = { _, _, _, _ ->
                metadata++
                error("must not list models")
            },
        ).check(
            true,
            PcHostKind.OLLAMA,
            https,
            "gemma4:latest",
            key = null,
            expectedSpkiSha256 = "-----BEGIN CERTIFICATE-----",
        )
        assertEquals(PcCheckState.FAILED, report.certificate.state)
        assertTrue(report.certificate.message.contains("no approved"))
        assertFalse(report.modelExecuted)
        assertEquals(0, tls)
        assertEquals(0, metadata)
    }

    @Test
    fun `missing pin refuses without TLS or metadata`() {
        var tls = 0
        var metadata = 0
        val report = checker(
            peer = { _, _ ->
                tls++
                TalkToPcTlsOutcome.TRUSTED
            },
            metadata = { _, _, _, _ ->
                metadata++
                error("must not list models")
            },
        ).check(true, PcHostKind.OLLAMA, https, "gemma4:latest", key = null, expectedSpkiSha256 = null)
        assertEquals(PcCheckState.FAILED, report.certificate.state)
        assertTrue(report.certificate.message.contains("no approved"))
        assertEquals(PcCheckState.UNKNOWN, report.authorization.state)
        assertEquals(PcCheckState.UNKNOWN, report.model.state)
        assertFalse(report.modelExecuted)
        assertEquals(0, tls)
        assertEquals(0, metadata)
    }

    @Test
    fun `plain HTTP is refused and never falls back`() {
        var tls = 0
        var metadata = 0
        val report = checker(
            peer = { _, _ ->
                tls++
                TalkToPcTlsOutcome.TRUSTED
            },
            metadata = { _, _, _, _ ->
                metadata++
                error("must not list models")
            },
        ).check(
            true,
            PcHostKind.OLLAMA,
            address("http://192.168.1.20:11434"),
            "gemma4:latest",
            key = null,
            expectedSpkiSha256 = pin,
        )
        assertEquals(PcCheckState.FAILED, report.reachability.state)
        assertTrue(report.reachability.message.contains("https://"))
        assertEquals(PcCheckState.FAILED, report.certificate.state)
        assertFalse(report.modelExecuted)
        assertEquals(0, tls)
        assertEquals(0, metadata)
    }

    @Test
    fun `wrong pin is a certificate failure and does not list models`() {
        var metadata = 0
        val report = checker(
            peer = { _, expected ->
                assertEquals(pin, expected)
                TalkToPcTlsOutcome.PIN_MISMATCH
            },
            metadata = { _, _, _, _ ->
                metadata++
                error("must not list models")
            },
        ).check(true, PcHostKind.OLLAMA, https, "gemma4:latest", key = null, expectedSpkiSha256 = pin)
        assertEquals(PcCheckState.OK, report.reachability.state)
        assertEquals(PcCheckState.FAILED, report.certificate.state)
        assertTrue(report.certificate.message.contains("does not match"))
        assertEquals(PcCheckState.UNKNOWN, report.authorization.state)
        assertFalse(report.modelExecuted)
        assertEquals(0, metadata)
    }

    @Test
    fun `untrusted certificate is refused without a model listing`() {
        var metadata = 0
        val report = checker(
            peer = { _, _ -> TalkToPcTlsOutcome.UNTRUSTED_CERTIFICATE },
            metadata = { _, _, _, _ ->
                metadata++
                error("must not list models")
            },
        ).check(true, PcHostKind.OLLAMA, https, "gemma4:latest", key = null, expectedSpkiSha256 = pin)
        assertEquals(PcCheckState.FAILED, report.certificate.state)
        assertTrue(report.certificate.message.contains("not trusted"))
        assertEquals(0, metadata)
        assertFalse(report.modelExecuted)
    }

    @Test
    fun `lost private-path selection is refused without listing models`() {
        var metadata = 0
        val report = checker(
            peer = { _, _ -> TalkToPcTlsOutcome.SELECTION_LOST },
            metadata = { _, _, _, _ ->
                metadata++
                error("must not list models")
            },
        ).check(true, PcHostKind.OLLAMA, https, "gemma4:latest", key = null, expectedSpkiSha256 = pin)
        assertEquals(PcCheckState.FAILED, report.reachability.state)
        assertTrue(report.reachability.message.contains("no longer selected"))
        assertEquals(PcCheckState.UNKNOWN, report.certificate.state)
        assertFalse(report.modelExecuted)
        assertEquals(0, metadata)
    }

    @Test
    fun `unreachable host does not claim a certificate or a model run`() {
        var metadata = 0
        val report = checker(
            peer = { _, _ -> TalkToPcTlsOutcome.UNREACHABLE },
            metadata = { _, _, _, _ ->
                metadata++
                error("must not list models")
            },
        ).check(true, PcHostKind.OLLAMA, https, "gemma4:latest", key = null, expectedSpkiSha256 = pin)
        assertEquals(PcCheckState.FAILED, report.reachability.state)
        assertEquals(PcCheckState.UNKNOWN, report.certificate.state)
        assertEquals(PcCheckState.UNKNOWN, report.authorization.state)
        assertFalse(report.modelExecuted)
        assertEquals(0, metadata)
    }

    @Test
    fun `invalid auth after a trusted pin is not a model run`() {
        var listed = 0
        val report = checker(
            peer = { uri, expected ->
                assertEquals("https", uri.scheme)
                assertEquals(pin, expected)
                TalkToPcTlsOutcome.TRUSTED
            },
            metadata = { _, _, _, _ ->
                listed++
                PcHostCheckReport(
                    host = https.base,
                    chosenModel = "gemma4:latest",
                    reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
                    authorization = PcCheckFact(PcCheckState.FAILED, "Access: refused"),
                    model = PcCheckFact.UNKNOWN_MODEL,
                )
            },
        ).check(true, PcHostKind.OLLAMA, https, "gemma4:latest", key = "wrong", expectedSpkiSha256 = pin)
        assertEquals(1, listed)
        assertEquals(PcCheckState.OK, report.certificate.state)
        assertEquals(PcCheckState.FAILED, report.authorization.state)
        assertEquals(PcCheckState.UNKNOWN, report.model.state)
        assertFalse(report.modelExecuted)
        assertTrue(report.execution.message.contains("never runs a model"))
    }

    @Test
    fun `trusted pin plus a model listing is not claimed as execution`() {
        val listed = listOf(PcHostModel("gemma4:latest", PcModelLocation.SERVER_LOCAL))
        val report = checker(
            peer = { _, _ -> TalkToPcTlsOutcome.TRUSTED },
            metadata = { kind, address, model, key ->
                assertEquals(PcHostKind.OLLAMA, kind)
                assertEquals(https, address)
                assertEquals("gemma4:latest", model)
                assertEquals(null, key)
                PcHostDiagnostics.fromProbe(
                    address.base,
                    model,
                    PcHostProbe.Reachable("0.12.6", listed),
                    requestedPaths = listOf("/api/tags", "/api/version"),
                )
            },
        ).check(true, PcHostKind.OLLAMA, https, "gemma4:latest", key = null, expectedSpkiSha256 = pin)
        assertEquals(PcCheckState.OK, report.reachability.state)
        assertEquals(PcCheckState.OK, report.certificate.state)
        assertEquals(PcCheckState.OK, report.authorization.state)
        assertEquals(PcCheckState.OK, report.model.state)
        assertTrue(report.model.message.contains("not run"))
        assertEquals(PcCheckState.UNKNOWN, report.execution.state)
        assertFalse(report.modelExecuted)
        assertEquals(listOf("/api/tags", "/api/version"), report.requestedPaths)
        assertTrue(report.requestedPaths.all { PcHostDiagnostics.isMetadataPath(it) })
        assertFalse(report.execution.message.contains("ran", ignoreCase = true) && report.model.state == PcCheckState.OK && report.modelExecuted)
    }

    @Test
    fun `a trusted listing through FakePcServer still never posts a chat`() {
        FakePcServer { request, conn ->
            when (request.path) {
                "/api/tags" -> conn.respond(200, tags)
                "/api/version" -> conn.respond(200, """{"version":"0.12.6"}""")
                else -> conn.respond(404, "{}")
            }
        }.use { server ->
            val http = address(server.address)
            val httpsAddr = address("https://127.0.0.1:${server.port}")
            val report = TalkToPcSecureCheck(
                client,
                peer = { _, _ -> TalkToPcTlsOutcome.TRUSTED },
                listMetadata = { kind, _, model, key ->
                    PcHostDiagnostics.check(kind, http, model, key, client)
                },
            ).check(true, PcHostKind.OLLAMA, httpsAddr, "gemma4:latest", key = null, expectedSpkiSha256 = pin)
            assertEquals(PcCheckState.OK, report.certificate.state)
            assertEquals(PcCheckState.OK, report.authorization.state)
            assertFalse(report.modelExecuted)
            assertTrue(server.requests.none { !PcHostDiagnostics.isMetadataPath(it.path) })
            assertEquals(listOf("/api/tags", "/api/version"), server.requests.map { it.path })
        }
    }

    @Test
    fun `secure success records a session without starting a job or claiming a run`() {
        val dir = InMemoryPcHostSessionDirectory()
        val listed = listOf(PcHostModel("gemma4:latest", PcModelLocation.SERVER_LOCAL))
        val report = checker(
            peer = { _, _ -> TalkToPcTlsOutcome.TRUSTED },
            metadata = { _, address, model, _ ->
                PcHostDiagnostics.fromProbe(address.base, model, PcHostProbe.Reachable(null, listed))
            },
        ).check(true, PcHostKind.OLLAMA, https, "gemma4:latest", key = null, expectedSpkiSha256 = pin)
        dir.recordFromCheck(report, 1_700_000_000_000L)
        val session = dir.list().single()
        assertEquals(https.base, session.host)
        assertEquals(PcSessionStatus.CONNECTED, session.status)
        assertFalse(session.stale)
        assertEquals(0, dir.jobsStarted)
        assertEquals(0, dir.turnsSent)
        assertFalse(report.modelExecuted)
    }

    @Test
    fun `a pin mismatch revokes a previously listed session`() {
        val dir = InMemoryPcHostSessionDirectory()
        val listed = listOf(PcHostModel("gemma4:latest", PcModelLocation.SERVER_LOCAL))
        val ok = checker(
            peer = { _, _ -> TalkToPcTlsOutcome.TRUSTED },
            metadata = { _, address, model, _ ->
                PcHostDiagnostics.fromProbe(address.base, model, PcHostProbe.Reachable(null, listed))
            },
        ).check(true, PcHostKind.OLLAMA, https, "gemma4:latest", key = null, expectedSpkiSha256 = pin)
        dir.recordFromCheck(ok, 1L)
        val bad = checker(
            peer = { _, _ -> TalkToPcTlsOutcome.PIN_MISMATCH },
            metadata = { _, _, _, _ -> error("must not list models") },
        ).check(true, PcHostKind.OLLAMA, https, "gemma4:latest", key = null, expectedSpkiSha256 = pin)
        dir.recordFromCheck(bad, 2L)
        assertTrue(dir.list().isEmpty())
        assertEquals(0, dir.jobsStarted)
    }

    private fun checker(
        peer: (URI, String) -> TalkToPcTlsOutcome,
        metadata: (PcHostKind, PcHostAddress, String, String?) -> PcHostCheckReport,
    ) = TalkToPcSecureCheck(client, TalkToPcPeerVerifier(peer), listMetadata = metadata)

    private fun address(url: String) =
        (PcHostAddress.parse(PcHostKind.OLLAMA, url) as PcHostAddressParse.Ok).address
}
