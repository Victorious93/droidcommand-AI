package ai.droidcommand.llm.pchost

import ai.droidcommand.llm.routing.InferencePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PcVoiceInspectionGuardTest {
    private val address =
        (PcHostAddress.parse(PcHostKind.OLLAMA, "https://100.64.0.5:11434") as PcHostAddressParse.Ok).address
    private val target = PcHostTarget(PcHostKind.OLLAMA, address, "fixture-model", PcModelLocation.SERVER_LOCAL)
    private val approved = PcVoicePrivateBinding("a".repeat(64), "fixture-path")
    private val original = PcVoiceSelection("settings-a", InferencePolicy.PC_ONLY, target, approved)
    private var selection: PcVoiceSelection? = original
    private var currentBinding: PcVoicePrivateBinding? = approved
    private val events = mutableListOf<String>()
    private var onSecretRead: () -> Unit = {}
    private var onInspect: () -> Unit = {}

    private val guard = PcVoiceInspectionGuard(
        currentSelection = { selection },
        openWithoutCredentials = {
            events.add("open")
            object : PcVoiceInspectionChannel {
                override fun verifiedBinding(): PcVoicePrivateBinding? = currentBinding

                override fun inspectModel(target: PcHostTarget, bearer: String): PcVoiceInspectedBinding {
                    events.add("inspect")
                    assertEquals("fake-bearer", bearer)
                    assertEquals(this@PcVoiceInspectionGuardTest.target, target)
                    onInspect()
                    return PcVoiceInspectedBinding(
                        target,
                        approved,
                        PcModelFacts(location = PcModelLocation.SERVER_LOCAL),
                        10L,
                    )
                }

                override fun close() {
                    events.add("close")
                }
            }
        },
        readBearerFor = {
            events.add("read")
            onSecretRead()
            "fake-bearer"
        },
        monotonicMillis = { 11L },
    )

    @Test
    fun `credential is read only after a matched credential-free handshake`() {
        val proved = assertNotNull(guard.inspect())
        assertEquals(approved, proved.binding)
        assertEquals(listOf("open", "read", "inspect", "close"), events)
    }

    @Test
    fun `wrong or unknown private binding is rejected before touching the credential`() {
        currentBinding = approved.copy(peerSpkiSha256 = "b".repeat(64))
        assertNull(guard.inspect())
        assertEquals(listOf("open", "close"), events)
        events.clear()
        currentBinding = null
        assertNull(guard.inspect())
        assertEquals(listOf("open", "close"), events)
    }

    @Test
    fun `changed target during credential lookup is not inspected`() {
        onSecretRead = { selection = original.copy(settingsRevision = "settings-b") }
        assertNull(guard.inspect())
        assertEquals(listOf("open", "read", "close"), events)
    }

    @Test
    fun `lost path invalidates inspection and closes the channel`() {
        onInspect = { currentBinding = null }
        assertNull(guard.inspect())
        assertEquals(listOf("open", "read", "inspect", "close"), events)
    }

    @Test
    fun `ordinary cleartext or fallback selection never opens a connector`() {
        selection = original.copy(target = target.copy(address = address.copy(https = false)))
        assertNull(guard.inspect())
        selection = original.copy(policy = InferencePolicy.PC_THEN_DEVICE)
        assertNull(guard.inspect())
        selection = original.copy(expectedBinding = approved.copy(peerSpkiSha256 = "not-a-pin"))
        assertNull(guard.inspect())
        assertEquals(emptyList(), events)
    }
}
