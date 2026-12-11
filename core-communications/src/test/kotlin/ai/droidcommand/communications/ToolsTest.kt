package ai.droidcommand.communications

import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.ToolResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The agent-tool wrapper: spec derivation from the catalogue, and how each gateway state is reported to the model. */
class ToolsTest {
    private fun ready(): Rig = Rig().also { it.grantAll(CommsBroker.LOCAL_CALLER) }
    private fun tool(r: Rig, id: String) = CommunicationsTools.all(r.broker).single { it.spec.name == CommunicationsTool.toolName(id) }

    @Test fun `tool names are unique snake_case forms of the wire ids`() {
        assertEquals("communications_send_sms", CommunicationsTool.toolName("communications.send_sms"))
        val names = CommunicationsTools.all(Rig().broker).map { it.spec.name }
        assertEquals(CommsCatalog.ALL.size, names.size)
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.none { '.' in it })
    }

    @Test fun `every tool spec follows the catalogue risk rules`() {
        val specs = CommunicationsTools.all(Rig().broker).associateBy { it.spec.name }
        for (cap in CommsCatalog.ALL) {
            val spec = specs.getValue(CommunicationsTool.toolName(cap.id)).spec
            val low = cap.risk == CommsRisk.READ || cap.risk == CommsRisk.DRAFT || cap.risk == CommsRisk.SAFE
            assertEquals(if (low) SecurityLevel.NORMAL else SecurityLevel.SENSITIVE, spec.securityLevel, cap.id)
            val view = cap.risk == CommsRisk.READ || cap.risk == CommsRisk.DRAFT
            assertEquals(if (view) PermissionCategory.VIEW else PermissionCategory.REMOTE_CONTROL, spec.permissionCategory, cap.id)
            if (cap.risk == CommsRisk.SEND || cap.risk == CommsRisk.CALL) assertTrue(spec.requiresConfirmation, cap.id)
            assertTrue(spec.description.contains("UNKNOWN"), cap.id)
        }
    }

    @Test fun `description marks required inputs with an asterisk`() {
        val cap = CommsCatalog.ALL.first { c -> c.args.values.any { it.required } }
        val desc = tool(Rig(), cap.id).spec.description
        cap.args.forEach { (k, a) -> assertTrue(desc.contains(k + if (a.required) "*" else ""), "${cap.id}:$k") }
    }

    @Test fun `a running job is reported as not finished`() {
        val r = ready()
        r.backend.result = { BackendResult.Running("job-7") }
        val res = tool(r, "communications.list_contacts").execute(emptyMap())
        assertTrue(res is ToolResult.Success)
        assertTrue(res.output.contains("job-7") && res.output.contains("NOT finished"))
    }

    @Test fun `a refusal and a plain failure carry the gateway's own detail`() {
        val r = ready()
        r.backend.result = { BackendResult.Failed("disk full") }
        val failed = tool(r, "communications.list_contacts").execute(emptyMap())
        assertTrue(failed is ToolResult.Failure && failed.reason.contains("disk full"))
        r.backend.result = { BackendResult.Refused("nope_code", "Not allowed here") }
        val refused = tool(r, "communications.list_contacts").execute(emptyMap())
        assertTrue(refused is ToolResult.Failure && refused.reason.contains("Not allowed here"))
        assertFalse(refused is ToolResult.Success)
    }

    @Test fun `a completed call returns the backend result json`() {
        val r = ready()
        r.backend.result = { BackendResult.Ok("""{"contacts":[1]}""") }
        val res = tool(r, "communications.list_contacts").execute(emptyMap())
        assertTrue(res is ToolResult.Success && res.output.contains("\"contacts\""))
    }
}
