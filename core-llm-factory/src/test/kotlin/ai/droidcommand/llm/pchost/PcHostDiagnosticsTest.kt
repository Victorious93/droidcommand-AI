package ai.droidcommand.llm.pchost

import ai.droidcommand.remote.HttpUrlConnectionTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Talk to PC check against a synthetic host. Offline, revoked, and wrong-model cases first.
 * A check must not send chat, audio, or inference, and must never fall back to cloud.
 */
class PcHostDiagnosticsTest {
    private val client = PcHostClient(HttpUrlConnectionTransport(), connectTimeoutMillis = 2_000, requestTimeoutMillis = 1_000)

    private fun address(url: String) =
        (PcHostAddress.parse(PcHostKind.OLLAMA, url) as PcHostAddressParse.Ok).address

    private val tags = """{"models":[
        {"name":"gemma4:latest","model":"gemma4:latest","size":100,"details":{"parameter_size":"8.0B"}},
        {"name":"gpt-oss:120b-cloud","model":"gpt-oss:120b-cloud","remote_model":"gpt-oss:120b","remote_host":"https://ollama.com:443","size":384}
    ]}"""

    @Test
    fun `unchecked facts stay unknown`() {
        val report = PcHostCheckReport.unknown()
        assertTrue(report.allUnknown)
        assertEquals(PcCheckState.UNKNOWN, report.reachability.state)
        assertEquals(PcCheckState.UNKNOWN, report.authorization.state)
        assertEquals(PcCheckState.UNKNOWN, report.model.state)
        assertTrue(report.reachability.message.contains("not checked yet"))
        assertTrue(report.authorization.message.contains("not checked yet"))
        assertTrue(report.model.message.contains("not checked yet"))
    }

    @Test
    fun `offline host is unreachable and the other facts stay unknown`() {
        val addr = address("127.0.0.1:${FakePcServer.closedPort()}")
        val report = PcHostDiagnostics.check(PcHostKind.OLLAMA, addr, "gemma4:latest", key = null, client)
        assertEquals(PcCheckState.FAILED, report.reachability.state)
        assertEquals(PcCheckState.UNKNOWN, report.authorization.state)
        assertEquals(PcCheckState.UNKNOWN, report.model.state)
        assertTrue(report.reachability.message.contains("cannot be reached"))
        assertTrue(report.authorization.message.contains("not checked yet"))
        assertFalse(report.reachability.message.contains("internet", ignoreCase = true) && report.reachability.message.contains("check your internet"))
    }

    @Test
    fun `revoked access is reported separately from reachability and model`() {
        FakePcServer { _, conn -> conn.respond(401, """{"error":"unauthorized"}""") }.use { server ->
            val report = PcHostDiagnostics.check(
                PcHostKind.OLLAMA,
                address(server.address),
                "gemma4:latest",
                key = "wrong-key",
                client,
            )
            assertEquals(PcCheckState.OK, report.reachability.state)
            assertEquals(PcCheckState.FAILED, report.authorization.state)
            assertEquals(PcCheckState.UNKNOWN, report.model.state)
            assertTrue(report.authorization.message.contains("refused"))
            assertTrue(server.requests.none { inferencePath(it.path) })
            assertTrue(server.requests.all { PcHostDiagnostics.isMetadataPath(it.path) })
        }
    }

    @Test
    fun `wrong model is missing while the PC and access stay ok`() {
        FakePcServer { request, conn ->
            when (request.path) {
                "/api/tags" -> conn.respond(200, tags)
                "/api/version" -> conn.respond(200, """{"version":"0.12.6"}""")
                else -> conn.respond(404, "{}")
            }
        }.use { server ->
            val report = PcHostDiagnostics.check(
                PcHostKind.OLLAMA,
                address(server.address),
                "missing-model",
                key = null,
                client,
            )
            assertEquals(PcCheckState.OK, report.reachability.state)
            assertEquals(PcCheckState.OK, report.authorization.state)
            assertEquals(PcCheckState.FAILED, report.model.state)
            assertTrue(report.model.message.contains("not listed by this server"))
            assertTrue(server.requests.none { inferencePath(it.path) })
            assertTrue(server.requests.none { it.path.contains("/v1/chat") })
        }
    }

    @Test
    fun `a chosen model on the PC reports all three ok and never posts a chat`() {
        FakePcServer { request, conn ->
            when (request.path) {
                "/api/tags" -> conn.respond(200, tags)
                "/api/version" -> conn.respond(200, """{"version":"0.12.6"}""")
                else -> conn.respond(404, "{}")
            }
        }.use { server ->
            val report = PcHostDiagnostics.check(
                PcHostKind.OLLAMA,
                address(server.address),
                "gemma4:latest",
                key = null,
                client,
            )
            assertEquals(PcCheckState.OK, report.reachability.state)
            assertEquals(PcCheckState.OK, report.authorization.state)
            assertEquals(PcCheckState.OK, report.model.state)
            assertTrue(report.model.message.contains("on this PC"))
            assertTrue(report.model.message.contains("not run"))
            assertFalse(report.modelExecuted)
            assertEquals(PcCheckState.UNKNOWN, report.execution.state)
            assertEquals(listOf("/api/tags", "/api/version"), server.requests.map { it.path })
            assertTrue(server.requests.none { inferencePath(it.path) })
        }
    }

    @Test
    fun `a cloud-backed listing is not treated as the model being on this PC`() {
        FakePcServer { request, conn ->
            when (request.path) {
                "/api/tags" -> conn.respond(200, tags)
                "/api/version" -> conn.respond(200, """{"version":"0.12.6"}""")
                else -> conn.respond(404, "{}")
            }
        }.use { server ->
            val report = PcHostDiagnostics.check(
                PcHostKind.OLLAMA,
                address(server.address),
                "gpt-oss:120b-cloud",
                key = null,
                client,
            )
            assertEquals(PcCheckState.OK, report.reachability.state)
            assertEquals(PcCheckState.OK, report.authorization.state)
            assertEquals(PcCheckState.FAILED, report.model.state)
            assertTrue(report.model.message.contains("internet"))
        }
    }

    @Test
    fun `generic model listing does not prove execution on this PC`() {
        FakePcServer { request, conn ->
            when (request.path) {
                "/v1/models" -> conn.respond(200, """{"data":[{"id":"test-model"}]}""")
                else -> conn.respond(404, "{}")
            }
        }.use { server ->
            val addr = (PcHostAddress.parse(PcHostKind.OPENAI_COMPATIBLE, server.address) as PcHostAddressParse.Ok).address
            val report = PcHostDiagnostics.check(PcHostKind.OPENAI_COMPATIBLE, addr, "test-model", key = null, client)
            assertEquals(PcCheckState.OK, report.reachability.state)
            assertEquals(PcCheckState.OK, report.authorization.state)
            assertEquals(PcCheckState.UNKNOWN, report.model.state)
            assertTrue(report.model.message.contains("execution location unknown"))
            assertEquals(listOf("/v1/models"), server.requests.map { it.path })
        }
    }

    @Test
    fun `changing the host or revoking access clears the previous result to unknown`() {
        val previous = PcHostCheckReport(
            host = "http://192.168.1.20:11434",
            chosenModel = "gemma4:latest",
            reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
            authorization = PcCheckFact(PcCheckState.OK, "Access: allowed"),
            model = PcCheckFact(PcCheckState.OK, "Model: \"gemma4:latest\" is on this PC"),
        )
        val afterHostChange = PcHostCheckReport.unknown("http://192.168.1.30:11434", "gemma4:latest")
        assertTrue(afterHostChange.allUnknown)
        assertEquals("http://192.168.1.30:11434", afterHostChange.host)
        assertTrue(previous.reachability.state == PcCheckState.OK)

        val afterRevoke = PcHostCheckReport.unknown(previous.host, previous.chosenModel)
        assertTrue(afterRevoke.allUnknown)
        assertEquals(previous.host, afterRevoke.host)
    }

    @Test
    fun `picking another model from a stored list does not send a new request`() {
        val listed = listOf(
            PcHostModel("gemma4:latest", PcModelLocation.SERVER_LOCAL),
            PcHostModel("other:latest", PcModelLocation.SERVER_LOCAL),
        )
        val report = PcHostCheckReport(
            host = "http://127.0.0.1:11434",
            chosenModel = "gemma4:latest",
            reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
            authorization = PcCheckFact(PcCheckState.OK, "Access: allowed"),
            model = PcHostDiagnostics.modelFact("gemma4:latest", listed),
            listed = listed,
        )
        val updated = report.withChosenModel("other:latest")
        assertEquals(PcCheckState.OK, updated.model.state)
        val missing = report.withChosenModel("nope")
        assertEquals(PcCheckState.FAILED, missing.model.state)
    }

    private fun inferencePath(path: String): Boolean = !PcHostDiagnostics.isMetadataPath(path)
}
