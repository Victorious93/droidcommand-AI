package ai.droidcommand.llm.pchost

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcHostSessionDirectoryTest {
    private val now = 1_700_000_000_000L

    private fun okReport(host: String, model: String) = PcHostCheckReport(
        host = host,
        chosenModel = model,
        reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
        authorization = PcCheckFact(PcCheckState.OK, "Access: allowed"),
        model = PcCheckFact(PcCheckState.OK, "Model: \"$model\" is on this PC"),
    )

    private fun offlineReport(host: String, model: String) = PcHostCheckReport(
        host = host,
        chosenModel = model,
        reachability = PcCheckFact(PcCheckState.FAILED, "This PC: cannot be reached"),
        authorization = PcCheckFact.UNKNOWN_AUTHORIZATION,
        model = PcCheckFact.UNKNOWN_MODEL,
    )

    private fun revokedReport(host: String, model: String) = PcHostCheckReport(
        host = host,
        chosenModel = model,
        reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
        authorization = PcCheckFact(PcCheckState.FAILED, "Access: refused"),
        model = PcCheckFact.UNKNOWN_MODEL,
    )

    @Test
    fun `an authorized check is listed with host model status and last update`() {
        val dir = InMemoryPcHostSessionDirectory()
        dir.recordFromCheck(okReport("http://192.168.1.20:11434", "gemma4:latest"), now)
        val session = dir.list().single()
        assertEquals("http://192.168.1.20:11434", session.host)
        assertEquals("gemma4:latest", session.reportedModel)
        assertEquals(PcSessionStatus.CONNECTED, session.status)
        assertEquals(now, session.lastUpdateMillis)
        assertFalse(session.stale)
        assertEquals("Last check: model listing succeeded", PcHostCopy.sessionStatus(session))
        assertEquals("Host: http://192.168.1.20:11434", PcHostCopy.sessionHost(session))
        assertEquals("Saved model selection: gemma4:latest", PcHostCopy.sessionModel(session))
        assertTrue(PcHostCopy.sessionLastUpdate(now).startsWith("Last update:"))
        assertEquals(0, dir.jobsStarted)
        assertEquals(0, dir.turnsSent)
    }

    @Test
    fun `a disconnected result is marked stale and inspect never starts a job or turn`() {
        val dir = InMemoryPcHostSessionDirectory()
        val host = "http://127.0.0.1:11434"
        dir.recordFromCheck(okReport(host, "gemma4:latest"), now)
        dir.recordFromCheck(offlineReport(host, "gemma4:latest"), now + 5_000)
        val session = assertNotNull(dir.inspect(InMemoryPcHostSessionDirectory.idFor(host)))
        assertTrue(session.stale)
        assertEquals(PcSessionStatus.DISCONNECTED, session.status)
        assertEquals("gemma4:latest", session.reportedModel)
        assertEquals("Last check: disconnected (stale)", PcHostCopy.sessionStatus(session))
        assertEquals(now + 5_000, session.lastUpdateMillis)
        assertEquals(0, dir.jobsStarted)
        assertEquals(0, dir.turnsSent)
        assertEquals(session, dir.list().single())
    }

    @Test
    fun `revoked access removes the authorized session`() {
        val dir = InMemoryPcHostSessionDirectory()
        val host = "http://192.168.1.20:11434"
        dir.recordFromCheck(okReport(host, "gemma4:latest"), now)
        dir.recordFromCheck(revokedReport(host, "gemma4:latest"), now + 1)
        assertTrue(dir.list().isEmpty())
        assertNull(dir.inspect(InMemoryPcHostSessionDirectory.idFor(host)))
        dir.recordFromCheck(okReport(host, "gemma4:latest"), now + 2)
        dir.revokeHost(host)
        assertTrue(dir.list().isEmpty())
    }

    @Test
    fun `offline never creates a session that was not already authorized`() {
        val dir = InMemoryPcHostSessionDirectory()
        dir.recordFromCheck(offlineReport("http://192.168.1.20:11434", "gemma4:latest"), now)
        assertTrue(dir.list().isEmpty())
    }

    @Test
    fun `a failed certificate check removes the authorized session`() {
        val dir = InMemoryPcHostSessionDirectory()
        val host = "https://192.168.1.20:11434"
        dir.recordFromCheck(okReport(host, "gemma4:latest"), now)
        dir.recordFromCheck(
            PcHostCheckReport(
                host = host,
                chosenModel = "gemma4:latest",
                reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
                authorization = PcCheckFact.UNKNOWN_AUTHORIZATION,
                model = PcCheckFact.UNKNOWN_MODEL,
                certificate = PcCheckFact(PcCheckState.FAILED, "Certificate: this PC's key does not match the approved pin"),
            ),
            now + 1,
        )
        assertTrue(dir.list().isEmpty())
        assertEquals(0, dir.jobsStarted)
        assertEquals(0, dir.turnsSent)
    }

    @Test
    fun `file store round-trips a stale session without starting a job`() {
        val file = Files.createTempDirectory("pc-sessions").resolve("sessions.properties")
        val first = FilePcHostSessionDirectory(file)
        val host = "http://10.0.0.8:11434"
        first.recordFromCheck(okReport(host, "qwen2.5"), now)
        first.recordFromCheck(offlineReport(host, "qwen2.5"), now + 9)
        val second = FilePcHostSessionDirectory(file)
        val session = second.list().single()
        assertTrue(session.stale)
        assertEquals("qwen2.5", session.reportedModel)
        assertEquals(host, session.host)
        assertEquals(session, second.inspect(session.id))
        val blob = Files.readString(file)
        assertFalse(blob.contains("password", ignoreCase = true))
        assertFalse(blob.contains("secret", ignoreCase = true))
        assertFalse(blob.contains("api_key"))
        assertFalse(blob.contains("Bearer"))
    }
}
